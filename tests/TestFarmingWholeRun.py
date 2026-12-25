import math
import unittest
from unittest.mock import Mock, patch

from ok import Box, PostMessageInteraction

from src.overworld.farming.catalog import Place, WorldCatalog
from src.task.FarmWorldTask import COORD_BOX, FarmWorldTask
from src.task.WWOneTimeTask import WWOneTimeTask

SCALE = 1.10


class World:
    """A flat world with the real places and beacons, played through the inputs the task sends."""

    def __init__(self, task, catalog, entry, start, locked=()):
        self.task, self.entry = task, entry
        self.x, self.y = map(float, start)
        self.camera = self.facing = 40.0
        self.now = 100.0
        self.keys, self.map_open, self.origin, self.panel, self.held = set(), False, (960, 540), None, None
        self.beacons, self.locked = catalog.beacons[8], set(locked)
        self.left = set(entry.places[8])
        self.travels, self.drags, self.fights = [], 0, 0
        executor = task.executor
        executor.method.width, executor.method.height = 1920, 1080
        executor.interaction = Mock(spec=PostMessageInteraction, move=self.move)
        task.config = {**task.default_config, "Target": entry.title, "Kind": entry.kind, "Map": 8, "Places to Visit": 4}
        task.key_config, task.info, task._enabled = {}, {}, True
        task.info_set = task.info.__setitem__
        task.log_error = task.log_info = Mock()
        task.next_frame = lambda: self.sleep(.05)
        task.sleep, task.ocr, task.in_combat = self.sleep, self.ocr, self.in_combat
        task.send_key, task.send_key_down, task.send_key_up = self.key, self.keys.add, self.keys.discard
        task.mouse_down, task.mouse_up, task.move = self.mouse_down, self.mouse_up, lambda x, y: None
        task.click, task.click_relative = self.click, Mock()
        task.middle_click = task.center_camera = self.recenter
        task.in_team_and_world = lambda: not self.map_open
        task.wait_in_team_and_world = lambda **_: not self.map_open
        task.wait_feature = lambda name, **_: self.panel and Box(1500, 950, 60, 40, name=name)
        task.find_feature, task.find_one = self.icons, self.prompt
        task.combat_once, task.yolo_find_echo = self.fight, lambda **_: (False, False)
        task.box_of_screen = lambda *area, **_: Box(int(area[0] * 1920), int(area[1] * 1080), 100, 100)
        task.get_box_by_name = lambda name: Box(1220, 545, 20, 20, name=name)
        task._read_camera = lambda: self.camera

    def sleep(self, seconds):
        self.now += seconds
        if "w" in self.keys and not self.map_open:
            side = 45 * (("d" in self.keys) - ("a" in self.keys))
            self.facing = self.camera + side
            angle = math.radians(self.facing)
            self.x += 5 * seconds * math.sin(angle)
            self.y -= 5 * seconds * math.cos(angle)

    def recenter(self, **_):
        self.camera = self.facing

    def key(self, key, after_sleep=0, **_):
        if key in ("a", "d", "s"):
            self.facing = self.camera + {"a": -90, "d": 90, "s": 180}[key]
        elif key == "m":
            self.map_open, self.origin, self.panel = True, (960, 540), None
        elif key == "esc":
            self.map_open = False
        elif key == "f":
            self.left.discard(self.nearest())
        self.sleep(after_sleep)

    def at(self):
        return Place(round(self.x), round(self.y))

    def nearest(self):
        return min(self.left, key=self.at().distance_to)

    def screen(self, place):
        return self.origin[0] + SCALE * (place.x - self.x), self.origin[1] + SCALE * (place.y - self.y)

    def icons(self, name, box=None, **_):
        if name != "map_way_point" or isinstance(box, str) or not self.map_open:
            return []
        spots = [self.screen(beacon) for beacon in self.beacons]
        return [Box(int(x) - 10, int(y) - 15, 20, 30) for x, y in spots if 192 < x < 1728 and 108 < y < 972]

    def mouse_down(self, x=-1, y=-1, key="left"):
        if key == "left":
            self.held = (x, y)

    def mouse_up(self, key="left"):
        if key == "left":
            self.drags += self.held is not None
            self.held = None

    def move(self, x, y, button=0):
        if button and self.held:
            self.origin = self.origin[0] + x - self.held[0], self.origin[1] + y - self.held[1]
            self.held = (x, y)

    def click(self, x=-1, y=-1, after_sleep=0, **_):
        if isinstance(x, Box):
            self.x, self.y = self.panel.x + 4.0, self.panel.y - 3.0
            self.travels.append(self.panel)
            self.map_open, self.panel = False, None
        elif self.map_open:
            hit = min(self.beacons, key=lambda beacon: math.dist(self.screen(beacon), (x, y)))
            self.panel = hit if math.dist(self.screen(hit), (x, y)) < 20 and hit not in self.locked else None
        self.sleep(after_sleep)

    def ocr(self, *area, box=None, **_):
        if area == COORD_BOX:
            return [] if self.map_open else [Box(40, 1040, 300, 30, name=f"{self.at().x},{self.at().y},20 2026-12-25 08:06")]
        return [Box(1344, 545, 100, 20, name=self.entry.title.replace(" ", ""))]

    def prompt(self, *_, **__):
        near = self.left and self.entry.kind != "mob" and self.nearest().distance_to(self.at()) <= 3
        return Box(1220, 545, 20, 20) if near and not self.map_open else None

    def in_combat(self, *_):
        return self.entry.kind == "mob" and not self.map_open and bool(self.left) and self.nearest().distance_to(self.at()) <= 12

    def fight(self, **_):
        self.fights += 1
        self.left = {place for place in self.left if place.distance_to(self.at()) > 40}


class TestFarmingWholeRun(unittest.TestCase):
    def play(self, title, kind, start, locked=()):
        catalog = WorldCatalog.load()
        task = FarmWorldTask(executor=Mock(), app=Mock())
        world = World(task, catalog, catalog.find(title, kind), start, locked)
        with patch.object(WWOneTimeTask, "run"), patch("src.task.FarmWorldTask.time.monotonic", lambda: world.now):
            task.run()
        self.assertEqual(set(), world.keys)
        return task, world

    def test_mobs(self):
        task, world = self.play("Vanguard Junrock", "mob", (-1175, 2126))
        self.assertEqual((4, 0, 0), (task.info["Cleared"], task.info["Empty"], task.info["Not reached"]), task.info)
        self.assertGreaterEqual(len(world.travels), 1)

    def test_a_long_way_needs_drags(self):
        task, world = self.play("Vanguard Junrock", "mob", (6000, 6000))
        self.assertEqual(4, task.info["Cleared"], task.info)
        self.assertGreaterEqual(world.drags, 1)

    def test_locked_beacon(self):
        _, world = self.play("Vanguard Junrock", "mob", (-1175, 2126))
        task, world = self.play("Vanguard Junrock", "mob", (-1175, 2126), locked=world.travels[:1])
        self.assertEqual(4, task.info["Cleared"], task.info)

    def test_plants_and_chests(self):
        catalog = WorldCatalog.load()
        for kind in ("gather", "chest"):
            entry = max(catalog.on(8, kind=kind), key=lambda e: len(e.places[8]))
            with self.subTest(entry.title):
                task, world = self.play(entry.title, kind, (-1175, 2126))
                self.assertEqual(4, task.info["Collected"], task.info)
                self.assertEqual(len(entry.places[8]) - 4, len(world.left))


if __name__ == "__main__":
    unittest.main()

import math
import unittest
from unittest.mock import Mock, patch

from ok import Box

import numpy as np

from src.overworld.farming import regions
from src.overworld.farming.catalog import Place, WorldCatalog
from src.task.FarmWorldTask import (
    COORD_BOX, SWITCH_AREAS, SWITCH_BUTTON, SWITCH_REGIONS, SWITCH_TITLE, TRAVEL_BUTTON_AREA, FarmWorldTask,
)
from src.task.WWOneTimeTask import WWOneTimeTask

SCALES = {8: 1.10, 906: 0.993}  # Pixels per metre, measured on the real maps.
# Beacons inside Startorch Academy that the map shows and the world list does not have.
UNLISTED = {906: [Place(-755, -5598), Place(-673, -5584), Place(-385, -5531), Place(-595, -5463)]}
MARKER = "marker"


class World:
    """A flat world with the real places and beacons, played through the inputs the task sends."""

    def __init__(self, task, catalog, entry, start, locked=(), dead=(), map_id=8, target_map=None):
        self.scale, self.unlisted = SCALES.get(map_id, SCALES[8]), UNLISTED.get(map_id, [])
        self.task, self.entry = task, entry
        self.x, self.y = map(float, start)
        self.camera = self.facing = 40.0
        self.now = 100.0
        self.keys, self.map_open, self.origin, self.panel = set(), False, (960, 540), None
        self.beacons, self.locked = catalog.beacons[map_id], set(locked)
        self.dead, self.clicked, self.unbeatable = set(dead), [], set()
        self.popup_at, self.popup, self.reach, self.maps = None, False, 12, 0
        self.still = False  # The bare map takes no clicks.
        self.catalog, self.map_id, self.target_map = catalog, map_id, target_map or map_id
        self.list_open, self.unfolded, self.part, self.scrolled, self.shown_map = False, None, None, 0, map_id
        self.switches, self.no_list = 0, False
        task._is_locked = lambda x, y: min(self.beacons, key=lambda b: math.dist(self.screen(b), (x, y))) in self.locked or min(
            math.dist(self.screen(b), (x, y)) for b in self.beacons) > 40  # The bare map looks locked too.
        self.left = set(entry.places[self.target_map])
        self.travels, self.pans, self.markers, self.fights = [], 0, 0, 0
        executor = task.executor
        executor.method.width, executor.method.height = 1920, 1080
        executor.frame = np.zeros((1080, 1920, 3), np.uint8)
        task.config = dict(task.default_config)
        task.choose(entry.title, entry.kind, map_id if target_map is None else 0, 4)
        task.key_config, task.info, task._enabled = {}, {}, True
        task.info_set = task.info.__setitem__
        task.log_error = task.log_info = Mock()
        task.next_frame = lambda: self.sleep(.05)
        task.sleep, task.ocr, task.in_combat = self.sleep, self.ocr, self.in_combat
        task.send_key, task.send_key_down, task.send_key_up = self.key, self.keys.add, self.keys.discard
        task.mouse_down = task.mouse_up = Mock()
        task.click = self.click
        task.click_relative = lambda x, y, **kwargs: self.list_open and self.close_list() or x > 0.9 or self.click(
            x * 1920, y * 1080, **kwargs)
        task.scroll_relative = lambda x, y, count: setattr(self, "scrolled", max(0, min(
            self.scrolled - count, len(self.areas()) - 8))) if self.list_open else None
        task.middle_click = task.center_camera = self.recenter
        task.in_team_and_world = lambda: not self.map_open and not self.popup
        task.in_team = lambda: (not self.map_open, 0, 3)
        task.wait_in_team_and_world = self.wait_world
        task.wait_feature = lambda name, **_: self.panel and Box(1500, 950, 60, 40, name=name)
        task.find_feature, task.find_one = self.icons, self.prompt
        task.combat_once, task.yolo_find_echo = self.fight, lambda **_: (False, False)
        task.box_of_screen = lambda *area, **_: Box(int(area[0] * 1920), int(area[1] * 1080), 100, 100)
        task.get_box_by_name = lambda name: Box(1220, 545, 20, 20, name=name)
        task._read_camera = lambda: self.camera

    def sleep(self, seconds):
        self.now += seconds
        if self.popup_at and self.now > self.popup_at:
            self.popup_at, self.popup = None, True
        if "w" in self.keys and not self.map_open and not self.popup:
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
            self.maps += 1
            self.map_open, self.origin, self.panel = True, (960, 540), None
            self.show(self.map_id)
        elif key == "esc":
            self.map_open = self.popup = self.list_open = False
        elif key == "f":
            self.left.discard(self.nearest())
        self.sleep(after_sleep)

    def show(self, map_id, scale=None):
        self.shown_map, self.beacons = map_id, self.catalog.beacons[map_id]
        self.scale, self.unlisted = scale or SCALES.get(map_id, SCALES[8]), UNLISTED.get(map_id, [])

    def close_list(self):
        self.list_open = False
        return True

    def names(self):
        """The left half of the Switch Map list with the part of the chosen region unfolded, as (name, height)."""
        names = []
        for name in dict.fromkeys(region.name for region in regions.REGIONS):
            names.append(name)
            if name == self.unfolded:
                names += dict.fromkeys(region.part for region in regions.REGIONS if region.name == name and region.part)
        return [(name, 171 + 90 * i) for i, name in enumerate(names)]

    def areas(self):
        """Every third beacon stands for the middle of an area."""
        result = []
        for region in regions.REGIONS:
            if (region.part or region.name) == self.part:
                mine = [b for b in self.catalog.beacons[region.map_id] if regions.region_of(region.map_id, b) == region]
                result += [(f"Area {region.map_id} {i}", region.map_id, middle) for i, middle in enumerate(mine[::3])]
        return result

    def click_list(self, x, y):
        if x < 1400:
            name = min(self.names(), key=lambda row: abs(row[1] - y))[0]
            if any(region.name == name and region.part for region in regions.REGIONS):
                self.unfolded, self.part = None if self.unfolded == name else name, None
            else:
                self.part, self.scrolled = name, 0
        elif (row := self.scrolled + round((y - 183) / 92)) < len(self.areas()):
            _, map_id, middle = self.areas()[row]
            self.show(map_id, regions.SWITCHED_SCALE_1080)
            self.origin = 960 - self.scale * (middle.x - self.x), 540 - self.scale * (middle.y - self.y)

    def at(self):
        return Place(round(self.x), round(self.y))

    def nearest(self):
        return min(self.left, key=self.at().distance_to)

    def screen(self, place):
        return self.origin[0] + self.scale * (place.x - self.x), self.origin[1] + self.scale * (place.y - self.y)

    def icons(self, name, box=None, **_):
        if name != "map_way_point" or isinstance(box, str) or not self.map_open:
            return []
        spots = [self.screen(beacon) for beacon in [*self.beacons, *self.unlisted]]
        return [Box(int(x) - 10, int(y) - 15, 20, 30) for x, y in spots if 192 < x < 1728 and 108 < y < 972]

    def wait_world(self, esc=False, **_):
        if not esc:
            self.sleep(6 if self.map_open else 0)
        if esc and self.map_open:
            self.key("esc", after_sleep=2)
        return not self.map_open

    def click(self, x=-1, y=-1, after_sleep=0, **_):
        if self.list_open:
            self.click_list(*(x.center() if isinstance(x, Box) else (x, y)))
        elif isinstance(x, Box) and x.name == "Switch Map":
            self.list_open, self.switches, self.panel = True, self.switches + 1, None
        elif isinstance(x, Box) and self.panel == MARKER:
            self.markers += 1
        elif isinstance(x, Box) and self.panel in self.dead:
            self.panel = None  # The button did something else and the map stays open.
        elif isinstance(x, Box):
            self.x, self.y = self.panel.x + 4.0, self.panel.y - 3.0
            self.travels.append(self.panel)
            self.map_id = self.shown_map
            self.map_open, self.panel = False, None
        elif self.panel:
            self.panel = None  # As in the game, a click beside an open panel only closes it.
        elif self.map_open and (x < 395 and y < 330 or math.dist((x, y), (538, 216)) < 30 and self.icons("map_way_point")):
            pass  # The game's banners, and one more spot that stands for the unexpected.
        elif self.map_open:
            hit = min(self.beacons, key=lambda beacon: math.dist(self.screen(beacon), (x, y)))
            if math.dist(self.screen(hit), (x, y)) < 20:
                self.clicked.append(hit)
                self.origin = tuple(o + c - p for o, c, p in zip(self.origin, (960, 540), self.screen(hit)))
                self.panel = None if hit in self.locked else hit
            elif not self.still:
                self.pans += 1
                # Outside the border the game centres the map without opening a panel.
                self.panel = MARKER if self.pans % 3 else None
                self.origin = (self.origin[0] + 960 - x, self.origin[1] + 540 - y)
        self.sleep(after_sleep)

    def ocr(self, *area, box=None, **_):
        if area == COORD_BOX:
            return [] if self.map_open or self.popup else [Box(40, 1040, 300, 30, name=f"{self.at().x},{self.at().y},20 2026-12-25 08:06")]
        if area == SWITCH_BUTTON:
            return [Box(1500, 995, 130, 25, name="Switch Map")] if self.map_open and not (self.list_open or self.no_list) else []
        if area == SWITCH_TITLE:
            return [Box(1100, 50, 150, 40, name="Switch Map")] if self.list_open else []
        if area == SWITCH_REGIONS:
            return [Box(1077, y - 15, 200, 30, name=name) for name, y in self.names()] if self.list_open else []
        if area == SWITCH_AREAS:
            rows = self.areas()[self.scrolled:self.scrolled + 8] if self.list_open else []
            return [Box(1473, 168 + 92 * i, 200, 30, name=name) for i, (name, *_) in enumerate(rows)]
        if area == TRAVEL_BUTTON_AREA:
            return [Box(1580, 995, 60, 25, name="Add" if self.panel == MARKER else "Fast Travel")]
        return [Box(1344, 545, 100, 20, name=self.entry.title.replace(" ", ""))]

    def prompt(self, *_, **__):
        near = self.left and self.entry.kind not in ("mob", "material") and self.nearest().distance_to(self.at()) <= 3
        return Box(1220, 545, 20, 20) if near and not self.map_open else None

    def in_combat(self, *_):
        return self.entry.kind in ("mob", "material") and self.map_id == self.target_map and not self.map_open and bool(self.left) and self.nearest().distance_to(self.at()) <= self.reach

    def fight(self, **_):
        self.fights += 1
        if self.left and self.nearest() in self.unbeatable:
            end = self.now + 1000
            while self.task.on_combat_check() and self.now < end:
                self.sleep(1)
            return
        self.left = {place for place in self.left if place.distance_to(self.at()) > 40}


class TestFarmingWholeRun(unittest.TestCase):
    def play(self, title, kind, start, locked=(), dead=(), map_id=8):
        catalog = WorldCatalog.load()
        task = FarmWorldTask(executor=Mock(), app=Mock())
        world = World(task, catalog, catalog.find(title, kind), start, locked, dead, map_id)
        with patch.object(WWOneTimeTask, "run"), patch("src.task.FarmWorldTask.time.monotonic", lambda: world.now):
            task.run()
        self.assertEqual(set(), world.keys)
        self.assertEqual(0, world.markers)
        return task, world

    def test_mobs(self):
        task, world = self.play("Vanguard Junrock", "mob", (-1175, 2126))
        self.assertEqual((4, 0, 0), (task.info["Cleared"], task.info["Empty"], task.info["Not reached"]), task.info)
        self.assertGreaterEqual(len(world.travels), 1)

    def test_every_mob_of_a_material(self):
        # Where a real run was started, under water in the area these mobs live in.
        task, world = self.play("Warborn Core", "material", (11544, -3511))
        # One fight can clear the camp beside it too, which is then empty and does not count.
        self.assertEqual(4, task.info["Cleared"], task.info)
        self.assertGreaterEqual(task.info["Empty"], 1, task.info)

    def test_a_long_way_moves_the_map(self):
        task, world = self.play("Vanguard Junrock", "mob", (6000, 6000))
        self.assertEqual(4, task.info["Cleared"], task.info)
        self.assertGreaterEqual(world.pans, 1)

    def test_a_map_that_ignores_clicks_on_bare_ground(self):
        # On 27 December 2026 only its icons took clicks, and every trip out of the first view failed.
        catalog = WorldCatalog.load()
        for name, start in (("Polygon Core", (-1169, 708)), ("Whisperin Core", (-1169, 708))):
            with self.subTest(name):
                task = FarmWorldTask(executor=Mock(), app=Mock())
                world = World(task, catalog, catalog.find(name, "material"), start)
                world.still = world.no_list = True
                with patch.object(WWOneTimeTask, "run"), patch("src.task.FarmWorldTask.time.monotonic", lambda: world.now):
                    task.run()
                self.assertEqual(4, task.info["Cleared"], task.info)
                self.assertGreaterEqual(len(world.travels), 1)
                self.assertGreater(len(world.clicked), len(world.travels))
                if name == "Whisperin Core":
                    # This beacon was in view, but too high to click, and no other one was nearer to it.
                    self.assertEqual(Place(-452, -270), world.travels[0])

    def test_says_what_to_do_when_the_map_cannot_be_moved_there(self):
        # On 29 December 2026 it called all 15 beacons locked, because it never saw them.
        catalog = WorldCatalog.load()
        for start_map, start in ((8, (1004, -5677)), (8, (-1169, 708)), (906, (-1172, -8801))):
            with self.subTest(start=start):
                task = FarmWorldTask(executor=Mock(), app=Mock())
                world = World(task, catalog, catalog.find("Warborn Core", "material"), start, map_id=start_map, target_map=8)
                world.still = world.no_list = True
                with patch.object(WWOneTimeTask, "run"), patch("src.task.FarmWorldTask.time.monotonic", lambda: world.now):
                    task.run()
                self.assertEqual([], world.travels)
                self.assertIn("Fast travel to a beacon near it yourself (Main world", task.info["Action"])

    def test_switches_to_any_region_from_any_map(self):
        catalog = WorldCatalog.load()
        starts = {8: (-1172, 708), 906: (133, -6596), 909: (1236, 900)}
        for start_map, start in starts.items():
            for region in regions.REGIONS:
                near = [e for e in catalog.entries if e.kind == "mob" and max(
                    e.places, key=lambda m: len(e.places[m])) == region.map_id and any(
                    regions.region_of(region.map_id, p) == region and region.gap(p) == 0 for p in e.places[region.map_id])]
                if not near or start_map in near[0].places and start_map != region.map_id:
                    continue
                entry = near[0]
                with self.subTest(start_map=start_map, region=region[:3], entry=entry.title):
                    task = FarmWorldTask(executor=Mock(), app=Mock())
                    world = World(task, catalog, entry, start, map_id=start_map, target_map=region.map_id)
                    # Its beacons are so far apart that the bare map between them has to take a click.
                    world.still = region.map_id != 905
                    with patch.object(WWOneTimeTask, "run"), patch(
                            "src.task.FarmWorldTask.time.monotonic", lambda: world.now):
                        task.run()
                    self.assertEqual(region.map_id, world.map_id, task.info)
                    self.assertGreaterEqual(task.info["Cleared"], 1, task.info)
                    self.assertEqual(set(), world.keys)

    def test_the_two_failed_runs_of_29_december(self):
        catalog = WorldCatalog.load()
        for start_map, start in ((906, (-1172, -8801)), (8, (1004, -5677))):
            with self.subTest(start_map=start_map):
                task = FarmWorldTask(executor=Mock(), app=Mock())
                world = World(task, catalog, catalog.find("Warborn Core", "material"), start, map_id=start_map, target_map=8)
                world.still = True
                with patch.object(WWOneTimeTask, "run"), patch("src.task.FarmWorldTask.time.monotonic", lambda: world.now):
                    task.run()
                self.assertEqual(4, task.info["Cleared"], task.info)
                self.assertGreaterEqual(world.switches, 1)

    def test_locked_beacon(self):
        _, world = self.play("Vanguard Junrock", "mob", (-1175, 2126))
        task, world = self.play("Vanguard Junrock", "mob", (-1175, 2126), locked=world.travels[:1])
        self.assertEqual(4, task.info["Cleared"], task.info)
        self.assertNotIn(next(iter(world.locked)), world.clicked)

    def test_many_locked_beacons_do_not_end_the_run(self):
        near = sorted(WorldCatalog.load().beacons[8], key=Place(6000, 6000).distance_to)[:6]
        task, world = self.play("Vanguard Junrock", "mob", (6000, 6000), locked=near)
        self.assertNotIn("Too many", task.info["Action"])

    def test_a_map_with_another_scale(self):
        # Lahai-Roi is drawn smaller: beacons were looked for in the wrong place, and it took 90 map moves to no trip.
        for start in ((-931, -5345), (-1164, -5136), (-1378, -5460)):
            with self.subTest(start=start):
                task, world = self.play("Mech Core", "material", start, map_id=906)
                self.assertEqual(4, task.info["Cleared"], task.info)
                self.assertGreaterEqual(len(world.travels), 1)
                self.assertLess(world.pans, 10)

    def test_locked_beacons_do_not_close_the_map(self):
        # After a defeat the team stood 15 km away, and each of seven locked beacons cost its own way over the map.
        _, first = self.play("Warborn Core", "material", (-1221, 702))
        near = sorted(WorldCatalog.load().beacons[8], key=first.travels[0].distance_to)[:12]
        task, world = self.play("Warborn Core", "material", (-1221, 702), locked=near)
        self.assertEqual(4, task.info["Cleared"], task.info)
        self.assertLessEqual(world.maps, 2)  # One of them for a later trip; it was six.

    def test_closes_a_tutorial_that_covers_the_world(self):
        catalog = WorldCatalog.load()
        task = FarmWorldTask(executor=Mock(), app=Mock())
        world = World(task, catalog, catalog.find("Warborn Core", "material"), (11544, -3511))
        world.popup_at = world.now + 8
        with patch.object(WWOneTimeTask, "run"), patch("src.task.FarmWorldTask.time.monotonic", lambda: world.now):
            task.run()
        self.assertFalse(world.popup)
        self.assertEqual(4, task.info["Cleared"], task.info)

    def test_camp_that_attacks_on_the_way_counts(self):
        # Its mobs came running from further than the distance at which a fight belongs to the camp.
        catalog = WorldCatalog.load()
        entry = catalog.find("Vanguard Junrock", "mob")
        task = FarmWorldTask(executor=Mock(), app=Mock())
        world = World(task, catalog, entry, (-1175, 2126))
        world.reach = 32
        with patch.object(WWOneTimeTask, "run"), patch("src.task.FarmWorldTask.time.monotonic", lambda: world.now):
            task.run()
        self.assertEqual((4, 0), (task.info["Cleared"], task.info["Empty"]), task.info)

    def test_leaves_a_fight_that_never_ends(self):
        # A mob deep under water stays locked on, but nothing hits it.
        catalog = WorldCatalog.load()
        entry = catalog.find("Warborn Core", "material")
        for start in (entry.places[8][0], Place(entry.places[8][0].x + 60, entry.places[8][0].y)):
            with self.subTest(start):
                task = FarmWorldTask(executor=Mock(), app=Mock())
                world = World(task, catalog, entry, start)
                world.unbeatable = {place for place in world.left if place.distance_to(entry.places[8][0]) <= 15}
                with patch.object(WWOneTimeTask, "run"), patch("src.task.FarmWorldTask.time.monotonic", lambda: world.now):
                    task.run()
                self.assertEqual(4, task.info["Cleared"], task.info)
                self.assertTrue(world.unbeatable <= world.left)
                self.assertLess(world.now, 100 + 900)

    def test_fights_on_the_way_do_not_restart_the_time_for_a_place(self):
        # On a cliff the player kept climbing, falling and fighting whatever stood below.
        task = FarmWorldTask(executor=Mock(), app=Mock())
        world = World(task, WorldCatalog.load(), WorldCatalog.load().find("Warborn Core", "material"), (11083, -4112))
        task.choose("Warborn Core", "material", 8, 1)

        def stay(seconds):
            world.now += seconds

        world.sleep = task.sleep = stay
        world.left = set()
        task.in_combat = lambda *_: not world.map_open and world.now % 40 < 1
        with patch.object(WWOneTimeTask, "run"), patch("src.task.FarmWorldTask.time.monotonic", lambda: world.now):
            task.run()
        self.assertGreater(world.fights, 1)
        self.assertGreaterEqual(task.info["Not reached"], 1, task.info)

    def test_map_that_stays_open_after_the_travel_button(self):
        _, first = self.play("Vanguard Junrock", "mob", (-1175, 2126))
        task, world = self.play("Vanguard Junrock", "mob", (-1175, 2126), dead=first.travels[:1])
        self.assertEqual(4, task.info["Cleared"], task.info)
        self.assertLess(world.now - first.now, 60)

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

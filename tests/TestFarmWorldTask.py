import math
import unittest
from contextlib import ExitStack
from unittest.mock import Mock, call, patch

import numpy as np
from ok import Box
from ok.core.config_schema import config_visibility

from src.overworld.farming.catalog import Place, WorldCatalog, WorldEntry
from src.overworld.farming.map_view import MapView
from src.task.BaseCombatTask import CharDeadException
from src.task.FarmWorldTask import GAINED_AREA, KIND_LABELS, KIND_LISTS, FarmWorldTask
from src.task.WWOneTimeTask import WWOneTimeTask


def _ocr(text, x=1300, y=500, w=120, h=32):
    return [Box(x, y, w, h, name=text)] if text else []


def _make_catalog(entries, beacons=()):
    return WorldCatalog({8: "Huanglong"}, {8: tuple(beacons)}, tuple(entries))


class TestFarmWorldTask(unittest.TestCase):
    def _make_task(self):
        executor = Mock()
        executor.method.width = 1920
        executor.method.height = 1080
        executor.frame = np.zeros((1080, 1920, 3), dtype=np.uint8)
        task = FarmWorldTask(executor=executor, app=Mock())
        task.config = dict(task.default_config)
        task.key_config = {}
        task.info = {}
        task._enabled = True
        task.info_set = lambda key, value: task.info.__setitem__(key, value)
        task.log_info = Mock()
        task.log_error = Mock()
        task.sleep = Mock()
        task.next_frame = Mock()
        task._is_locked = Mock(return_value=False)
        task.send_key = Mock()
        task.send_key_down = Mock()
        task.send_key_up = Mock()
        task.mouse_down = Mock()
        task.mouse_up = Mock()
        task.move = Mock()
        task.click = Mock()
        task.click_relative = Mock()
        task.scroll_relative = Mock()
        task.middle_click = Mock()
        task.center_camera = Mock()
        task.zoom_map = Mock()
        task.in_team_and_world = Mock(return_value=True)
        task.wait_in_team_and_world = Mock(return_value=True)
        task.in_team = Mock(return_value=(True, 0, 3))
        task.wait_until = lambda cond, time_out=0, raise_if_not_found=False, **_: cond()
        task.wait_feature = Mock(return_value=None)
        task.find_feature = Mock(return_value=[])
        task.find_one = Mock(return_value=None)
        task.box_of_screen = lambda x1, y1, x2, y2: Box(
            int(x1 * 1920), int(y1 * 1080), int((x2 - x1) * 1920), int((y2 - y1) * 1080)
        )
        task.get_box_by_name = lambda name: (
            Box(40, 40, 200, 200, name=name)
            if name == "box_minimap"
            else Box(1100, 500, 32, 32, name=name)
        )
        task.in_combat = Mock(return_value=False)
        task.combat_once = Mock(return_value=True)
        task.yolo_find_echo = Mock(return_value=(False, False))
        task.revive_action = Mock(return_value=True)
        task.ocr = Mock(return_value=[])
        return task

    def _run(self, task, catalog, camera=0.0):
        with ExitStack() as stack:
            stack.enter_context(patch.object(WWOneTimeTask, "run"))
            stack.enter_context(patch("src.task.FarmWorldTask.WorldCatalog.load", return_value=catalog))
            stack.enter_context(patch("src.task.FarmWorldTask.minimap_camera.read_camera", return_value=camera))
            task.run()

    def test_the_page_asks_only_for_the_kind_and_one_thing_of_it(self):
        task = self._make_task()
        catalog = WorldCatalog.load()
        self.assertEqual({"Kind", *KIND_LISTS.values()}, set(task.default_config))
        visible = config_visibility(task.config, task.config_type)
        for label, kind in KIND_LABELS.items():
            with self.subTest(label):
                task.config["Kind"] = label
                self.assertEqual(["Kind", KIND_LISTS[label]], [key for key in task.default_config if visible(key)])
                options = task.config_type[KIND_LISTS[label]]["options"]
                self.assertEqual(sorted(entry.title for entry in catalog.entries if entry.kind == kind), options)
                self.assertIn(task.config[KIND_LISTS[label]], options)
        self.assertIsNotNone(task.validate_config("Kind", "material"))  # Saved by an earlier version.
        self.assertIsNone(task.validate_config("Kind", "Materials"))

    def test_farms_every_place_unless_the_farming_page_set_a_number(self):
        places = tuple(Place(100 + 50 * i, 100) for i in range(7))
        catalog = _make_catalog([WorldEntry("mob", "Wolf", "", "", {8: places})])
        for choose, cleared in ((False, 7), (True, 2)):
            with self.subTest(farming_page=choose):
                task = self._make_task()
                if choose:
                    task.choose("Wolf", "mob", 8, 2)
                else:
                    task.config.update({"Kind": "Mobs", "Mob": "Wolf"})
                here = [places[0]]
                task.ocr.side_effect = lambda *_, **__: _ocr(f"{here[0].x},100,10 2026-12-25", x=10, y=1040)
                task.in_combat.return_value = True

                def walk(walker, start, height, camp, *_):
                    here[0] = walker.here = camp
                    walker.height = height
                    return "combat"

                task._walk = walk
                task._clear_camp = Mock(return_value="cleared")
                self._run(task, catalog)
                self.assertEqual(cleared, task.info["Cleared"], task.info)

    def test_on_another_map_it_names_the_right_one(self):
        # On 29 December 2026 the team stood here in Lahai-Roi, and Warborn Core is on the main world only.
        task = self._make_task()
        task.config["Material"] = "Warborn Core"
        task.ocr.return_value = _ocr("-1172,-8801,558 2026-12-29 23:53:55+8 HD", x=10, y=1040)
        self._run(task, WorldCatalog.load())
        self.assertIn("not on this map (Lahai-Roi)", task.info["Action"])
        self.assertIn("Main world", task.info["Action"])
        task.click.assert_not_called()

    def test_a_choice_from_the_farming_page_does_not_outlive_its_run(self):
        task = self._make_task()
        task.choose("Wolf", "mob", 8, 2)
        self.assertEqual((8, 2), task._map_and_stops("Wolf"))
        self.assertEqual((0, math.inf), task._map_and_stops("Wolf"))
        task.choose("Wolf", "mob", 8, 2)  # Never ran, and then something else was picked on the Tasks page.
        self.assertEqual((0, math.inf), task._map_and_stops("Bear"))

    def test_target_not_found_sends_no_input(self):
        task = self._make_task()
        task.choose("Missing Mob", "mob", 8, 5)
        catalog = _make_catalog([])
        self._run(task, catalog)
        task.send_key.assert_not_called()
        task.send_key_down.assert_not_called()
        task.click.assert_not_called()
        task.mouse_down.assert_not_called()
        self.assertEqual(task.info["Cleared"], 0)
        self.assertIn("not found", task.info["Action"].lower())

    def test_printed_coordinates_prove_the_world_without_a_team_list(self):
        task = self._make_task()
        del task.in_team_and_world
        task.in_team = Mock(return_value=(False, -1, 1))
        task.ocr.return_value = _ocr("11544,-3511,-5242026-12-26 16:09:13+8 H")
        self.assertTrue(task.in_team_and_world())
        task.ocr.return_value = []
        self.assertFalse(task.in_team_and_world())

    def test_start_outside_the_world_stops_with_a_reason(self):
        task = self._make_task()
        task.choose("Wolf", "mob", 8, 5)
        task.wait_in_team_and_world.return_value = None
        self._run(task, _make_catalog([WorldEntry("mob", "Wolf", "狼", "", {8: (Place(100, 100),)})]))
        self.assertIn("open world", task.info["Action"])
        self.assertFalse(task.wait_in_team_and_world.call_args.kwargs.get("raise_if_not_found", True))
        task.log_error.assert_called_once()
        task.send_key.assert_not_called()

    def test_reads_the_digits_when_ocr_finds_no_text(self):
        task = self._make_task()
        with patch("src.task.FarmWorldTask.coord_digits.read", return_value="11453,-3856,36") as digits:
            task.ocr.return_value = []
            self.assertEqual("11453,-3856,36", task._read_coord_text())
            digits.reset_mock()
            task.ocr.return_value = _ocr("100,100,10 2026-12-25", x=10, y=1040)
            self.assertIn("100,100,10", task._read_coord_text())
            digits.assert_not_called()

    def test_switches_from_the_robot_back_to_the_team(self):
        # Played as the robot of the New Federation, all three team slots show their number.
        for ready_after, action in ((2, "Reached 1 places"), (99, "team character")):
            with self.subTest(ready_after=ready_after):
                task = self._make_task()
                task.choose("Wolf", "mob", 8, 1)
                task.in_team.side_effect = lambda: (
                    (True, 1, 3) if task.send_key.call_count >= ready_after else (False, -1, 4))
                task.ocr.return_value = _ocr("100,100,10 2026-12-25", x=10, y=1040)
                task.in_combat.return_value = True
                self._run(task, _make_catalog([WorldEntry("mob", "Wolf", "狼", "", {8: (Place(100, 100),)})]))
                keys = [args.args[0] for args in task.send_key.call_args_list]
                self.assertEqual(["1", "2", "3"][:ready_after], keys)
                self.assertIn(action, task.info["Action"])
                self.assertEqual(ready_after == 2, task.combat_once.called)

    def test_mob_run_clears_one_camp_without_sprinting_near_goal(self):
        task = self._make_task()
        entry = WorldEntry("mob", "Wolf", "狼", "", {8: (Place(100, 100),)})
        catalog = _make_catalog([entry])
        task.choose("Wolf", "mob", 8, 1)

        pos = [100, 112]
        holding_w = [False]

        def key_down(key):
            if key == "w":
                holding_w[0] = True

        def key_up(key):
            if key == "w":
                holding_w[0] = False

        def sleep(_seconds):
            if holding_w[0]:
                pos[1] = max(100, pos[1] - 4)

        task.send_key_down.side_effect = key_down
        task.send_key_up.side_effect = key_up
        task.sleep.side_effect = sleep
        task.ocr.side_effect = lambda *args, **kwargs: _ocr(f"{pos[0]},{pos[1]},10 2026-12-25", x=10, y=1040)
        task.in_combat.side_effect = lambda: pos[1] <= 106
        task.yolo_find_echo.side_effect = [(True, False), (False, False)]

        self._run(task, catalog, camera=0.0)

        task.combat_once.assert_called_once()
        self.assertEqual(2, task.yolo_find_echo.call_count)
        self.assertNotIn(call(key="right"), task.mouse_down.call_args_list)
        self.assertEqual(task.info["Cleared"], 1)
        self.assertEqual(task.info["Empty"], 0)
        self.assertEqual(task.info["Not reached"], 0)

    def test_f_only_pressed_on_wanted_prompt_and_chest(self):
        cases = [
            ("gather", "Sweet Flower", "甜甜花", "Synthesis Bench", 0, 0, 1, 0),
            ("gather", "Sweet Flower", "甜甜花", "SweetFlower", 1, 1, 0, 0),
            ("gather", "Sweet Flower", "甜甜花", "甜甜花", 1, 1, 0, 0),
            ("chest", "Standard Supply Chest", "基准奇藏箱", "Chest", 0, 0, 1, 0),
            ("chest", "Standard Supply Chest", "基准奇藏箱", "StandardSupplyChest", 1, 1, 0, 0),
            ("chest", "Standard Supply Chest", "基准奇藏箱", "基准奇藏箱", 1, 1, 0, 0),
        ]
        for kind, eng, chn, shown, f_calls, collected, empty, unreached in cases:
            with self.subTest(kind=kind, shown=shown):
                task = self._make_task()
                entry = WorldEntry(kind, eng, chn, "", {8: (Place(10, 10),)})
                catalog = _make_catalog([entry])
                task.choose(eng, kind, 8, 1)
                f_pressed = [False]

                def send_key(key, **kwargs):
                    if key == "f":
                        f_pressed[0] = True

                def ocr(*args, **kwargs):
                    if "box" in kwargs:
                        return _ocr("") if (f_calls and f_pressed[0]) else _ocr(shown)
                    return _ocr("10,10,5 2026-12-25", x=10, y=1040)

                task.send_key.side_effect = send_key
                task.find_one.return_value = Box(1100, 500, 32, 32, name="pick_up_f_hcenter_vcenter")
                task.ocr.side_effect = ocr

                self._run(task, catalog, camera=0.0)

                actual_f = sum(1 for c in task.send_key.call_args_list if c.args and c.args[0] == "f")
                self.assertEqual(actual_f, f_calls)
                self.assertEqual(task.info["Collected"], collected)
                self.assertEqual(task.info["Empty"], empty)
                self.assertEqual(task.info["Not reached"], unreached)

    def test_wanted_name_in_other_row_scrolls_and_does_not_press_f(self):
        task = self._make_task()
        entry = WorldEntry("gather", "Sweet Flower", "甜甜花", "", {8: (Place(10, 10),)})
        catalog = _make_catalog([entry])
        task.choose("Sweet Flower", "gather", 8, 1)
        task.find_one.return_value = Box(1100, 500, 32, 32, name="pick_up_f_hcenter_vcenter")
        rows = [
            Box(1300, 500, 120, 32, name="Synthesis Bench"),
            Box(1300, 564, 120, 32, name="Sweet Flower"),
        ]
        task.ocr.side_effect = lambda *args, **kwargs: (
            rows if "box" in kwargs else _ocr("10,10,5 2026-12-25", x=10, y=1040)
        )

        self._run(task, catalog, camera=0.0)

        self.assertFalse(any(c.args and c.args[0] == "f" for c in task.send_key.call_args_list))
        task.scroll_relative.assert_any_call(0.5, 0.5, 1)
        self.assertEqual(task.info["Collected"], 0)
        self.assertEqual(task.info["Empty"], 1)

    def test_persistent_or_unknown_prompt_never_raises_count(self):
        for prompt_text, expected_empty, expected_unreached in (
            ("Cooking Pot", 1, 0),
            ("Sweet Flower", 0, 1),
        ):
            with self.subTest(prompt_text=prompt_text):
                task = self._make_task()
                entry = WorldEntry("gather", "Sweet Flower", "甜甜花", "", {8: (Place(10, 10),)})
                catalog = _make_catalog([entry])
                task.choose("Sweet Flower", "gather", 8, 1)
                task.find_one.return_value = Box(1100, 500, 32, 32, name="pick_up_f_hcenter_vcenter")
                task.ocr.side_effect = lambda *args, **kwargs: (
                    _ocr(prompt_text) if "box" in kwargs else _ocr("10,10,5 2026-12-25", x=10, y=1040)
                )

                self._run(task, catalog, camera=0.0)

                self.assertEqual(task.info["Collected"], 0)
                self.assertEqual(task.info["Empty"], expected_empty)
                self.assertEqual(task.info["Not reached"], expected_unreached)
                if prompt_text == "Cooking Pot":
                    self.assertFalse(any(c.args and c.args[0] == "f" for c in task.send_key.call_args_list))

    def test_locked_beacons_are_dropped_and_stop_after_four(self):
        task = self._make_task()
        beacons = [Place(4990 - i * 10, 0) for i in range(5)]
        entry = WorldEntry("mob", "Wolf", "狼", "", {8: (Place(5000, 0),)})
        catalog = _make_catalog([entry], beacons=beacons)
        task.choose("Wolf", "mob", 8, 5)
        map_open = [False]

        def send_key(key, **kwargs):
            if key == "m":
                map_open[0] = True
            elif key == "esc":
                map_open[0] = False

        task.send_key.side_effect = send_key
        task.in_team_and_world.side_effect = lambda: not map_open[0]
        task.wait_in_team_and_world.side_effect = lambda esc=False, **_: (
            esc and map_open[0] and task.send_key("esc"), True)[1]
        task.ocr.side_effect = lambda *args, **kwargs: _ocr("0,0,10 2026-12-25", x=10, y=1040)
        task.find_feature.side_effect = lambda name, box=None, **kwargs: (
            [] if box == "map_way_point_pop_up_box" else [Box(950, 530, 20, 20)]
        )
        task.wait_feature.return_value = None

        with ExitStack() as stack:
            stack.enter_context(patch.object(WWOneTimeTask, "run"))
            stack.enter_context(patch("src.task.FarmWorldTask.WorldCatalog.load", return_value=catalog))
            stack.enter_context(patch("src.task.FarmWorldTask.map_view.fit", return_value=MapView(1.0, (960.0, 540.0))))
            stack.enter_context(patch("src.task.FarmWorldTask.map_view.on_screen", return_value=(960.0, 540.0)))
            task.run()

        task.zoom_map.assert_not_called()
        self.assertEqual(task.click_relative.call_args_list, [call(0.943, 0.515, after_sleep=0.5)] * 4)
        # Each beacon is clicked twice, as the first click may only close an open panel.
        self.assertEqual(task.wait_feature.call_count, 8)
        self.assertEqual(task.click.call_count, 8)
        esc_calls = sum(1 for c in task.send_key.call_args_list if c.args and c.args[0] == "esc")
        self.assertEqual(esc_calls, 4)
        self.assertEqual(task.info["Cleared"], 0)
        self.assertIn("beacon", task.info["Action"].lower())

    def test_failed_travel_rereads_position_before_replanning(self):
        task = self._make_task()
        beacon = Place(4990, 0)
        camp = Place(5000, 0)
        entry = WorldEntry("mob", "Wolf", "狼", "", {8: (camp,)})
        catalog = _make_catalog([entry], beacons=[beacon])
        task.choose("Wolf", "mob", 8, 1)
        map_open = [False]
        pos = [0, 0]

        def send_key(key, **kwargs):
            if key == "m":
                map_open[0] = True
            elif key == "esc":
                map_open[0] = False
                pos[0] = 4996

        task.send_key.side_effect = send_key
        task.in_team_and_world.side_effect = lambda: not map_open[0]
        task.wait_in_team_and_world.side_effect = lambda esc=False, **_: (
            esc and map_open[0] and task.send_key("esc"), True)[1]
        task.ocr.side_effect = lambda *args, **kwargs: _ocr(f"{pos[0]},{pos[1]},10 2026-12-25", x=10, y=1040)
        task.find_feature.side_effect = lambda name, box=None, **kwargs: (
            [] if box == "map_way_point_pop_up_box" else [Box(950, 530, 20, 20)]
        )
        task.wait_feature.return_value = None
        task.in_combat.side_effect = lambda: not map_open[0] and pos[0] >= 4996

        with ExitStack() as stack:
            stack.enter_context(patch.object(WWOneTimeTask, "run"))
            stack.enter_context(patch("src.task.FarmWorldTask.WorldCatalog.load", return_value=catalog))
            stack.enter_context(patch("src.task.FarmWorldTask.minimap_camera.read_camera", return_value=90.0))
            stack.enter_context(patch("src.task.FarmWorldTask.map_view.fit", return_value=MapView(1.0, (960.0, 540.0))))
            stack.enter_context(patch("src.task.FarmWorldTask.map_view.on_screen", return_value=(960.0, 540.0)))
            task.run()

        self.assertEqual(2, task.wait_feature.call_count)
        task.combat_once.assert_called_once()
        self.assertEqual(task.info["Cleared"], 1)

    def test_keys_released_when_step_raises_and_when_disabled(self):
        task = self._make_task()
        entry = WorldEntry("mob", "Wolf", "狼", "", {8: (Place(0, 0),)})
        catalog = _make_catalog([entry])
        task.choose("Wolf", "mob", 8, 1)
        task.ocr.side_effect = lambda *args, **kwargs: _ocr("0,30,10 2026-12-25", x=10, y=1040)
        holding_w = [False]

        def key_down(key):
            if key == "w":
                holding_w[0] = True

        def sleep(_seconds):
            if holding_w[0]:
                raise RuntimeError("boom")

        task.send_key_down.side_effect = key_down
        task.sleep.side_effect = sleep

        with self.assertRaisesRegex(RuntimeError, "boom"):
            self._run(task, catalog, camera=0.0)
        task.send_key_up.assert_any_call("w")
        task.mouse_up.assert_any_call(key="left")
        task.mouse_up.assert_any_call(key="right")
        task.mouse_up.assert_any_call(key="middle")

        task2 = self._make_task()
        task2.choose("Wolf", "mob", 8, 1)
        task2.ocr.side_effect = lambda *args, **kwargs: _ocr("0,30,10 2026-12-25", x=10, y=1040)
        frames = [0]

        def next_frame():
            frames[0] += 1
            if frames[0] >= 5:
                task2._enabled = False

        task2.next_frame.side_effect = next_frame
        self._run(task2, catalog, camera=0.0)
        self.assertEqual(task2.info["Action"], "Stopped")
        task2.send_key_up.assert_any_call("w")
        task2.mouse_up.assert_any_call(key="right")

    def test_stops_at_places_to_visit(self):
        task = self._make_task()
        places = tuple(Place(i * 50, 0) for i in range(5))
        entry = WorldEntry("mob", "Wolf", "狼", "", {8: places})
        catalog = _make_catalog([entry])
        task.choose("Wolf", "mob", 8, 2)

        pos = [0, 0]
        holding_w = [False]
        cleared_at = set()

        def key_down(key):
            if key == "w":
                holding_w[0] = True

        def key_up(key):
            if key == "w":
                holding_w[0] = False

        def sleep(_seconds):
            if holding_w[0]:
                pos[0] += 10

        def in_combat():
            for place in places:
                if place not in cleared_at and abs(pos[0] - place.x) <= 6:
                    return True
            return False

        def combat_once(**kwargs):
            for place in places:
                if abs(pos[0] - place.x) <= 6:
                    cleared_at.add(place)
            return True

        task.send_key_down.side_effect = key_down
        task.send_key_up.side_effect = key_up
        task.sleep.side_effect = sleep
        task.ocr.side_effect = lambda *args, **kwargs: _ocr(f"{pos[0]},{pos[1]},10 2026-12-25", x=10, y=1040)
        task.in_combat.side_effect = in_combat
        task.combat_once.side_effect = combat_once

        self._run(task, catalog, camera=90.0)

        self.assertEqual(task.info["Cleared"], 2)
        self.assertEqual(task.info["Empty"], 0)
        self.assertEqual(task.info["Not reached"], 0)
        self.assertEqual(task.combat_once.call_count, 2)

    def test_ore_counts_by_the_pick_up_list(self):
        # Ore shows no F prompt. The list keeps old lines for a while, so those must not count.
        for shown, collected in ((["", "", "Fluorite×1", "Fluorite×1", ""], 1), (["Fluorite×1", "Fluorite×1", ""], 0), ([""], 0)):
            with self.subTest(shown=shown):
                task = self._make_task()
                entry = WorldEntry("gather", "Fluorite", "龙萤石", "", {8: (Place(10, 10),)})
                task.choose("Fluorite", "gather", 8, 1)
                lines = list(shown)
                task.ocr.side_effect = lambda *area, **_: (
                    _ocr(lines.pop(0) if len(lines) > 1 else lines[0])
                    if area == GAINED_AREA else _ocr("10,10,5 2026-12-25", x=10, y=1040)
                )
                self._run(task, _make_catalog([entry]), camera=0.0)
                self.assertEqual((collected, 1 - collected), (task.info["Collected"], task.info["Empty"]))
                self.assertNotIn("f", [c.args[0] for c in task.send_key.call_args_list])

    def test_turns_the_camera_when_the_coordinates_are_unreadable(self):
        task = self._make_task()
        entry = WorldEntry("mob", "Wolf", "狼", "", {8: (Place(0, 0),)})
        task.choose("Wolf", "mob", 8, 1)
        task.in_combat.return_value = True
        task.ocr.side_effect = lambda *_, **__: _ocr(
            "0,0,10 2026-12-25" if task.middle_click.called else "14:04+8HD", x=10, y=1040
        )
        self._run(task, _make_catalog([entry]), camera=0.0)
        self.assertEqual(1, task.info["Cleared"])

    def test_add_marker_button_is_not_the_travel_button(self):
        task = self._make_task()
        button = task.wait_feature.return_value = Box(1351, 1007, 60, 30, name="gray_teleport")
        for text, expected in (("Add", None), ("添加", None), ("Fast Travel", button), ("快速旅行", button)):
            task.ocr.return_value = _ocr(text)
            self.assertIs(expected, task._travel_button(), text)

    def test_dead_team_calls_revive_and_stops(self):
        task = self._make_task()
        entry = WorldEntry("mob", "Wolf", "狼", "", {8: (Place(0, 0),)})
        catalog = _make_catalog([entry])
        task.choose("Wolf", "mob", 8, 5)
        task.ocr.side_effect = lambda *args, **kwargs: _ocr("0,0,10 2026-12-25", x=10, y=1040)
        task.in_combat.return_value = True
        task.combat_once.side_effect = CharDeadException("dead")

        self._run(task, catalog, camera=0.0)

        task.revive_action.assert_called_once()
        task.send_key_up.assert_any_call("w")
        task.mouse_up.assert_any_call(key="left")
        self.assertIn("defeated", task.info["Action"].lower())


if __name__ == "__main__":
    unittest.main()

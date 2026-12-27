import os
import sys
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

from PySide6.QtCore import Qt
from PySide6.QtGui import QIcon
from PySide6.QtWidgets import QApplication
from ok import og

from src.gui.FarmingTab import FarmingTab


class FakeFarmWorldTask:
    pass


class TestFarmingTab(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.app = QApplication.instance() or QApplication([])

    def setUp(self):
        self.task = Mock(enabled=False, config={}, info={})
        self.executor = Mock()
        self.executor.get_task_by_class.return_value = self.task
        self.app_patch = patch.object(
            og, "app", SimpleNamespace(tr=lambda text: text, start_controller=Mock())
        )
        self.mod_patch = patch.dict(
            sys.modules, {"src.task.FarmWorldTask": SimpleNamespace(FarmWorldTask=FakeFarmWorldTask)}
        )
        self.app_patch.start()
        self.mod_patch.start()
        self.tab = FarmingTab()
        self.tab.executor = self.executor
        self.tab.refresh_status()

    def tearDown(self):
        self.tab.close()
        self.tab.deleteLater()
        self.app.processEvents()
        self.mod_patch.stop()
        self.app_patch.stop()

    def test_start_disabled_without_choice_and_while_running(self):
        self.assertIsNone(self.tab.selected_entry())
        self.assertFalse(self.tab.start_button.isEnabled())
        self.assertFalse(self.tab.stop_button.isEnabled())

        self.tab.list_widget.setCurrentRow(0)
        self.assertTrue(self.tab.start_button.isEnabled())
        self.assertFalse(self.tab.stop_button.isEnabled())

        self.task.enabled = True
        self.tab.refresh_status()
        self.assertFalse(self.tab.start_button.isEnabled())
        self.assertTrue(self.tab.stop_button.isEnabled())

        self.tab.stop_clicked()
        self.task.disable.assert_called_once()
        self.task.unpause.assert_called_once()

    def test_each_kind_shows_only_its_own_ordered_by_places(self):
        map_id = self.tab.current_map_id()
        for kind in ("material", "mob", "gather", "chest"):
            with self.subTest(kind=kind):
                self.tab.kind_buttons[kind].click()
                count = self.tab.list_widget.count()
                self.assertGreater(count, 0)
                entries = [self.tab.list_widget.item(i).data(Qt.UserRole) for i in range(count)]
                self.assertTrue(all(entry.kind == kind for entry in entries))
                place_counts = [len(entry.places[map_id]) for entry in entries]
                self.assertEqual(place_counts, sorted(place_counts, reverse=True))

    def test_map_combo_has_only_maps_with_entries(self):
        used_maps = {map_id for entry in self.tab.catalog.entries for map_id in entry.places}
        combo_maps = [self.tab.map_combo.itemData(i) for i in range(self.tab.map_combo.count())]
        self.assertEqual(set(combo_maps), used_maps)
        if len(combo_maps) > 1:
            self.tab.map_combo.setCurrentIndex(1)
            selected_map = self.tab.current_map_id()
            for i in range(self.tab.list_widget.count()):
                entry = self.tab.list_widget.item(i).data(Qt.UserRole)
                self.assertIn(selected_map, entry.places)

    def test_search_narrows_list_english_and_chinese(self):
        self.tab.set_kind("chest")
        total = self.tab.list_widget.count()
        self.assertGreater(total, 1)

        self.tab.search_edit.setText("Standard")
        english_entries = [
            self.tab.list_widget.item(i).data(Qt.UserRole)
            for i in range(self.tab.list_widget.count())
        ]
        self.assertTrue(0 < len(english_entries) < total)
        self.assertTrue(any(e.title == "Standard Supply Chest" for e in english_entries))

        self.tab.search_edit.setText("基准")
        chinese_entries = [
            self.tab.list_widget.item(i).data(Qt.UserRole)
            for i in range(self.tab.list_widget.count())
        ]
        self.assertTrue(0 < len(chinese_entries) < total)
        self.assertTrue(any(e.chinese == "基准奇藏箱" for e in chinese_entries))

        self.tab.search_edit.setText("no_such_entry_xyz")
        self.assertEqual(self.tab.list_widget.count(), 0)
        self.assertFalse(self.tab.start_button.isEnabled())

    def test_a_material_shows_its_mobs_on_the_chosen_map_and_starts(self):
        self.tab.set_kind("material")
        self.tab.map_combo.setCurrentIndex(self.tab.map_combo.findData(906))
        self.tab.search_edit.setText("FF Exoswarm Core")
        self.assertEqual(1, self.tab.list_widget.count())
        item = self.tab.list_widget.item(0)
        self.assertIn("Flora Reindeer", item.text())
        self.assertNotIn("Kronablight", item.text())  # Not in Lahai-Roi.
        self.tab.list_widget.setCurrentRow(0)
        self.tab.start_clicked()
        self.assertEqual(("Exoswarm Core", "material", 906),
                         tuple(self.task.config[key] for key in ("Target", "Kind", "Map")))

    def test_start_writes_config_and_starts(self):
        self.tab.set_kind("chest")
        self.tab.search_edit.setText("Standard Supply Chest")
        self.assertEqual(self.tab.list_widget.count(), 1)
        self.tab.list_widget.setCurrentRow(0)
        self.tab.places_spin.setValue(12)

        self.tab.start_button.click()

        self.executor.get_task_by_class.assert_called_with(FakeFarmWorldTask)
        self.assertEqual(self.task.config, {
            "Target": "Standard Supply Chest",
            "Kind": "chest",
            "Map": self.tab.current_map_id(),
            "Places to Visit": 12,
        })
        og.app.start_controller.start.assert_called_once_with(self.task)

    def test_every_row_has_icon_without_raising_and_caches_pictures(self):
        for kind in ("material", "mob", "gather", "chest"):
            self.tab.set_kind(kind)
            for i in range(self.tab.list_widget.count()):
                item = self.tab.list_widget.item(i)
                self.assertIsInstance(item.icon(), QIcon)
                self.assertIn(item.data(Qt.UserRole).picture, self.tab._icons)

        with patch.object(Path, "is_file", side_effect=AssertionError("reloaded cached picture")):
            self.tab.refresh_list()

        self.assertIsInstance(self.tab._load_icon(""), QIcon)
        self.assertTrue(self.tab._load_icon("missing_picture.webp").isNull())

    def test_status_line_from_task_info(self):
        self.task.info = {"Cleared": 3, "Empty": 1}
        self.tab.refresh_status()
        text = self.tab.status_label.text()
        self.assertIn("Cleared: 3", text)
        self.assertIn("Empty: 1", text)


if __name__ == "__main__":
    unittest.main()

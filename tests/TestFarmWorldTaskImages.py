import unittest

from config import config
from ok.test.TaskTestCase import TaskTestCase
from src.overworld.farming import coordinates, map_view
from src.overworld.farming.catalog import Place, WorldCatalog
from src.task.FarmWorldTask import MAP_SCALE_1080, FarmWorldTask, _normalize

config['debug'] = True


class TestFarmWorldTaskImages(TaskTestCase):
    task_class = FarmWorldTask
    config = config

    def test_position_and_camera(self):
        self.set_image('tests/images/mini_map.png')
        self.assertEqual((-1175, 2126, 7), coordinates.parse(self.task._read_coord_text()))
        self.assertAlmostEqual(38, self.task._read_camera(), delta=12)

    def test_beacons_on_the_map(self):
        self.set_image('tests/images/path.png')
        icons = self.task._find_map_icons()
        self.assertFalse(coordinates.shown(self.task._read_coord_text()))
        # The map was dragged a little, and the arrow shows where the player really is.
        guess = map_view.MapView(MAP_SCALE_1080, (960, 540))
        view = map_view.fit(icons, WorldCatalog.load().beacons[8], Place(-1175, 2126), (960, 540), guess=guess)
        self.assertAlmostEqual(1209, view.origin[0], delta=10)
        self.assertAlmostEqual(465, view.origin[1], delta=10)

    def test_only_the_wanted_prompt(self):
        self.set_image('tests/images/absorb.png')
        self.assertTrue(self.task._has_wanted_prompt((_normalize('吸收'),), allow_scroll=False))
        self.assertFalse(self.task._has_wanted_prompt((_normalize('Basic Supply Chest'),), allow_scroll=False))


if __name__ == '__main__':
    unittest.main()

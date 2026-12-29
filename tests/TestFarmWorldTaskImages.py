import unittest

from config import config
from ok.test.TaskTestCase import TaskTestCase
from src.overworld.farming import coordinates, map_view, regions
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

    def test_reads_the_switch_map_list_of_every_region(self):
        # Screenshots of 29 December 2026, with the player's ID blacked out.
        names = {(region.name, region.part) for region in regions.REGIONS}
        shown = {
            "new_federation": ("New Federation", "Sierra Buffalo", 7, "Archspring Depths"),
            "dimmr_plains": ("Roya Frostlands", "Dimmr Plains", 4, "Dimmr Deep"),
            "frostlands_surface": ("Roya Frostlands", "Frostlands Surface", 5, "Tidelost Forest"),
            "lahai_roi": ("Roya Frostlands", "Lahai-Roi", 8, "Mawburrow Desert"),
            "septimont": ("Rinascita", "Septimont", 2, "Sanguis Plateaus"),
            "ragunna": ("Rinascita", "Ragunna", 8, "Thessaleo Fells"),
            "black_shores": ("The Black Shores", "", 3, "Chronorift Metropolis"),
            "mengzhou": ("Huanglong", "Mengzhou", 5, "Simulacrum Nexus of Mengzhou"),
            "jinzhou": ("Huanglong", "Jinzhou", 8, "Norfall Barrens"),
        }
        self.assertEqual(names, {(name, part) for name, part, *_ in shown.values()})
        for picture, (name, part, count, last) in shown.items():
            with self.subTest(picture):
                self.set_image(f'tests/images/switch_map/{picture}.webp')
                self.assertTrue(self.task._switch_list_open())
                for wanted in (name, part) if part else (name,):
                    box = self.task._find_region(wanted)
                    self.assertTrue(1050 < box.center()[0] < 1370, wanted)
                rows = self.task._area_rows()
                self.assertEqual((count, _normalize(last)), (len(rows), rows[-1][0]), rows)

    def test_recognises_where_the_switched_map_is(self):
        catalog = WorldCatalog.load()
        shown = {  # The place in the middle of the screen.
            "new_federation": (8, (11387, -3250)), "septimont": (8, (11978, 11510)), "ragunna": (8, (7127, 5803)),
            "black_shores": (8, (3068, 1292)), "mengzhou": (8, (-6915, -903)), "jinzhou": (8, (-1281, 563)),
            "dimmr_plains": (909, (1236, 955)), "lahai_roi": (906, (361, -6211)),
            "frostlands_surface": (8, None),  # A single beacon does not say where it is.
        }
        elsewhere = Place(100_000, 100_000)
        for picture, (map_id, middle) in shown.items():
            with self.subTest(picture):
                self.set_image(f'tests/images/switch_map/{picture}.webp')
                region = regions.region_of(map_id, Place(*middle or (-373, -8750)))
                icons = self.task._find_map_icons()
                view = regions.recognise(icons, catalog, region, elsewhere, (960, 540))
                if middle is None:
                    self.assertIsNone(view)
                    continue
                x, y = map_view.on_screen(view, elsewhere, Place(*middle))
                self.assertLess(abs(x - 960) + abs(y - 540), 8)
                for other in regions.REGIONS:
                    if other[:2] == region[:2] and other != region:
                        self.assertIsNone(regions.recognise(icons, catalog, other, elsewhere, (960, 540)), other)

    def test_only_the_wanted_prompt(self):
        self.set_image('tests/images/absorb.png')
        self.assertTrue(self.task._has_wanted_prompt((_normalize('吸收'),), allow_scroll=False))
        self.assertFalse(self.task._has_wanted_prompt((_normalize('Basic Supply Chest'),), allow_scroll=False))


if __name__ == '__main__':
    unittest.main()

import unittest
from pathlib import Path

import numpy as np

from src.overworld.farming.catalog import KINDS, Place, WorldCatalog
from src.overworld.farming.materials import MATERIALS
from src.overworld.farming.coordinates import first, near, parse, shown
from src.overworld.farming.minimap_camera import read_camera
from src.overworld.farming.planner import Leg, camps, next_leg
from src.overworld.farming.way_around import WayAround

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "assets/farming"


def _angle_diff(a: float, b: float) -> float:
    return (a - b + 180.0) % 360.0 - 180.0


class TestFarmingCore(unittest.TestCase):
    def test_reads_coordinates_as_printed(self):
        self.assertEqual(parse("81,-5213,333  2026-12-25 08:06:07+8  HD"), (81, -5213, 333))
        self.assertEqual(parse("731,-5152,4722026-12-2512:49:31+8 HD"), (731, -5152, 472))
        self.assertEqual(parse("0,5,32026-12"), (0, 5, 3))
        self.assertEqual(parse("102-5135,428"), (102, -5135, 428))
        self.assertEqual(parse("81.5213.3332026-12-2508:09:26+8HD"), (81, 5213, 333))
        self.assertEqual(parse("-641,-4976,379"), (-641, -4976, 379))
        for bad in ("", "91,-5132429", "102,5135428", "HD", "2026-12-25 08:06", "1,2,3,4", "1234567,5,6", "-691,670,642026.12"):
            self.assertIsNone(parse(bad), bad)
        # Read in the game on bright ground, where only the clock was readable.
        for clock in ("14:04+8HD", "3:44:05+8 HD", "2:11:48+8"):
            self.assertIsNone(parse(clock), clock)
        self.assertTrue(shown("2026-12-25 08:06"))
        self.assertTrue(shown("-641,-4976,379"))
        self.assertFalse(shown("HD"))

    def test_lost_signs_are_restored(self):
        self.assertEqual(near(Place(-15, -5090), 20, 5100), Place(-20, -5100))
        self.assertEqual(near(Place(15, -5090), 20, 5100), Place(20, -5100))
        # A printed minus is never dropped.
        self.assertEqual(near(Place(20, 5), -20, 5), Place(-20, 5))
        known = [Place(100, -5132)]
        self.assertEqual(first([(81, 5213, 3), (81, -5213, 3)], known), Place(81, -5213))
        self.assertEqual(first([(81, 5213, 3), (81, 5213, 3)], known), Place(81, -5213))
        self.assertEqual(first([(81, 5213, 3), (81, 5213, 3)], [Place(0, 5000)]), Place(81, 5213))
        self.assertIsNone(first([(500, 1, 3), (81, 5213, 3)], known))

    def test_a_material_joins_the_places_of_every_mob_that_drops_it(self):
        catalog = WorldCatalog.load(ASSETS)
        for material, names in MATERIALS.items():
            entry = catalog.find(material, "material")
            self.assertEqual(len(names), len(entry.mobs), material)
            for mob in entry.mobs:
                self.assertIn(mob, catalog.entries)
                for map_id, places in mob.places.items():
                    self.assertLessEqual(set(places), set(entry.places[map_id]), mob.title)
            for places in entry.places.values():
                self.assertEqual(len(places), len(set(places)))
            self.assertIsNone(catalog.find(material, "mob"))
        for grade in ("", "FF ", "lf "):
            self.assertEqual(["Exoswarm Core"], [e.title for e in catalog.on(906, grade + "exoswarm core", "material")])
        self.assertIsNone(WorldCatalog.parse(["map\t8\tMain"]).find("Warborn Core"))

    def test_mobs_are_grouped_into_camps_and_the_quickest_is_next(self):
        camp = [Place(0, 0), Place(5, 5), Place(-8, 3)]
        grouped = camps(camp)
        self.assertEqual(len(grouped), 1)
        self.assertIn(grouped[0], camp)
        self.assertEqual(len(camps(camp + [Place(200, 0)])), 2)
        here = Place(0, 60)
        self.assertEqual(next_leg(here, [Place(0, 0), Place(3000, 0)], [Place(3010, 0)]), Leg(Place(0, 0), None))
        self.assertEqual(next_leg(here, [Place(3000, 0)], [Place(3010, 0)]), Leg(Place(3000, 0), Place(3010, 0)))
        self.assertIsNone(next_leg(here, [Place(3000, 0)], [Place(0, 0)]))
        # Next to a beacon beats a long walk.
        self.assertEqual(
            next_leg(here, [Place(180, 100), Place(900, 100)], [Place(905, 100)]).camp,
            Place(900, 100),
        )

    def test_the_world_list_is_read_and_searched(self):
        catalog = WorldCatalog.parse(
            [
                "map\t906\tLahai-Roi",
                "beacon\t906\t100\t-5132",
                "mob\tZip Zap\t噼啪啪\ta.webp",
                "at\t906\t-1034\t-5420\t5\t6",
                "gather\t\t无名\t",
                "at\t8\t1\t2",
                "chest\tBox\t箱\t",
                "at\t906\t7\t8",
                "",
            ]
        )
        self.assertEqual(catalog.maps[906], "Lahai-Roi")
        self.assertEqual(catalog.beacons[906], (Place(100, -5132),))
        self.assertEqual(catalog.on(906, "zip")[0].places[906], (Place(-1034, -5420), Place(5, 6)))
        self.assertEqual(catalog.on(8, "名")[0].title, "无名")
        self.assertEqual(catalog.on(906, "wolf"), [])
        self.assertEqual([entry.title for entry in catalog.on(906)], ["Box", "Whisperin Core", "Zip Zap"])
        self.assertEqual([entry.title for entry in catalog.on(906, kind="mob")], ["Zip Zap"])
        self.assertEqual(catalog.on(906, "zip")[0].picture, "a.webp")
        self.assertEqual(catalog.find("Zip Zap", "mob").picture, "a.webp")
        self.assertEqual(catalog.find("噼啪啪", "mob").english, "Zip Zap")
        self.assertIsNone(catalog.find("Zip Zap", "chest"))
        self.assertIsNone(catalog.find(""))

    def test_the_map_is_guessed_from_the_nearest_beacon(self):
        catalog = WorldCatalog(
            {8: "Main", 906: "Lahai-Roi"},
            {8: (Place(90, -5000), Place(12454, -5677)), 906: (Place(100, -5132),)},
            (),
        )
        self.assertEqual(catalog.likely_map((12570, 5363, 403), 906), 8)
        self.assertEqual(catalog.likely_map((90, -5010, 403), 906), 906)

    def test_real_catalog(self):
        catalog = WorldCatalog.load(ASSETS)
        for kind in KINDS:
            self.assertTrue(any(entry.kind == kind for entry in catalog.entries), kind)
        for entry in catalog.entries:
            if entry.picture:
                self.assertTrue((ASSETS / "pictures" / entry.picture).is_file(), entry.picture)
        junrock = catalog.find("Vanguard Junrock", "mob")
        self.assertIsNotNone(junrock)
        self.assertEqual(len(junrock.places[8]), 100)

    def test_way_around_detours_around_wall(self):
        way = WayAround()
        start, goal = Place(100, -5155), Place(100, -5200)
        self.assertEqual(way.next(start, goal), goal)
        way.stuck(start, 0.0)
        step = way.next(start, goal)
        self.assertNotEqual(step, goal)
        self.assertGreater(abs(step.x - 100), 0)

    def test_camera_direction_from_synthetic_wedge(self):
        yy, xx = np.mgrid[0:300, 0:450]
        angle = np.degrees(np.arctan2(xx - 300.0, 153.0 - yy))
        base = 90 + np.where((xx >= 330) & (xx <= 336), 60, 0)
        for wedge in range(0, 360, 30):
            gray = (base + np.where(np.abs(_angle_diff(angle, wedge)) < 34.0, 30, 0)).astype(np.uint8)
            got = read_camera(gray, (300.0, 153.0), 104.0)
            self.assertIsNotNone(got, f"wedge {wedge}")
            self.assertAlmostEqual(_angle_diff(got, wedge), 0.0, delta=4.0)
        self.assertIsNone(read_camera(base.astype(np.uint8), (300.0, 153.0), 104.0))



if __name__ == "__main__":
    unittest.main()

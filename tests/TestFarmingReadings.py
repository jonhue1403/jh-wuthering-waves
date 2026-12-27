import unittest

import cv2
import numpy as np

from src.overworld.farming.coordinates import near, parse, shown
from src.overworld.farming.catalog import Place
from src.overworld.farming.minimap_camera import read_camera

# What the OCR really returned for the bottom left corner of tests/images/<name>.png.
READ = {
    "mini_map": ("-1175,2126,72025-04-0909:24", (-1175, 2126, 7)),
    "in_combat3": ("11371,13951,2492025-10-0914:31:50+", (11371, 13951, 249)),
    "con_full": ("9067,6150,354 2025-04-1512:17", (9067, 6150, 354)),
    "all_cd_1080p": ("9830.8280.-1298 2025-05-09", (9830, 8280, -1298)),
    # Two pieces that overlap by one digit, so the height is wrong here; only x and y steer.
    "stars": ("9194,5001,122025-04-0618:05", (9194, 5001, 12)),
    "luhesi_lib_in_cd": ("38,-5588,-182026-02-2611:10:33+8", (38, -5588, -18)),
    "33forte": ("699-184,302026-04-3020:30:59+8", (699, -184, 30)),
}

# Where the lighter wedge points, checked by eye. The minimap is the feature box `box_minimap`.
CAMERA = {"33_forte_2": 312, "cloud_target_locked": 74, "echo2": 22, "mini_map": 38, "cloud_world_unlocked": 222,
          "douling_gua_g": 150, "aemeath_lib": 200, "33forte": 142}


class TestFarmingReadings(unittest.TestCase):
    def test_real_readings(self):
        for name, (text, expected) in READ.items():
            with self.subTest(name):
                self.assertEqual(expected, parse(text))
                self.assertTrue(shown(text))

    def test_half_a_reading_is_not_a_position(self):
        self.assertIsNone(parse("915,2527"))
        self.assertIsNone(parse(""))
        self.assertFalse(shown(""))

    def test_lost_minus_sign(self):
        self.assertEqual(Place(-699, -184), near(Place(-700, -180), 699, -184))

    def test_camera_direction(self):
        for name, expected in CAMERA.items():
            with self.subTest(name):
                gray = cv2.imread(f"tests/images/{name}.png", cv2.IMREAD_GRAYSCALE)
                scale = gray.shape[0] / 1080
                angle = read_camera(gray, (129 * scale, 120.5 * scale), 93 * scale)
                self.assertIsNotNone(angle)
                self.assertLessEqual(abs(angle - expected), 12)


if __name__ == "__main__":
    unittest.main()

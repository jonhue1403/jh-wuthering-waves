import unittest

import cv2
import numpy as np

from src.overworld.farming import coord_digits


def _screen(name, height=1080):
    frame = np.zeros((1080, 1920, 3), np.uint8)
    frame[1020:, :500] = cv2.imread(f"tests/images/{name}.png")
    return cv2.resize(frame, (height * 16 // 9, height), interpolation=cv2.INTER_AREA if height < 1080 else cv2.INTER_CUBIC)


class TestFarmingDigits(unittest.TestCase):
    def test_reads_the_coordinates_on_bright_grass(self):
        self.assertEqual("11453,-3856,36", coord_digits.read(_screen("coords_on_bright_grass")))

    def test_reads_other_sizes(self):
        for height in (1080, 1440, 2160):
            with self.subTest(height=height):
                self.assertEqual("11544,-3511,-524", coord_digits.read(_screen("coords_underwater", height)))

    def test_reads_nothing_where_nothing_is_printed(self):
        noise = np.random.default_rng(1).integers(0, 255, (1080, 1920, 3), np.uint8)
        for frame in (noise, np.zeros_like(noise), cv2.imread("tests/images/mini_map.png")):
            self.assertEqual("", coord_digits.read(frame))


if __name__ == "__main__":
    unittest.main()

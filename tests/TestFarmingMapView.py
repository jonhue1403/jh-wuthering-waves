import math
import random
import time
import unittest
from pathlib import Path

import cv2

from src.overworld.farming.catalog import Place
from src.overworld.farming.map_view import MapView, fit, looks_locked, on_screen

WORLD_TXT = Path(__file__).resolve().parents[1] / "android" / "app" / "src" / "main" / "assets" / "world.txt"
CENTER = (960.0, 540.0)
WIDTH, HEIGHT = 1920.0, 1080.0


def load_beacons() -> dict[int, list[Place]]:
    by_map: dict[int, list[Place]] = {}
    with WORLD_TXT.open("r", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\r\n").split("\t")
            if len(parts) == 4 and parts[0] == "beacon":
                by_map.setdefault(int(parts[1]), []).append(Place(int(parts[2]), int(parts[3])))
    return by_map


class TestFarmingMapView(unittest.TestCase):
    def test_grey_beacons_are_locked(self):
        # Two grey and two blue beacons of a real map, each in the middle of 120 pixels.
        picture = cv2.imread("tests/images/map_beacons.png")
        self.assertEqual([True, True, False, False], [looks_locked(picture, 60 + 120 * i, 60) for i in range(4)])

    @classmethod
    def setUpClass(cls):
        cls.beacons_by_map = load_beacons()
        cls.main_beacons = cls.beacons_by_map[8]

    def test_on_screen(self):
        view = MapView(2.0, (960.0, 540.0))
        self.assertEqual(on_screen(view, Place(100, 200), Place(110, 195)), (980.0, 530.0))

    def test_synthetic_world_beacons_50_cases(self):
        beacons = self.main_beacons
        right = 0
        wrong = 0
        for seed in range(50):
            rng = random.Random(1000 + seed)
            # Pick a view that shows at least 4 beacons, with origin up to half a screen off center.
            for _ in range(200):
                anchor = rng.choice(beacons)
                here = Place(anchor.x + rng.randint(-600, 600), anchor.y + rng.randint(-400, 400))
                scale = math.exp(rng.uniform(math.log(0.35), math.log(2.5)))
                ox = CENTER[0] + rng.uniform(-0.45 * WIDTH, 0.45 * WIDTH)
                oy = CENTER[1] + rng.uniform(-0.45 * HEIGHT, 0.45 * HEIGHT)
                true_view = MapView(scale, (ox, oy))
                visible = []
                for b in beacons:
                    px, py = on_screen(true_view, here, b)
                    if 15.0 <= px <= WIDTH - 15.0 and 15.0 <= py <= HEIGHT - 15.0:
                        visible.append((px, py))
                if len(visible) >= 4:
                    break
            else:
                self.fail(f"Could not generate synthetic case for seed {seed}")

            # Drop some beacons as missed icons, keeping at least 3 true icons.
            rng.shuffle(visible)
            n_keep = rng.randint(max(3, int(len(visible) * 0.65)), len(visible))
            icons = []
            for px, py in visible[:n_keep]:
                r = rng.uniform(0.0, 3.0)
                a = rng.uniform(0.0, 2.0 * math.pi)
                icons.append((px + r * math.cos(a), py + r * math.sin(a)))

            # Add false icons, up to a third of the total icons.
            max_false = max(0, min(len(icons) // 2, len(icons) - 1))
            n_false = rng.randint(0, max_false)
            for _ in range(n_false):
                icons.append((rng.uniform(0.0, WIDTH), rng.uniform(0.0, HEIGHT)))
            rng.shuffle(icons)

            got = fit(icons, beacons, here, CENTER)
            if got is None:
                continue
            scale_err = abs(got.scale - true_view.scale) / true_view.scale
            origin_err = math.hypot(got.origin[0] - true_view.origin[0], got.origin[1] - true_view.origin[1])
            if scale_err <= 0.05 and origin_err <= 15.0:
                right += 1
            else:
                wrong += 1

        self.assertEqual(wrong, 0, f"got {wrong} wrong answers ({right}/50 right)")
        self.assertGreaterEqual(right, 48, f"only {right}/50 right")

    def test_too_few_icons_returns_none(self):
        beacons = self.main_beacons
        here = beacons[30]
        view = MapView(1.0, CENTER)
        pts = [on_screen(view, here, b) for b in beacons[30:32]]
        self.assertIsNone(fit([], beacons, here, CENTER))
        self.assertIsNone(fit(pts[:1], beacons, here, CENTER))
        self.assertIsNone(fit(pts[:2], beacons, here, CENTER))
        self.assertIsNone(fit([], beacons, here, CENTER, guess=view))
        self.assertIsNone(fit(pts[:1], beacons, here, CENTER, guess=view))

    def test_dragged_map_with_guess(self):
        beacons = self.main_beacons
        old_view = MapView(1.15, CENTER)
        dragged = MapView(1.15, (CENTER[0] + 1800.0, CENTER[1] - 1100.0))
        anchor = Place(-450, 1200)
        here = Place(
            round(anchor.x + (dragged.origin[0] - CENTER[0]) / dragged.scale),
            round(anchor.y + (dragged.origin[1] - CENTER[1]) / dragged.scale),
        )
        visible = [
            on_screen(dragged, here, b)
            for b in beacons
            if 0.0 <= on_screen(dragged, here, b)[0] <= WIDTH
            and 0.0 <= on_screen(dragged, here, b)[1] <= HEIGHT
        ]
        self.assertGreaterEqual(len(visible), 4)
        noisy = [(x + (2.0 if i % 2 == 0 else -2.0), y - (1.5 if i % 2 == 0 else -1.5))
                 for i, (x, y) in enumerate(visible)]
        self.assertIsNone(fit(noisy, beacons, here, CENTER))
        got = fit(noisy, beacons, here, CENTER, guess=old_view)
        self.assertIsNotNone(got)
        self.assertAlmostEqual(got.scale, old_view.scale, places=6)
        self.assertLessEqual(math.hypot(got.origin[0] - dragged.origin[0], got.origin[1] - dragged.origin[1]), 6.0)

        # Two noisy icons on an unambiguous beacon set also succeed with a guess, not without.
        small = [Place(0, 0), Place(310, 140), Place(740, -210), Place(-480, 520)]
        two_here = Place(1500, -900)
        two_dragged = MapView(1.15, (CENTER[0] + 1700.0, CENTER[1] - 1050.0))
        p0, p1 = on_screen(two_dragged, two_here, small[0]), on_screen(two_dragged, two_here, small[1])
        noisy_two = [(p0[0] + 2.0, p0[1] - 1.5), (p1[0] - 2.0, p1[1] + 1.5)]
        self.assertIsNone(fit(noisy_two, small, two_here, CENTER))
        got_two = fit(noisy_two, small, two_here, CENTER, guess=old_view)
        self.assertIsNotNone(got_two)
        self.assertAlmostEqual(got_two.scale, old_view.scale, places=6)
        self.assertLessEqual(math.hypot(got_two.origin[0] - two_dragged.origin[0], got_two.origin[1] - two_dragged.origin[1]), 6.0)

    def test_real_path_png(self):
        here = Place(-1175, 2126)
        icons = [(1022, 454), (1351, 666), (1805, 658), (1824, 886), (1482, 945), (1585, 357)]
        got = fit(icons, self.main_beacons, here, CENTER)
        self.assertIsNotNone(got)
        self.assertAlmostEqual(got.scale, 1.10, delta=0.03)
        self.assertLessEqual(math.hypot(got.origin[0] - 1209.0, got.origin[1] - 465.0), 8.0)
        projected = [on_screen(got, here, b) for b in self.main_beacons]
        for ix, iy in icons:
            self.assertLessEqual(min(math.hypot(ix - px, iy - py) for px, py in projected), 12.0)

    def test_rejects_out_of_range_scale(self):
        beacons = self.main_beacons
        here = Place(-400, 1200)
        for bad_scale in (0.15, 8.0):
            view = MapView(bad_scale, CENTER)
            icons = [on_screen(view, here, b) for b in beacons if math.hypot(b.x - here.x, b.y - here.y) < 1500][:6]
            self.assertGreaterEqual(len(icons), 3)
            self.assertIsNone(fit(icons, beacons, here, CENTER))

    def test_ambiguous_layout_returns_none(self):
        beacons = [Place(0, 0), Place(200, 0), Place(400, 0), Place(600, 0), Place(800, 0)]
        here = Place(400, 0)
        # Three evenly spaced icons match multiple shifted origins equally well.
        icons = [(760.0, 540.0), (960.0, 540.0), (1160.0, 540.0)]
        self.assertIsNone(fit(icons, beacons, here, CENTER))

    def test_resolution_scaled_bounds(self):
        beacons = self.main_beacons
        here = Place(-400, 1200)
        center_720 = (640.0, 360.0)
        # 0.25 px/m at 720p equals 0.375 px/m at 1080p, inside 0.3..6.
        true_view = MapView(0.25, center_720)
        icons = []
        for b in beacons:
            px, py = on_screen(true_view, here, b)
            if 0.0 <= px <= 1280.0 and 0.0 <= py <= 720.0:
                icons.append((px, py))
        self.assertGreaterEqual(len(icons), 4)
        got = fit(icons, beacons, here, center_720)
        self.assertIsNotNone(got)
        self.assertAlmostEqual(got.scale, 0.25, delta=0.01)

    def test_performance_25_icons_150_beacons(self):
        rng = random.Random(42)
        beacons = list(self.main_beacons)
        while len(beacons) < 150:
            beacons.append(Place(rng.randint(-1500, 500), rng.randint(200, 2200)))
        here = Place(-400, 1200)
        true_view = MapView(0.6, CENTER)
        visible = [
            on_screen(true_view, here, b)
            for b in beacons
            if 0.0 <= on_screen(true_view, here, b)[0] <= WIDTH
            and 0.0 <= on_screen(true_view, here, b)[1] <= HEIGHT
        ]
        icons = [(px + rng.uniform(-2.0, 2.0), py + rng.uniform(-2.0, 2.0)) for px, py in visible[:18]]
        while len(icons) < 25:
            icons.append((rng.uniform(0.0, WIDTH), rng.uniform(0.0, HEIGHT)))

        start = time.perf_counter()
        got = fit(icons, beacons, here, CENTER)
        elapsed = time.perf_counter() - start
        self.assertIsNotNone(got)
        self.assertLess(elapsed, 1.0, f"fit took {elapsed:.3f}s")
        self.assertAlmostEqual(got.scale, true_view.scale, delta=0.02)
        self.assertLessEqual(math.hypot(got.origin[0] - true_view.origin[0], got.origin[1] - true_view.origin[1]), 10.0)


if __name__ == "__main__":
    unittest.main()

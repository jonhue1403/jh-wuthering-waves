import math
import random
import unittest
from collections.abc import Callable

from src.overworld.farming.catalog import Place
from src.overworld.farming.walker import PUSH_SECONDS, SECONDS_PER_METER, WALK_BASE_SECONDS, Walker
from src.overworld.farming.way_around import WayAround


def _turn(degrees: float) -> float:
    return (degrees % 360.0 + 540.0) % 360.0 - 180.0


class _World:
    """Small simulated world matching HuntWorld's movement, climbing and reading latency."""

    def __init__(
        self,
        x: float,
        y: float,
        camp: Place,
        blocked: Callable[[float, float], bool] = lambda _x, _y: False,
        ground: Callable[[float, float], float] = lambda _x, _y: 0.0,
        overhang: Callable[[float, float], bool] = lambda _x, _y: False,
        camera: float = 40.0,
        drift: float = 0.03,
        latency: float = 0.1,
        printer: Callable[[str], str] = lambda text: text,
        minimap_camera: bool = True,
    ) -> None:
        self.x = x
        self.y = y
        self.camp = camp
        self.blocked = blocked
        self.ground = ground
        self.overhang = overhang
        self.camera = camera
        self.drift = drift
        self.latency = latency
        self.printer = printer
        self.minimap_camera = minimap_camera
        self.height = ground(x, y)
        self.now = 1.0
        self.falls = 0
        self._on_wall = 0

    def _see(self) -> tuple[str, float | None, float]:
        text = self.printer(f"{math.floor(self.x)},{math.floor(self.y)},{333 + int(self.height)}")
        cam = self.camera + (int(round(self.now * 10)) % 5 - 2) * 2 if self.minimap_camera else None
        return text + " 2026-12-25 08:06:07+8 HD", cam, self.now

    def _move(self, heading: float, distance: float) -> None:
        stick = _turn(heading - self.camera)
        direction = math.radians(heading)
        if self.height > self.ground(self.x, self.y) + 0.5:
            self._on_wall += 1
        else:
            self._on_wall = 0
        if self._on_wall > 60:
            self.height = self.ground(self.x, self.y)
            self._on_wall = 0
            self.falls += 1
        step = distance / 6.0
        for _ in range(6):
            nx = self.x + math.sin(direction) * step
            ny = self.y - math.cos(direction) * step
            wall = self.ground(nx, ny) - self.height
            if self.height > self.ground(self.x, self.y) + 1.0 or wall > 1.0:
                top = self.ground(self.x, self.y) + 9.0 if self.overhang(nx, ny) else self.ground(nx, ny)
                self.height = max(self.ground(self.x, self.y), min(top, self.height + math.cos(math.radians(stick)) * step * 0.2))
                if self.height >= self.ground(nx, ny):
                    self.x = nx
                    self.y = ny
                    self.height = self.ground(nx, ny)
            elif not self.blocked(nx, ny):
                self.x = nx
                self.y = ny
                self.height = self.ground(nx, ny)
        self.camera = _turn(self.camera + max(-90.0, min(90.0, stick)) * self.drift)

    def run(self, walker: Walker, limit: float = 600.0) -> str:
        walker.start(Place(math.floor(self.x), math.floor(self.y)), int(self.height), self.camp, self.now)
        end = self.now + limit
        busy_until = 0.0
        arrives_at = 0.0
        coming: tuple[str, float | None, float] | None = None
        while self.now < end:
            self.now = round(self.now + 0.1, 3)
            if self.now >= arrives_at:
                if coming is not None:
                    walker.saw(coming[0], coming[1], self.now)
                coming = self._see()
                arrives_at = self.now + self.latency
            if self.now < busy_until:
                continue
            action = walker.step(self.now)
            if action.kind in ("arrived", "give_up"):
                return action.kind
            if action.kind == "walk":
                self._move(action.heading, 2.5 * action.seconds / PUSH_SECONDS)
                busy_until = self.now + action.seconds
            elif action.kind == "jump":
                self._move(action.heading, 1.5)
                busy_until = self.now + 0.3
            elif action.kind == "release":
                if self.height > self.ground(self.x, self.y) + 1.0:
                    self.height = self.ground(self.x, self.y)
                    self.falls += 1
                busy_until = self.now + 0.1
        return "timeout"


def _courses() -> list[tuple[str, Callable[[float, float], bool]]]:
    items: list[tuple[str, Callable[[float, float], bool]]] = []
    for length in (30, 60, 100):
        for middle in (-20, 0, 20):
            items.append(
                (
                    f"wall {length} at {middle}",
                    lambda x, y, l=length, m=middle: abs(y + 50) < 2 and abs(x - m) < l / 2.0,
                )
            )
    for depth in (10, 25):
        for width in (20, 40):
            items.append(
                (
                    f"dead end {width} by {depth}",
                    lambda x, y, d=depth, w=width: (
                        (abs(y + 60) < 2 and abs(x) < w / 2.0)
                        or (abs(abs(x) - w / 2.0) < 2 and -60.0 <= y <= -60.0 + d)
                    ),
                )
            )
    for seed in range(1, 16):
        rng = random.Random(seed)
        rocks = [(rng.randrange(-45, 45), rng.randrange(-88, -12), rng.randrange(4, 13)) for _ in range(9)]
        items.append(
            (
                f"rocks {seed}",
                lambda x, y, r=rocks: any(math.hypot(x - rx, y - ry) < rad for rx, ry, rad in r),
            )
        )
    for gap in (-45, -25, 0, 25, 45):
        items.append(
            (
                f"gap at {gap}",
                lambda x, y, g=gap: abs(y + 50) < 2 and abs(x - g) > 5 and abs(x) < 90,
            )
        )
    for shift in (12, 25):
        items.append(
            (
                f"two walls {shift}",
                lambda x, y, s=shift: (abs(y + 35) < 2 and -s < x < 70) or (abs(y + 65) < 2 and -70 < x < s),
            )
        )
    return items


class TestFarmingWalker(unittest.TestCase):
    def test_reaches_goal_on_open_ground(self):
        camp = Place(60, -5160)
        for camera in (0.0, 90.0, 180.0, -120.0):
            world = _World(100.0, -5135.0, camp, camera=camera)
            result = world.run(Walker(WayAround()))
            self.assertEqual(result, "arrived", f"camera {camera}")
            self.assertLessEqual(math.hypot(world.x - camp.x, world.y - camp.y), 8.0)

    def test_walks_around_a_wall(self):
        camp = Place(100, -5200)
        world = _World(100.0, -5135.0, camp, blocked=lambda x, y: -5165.0 <= y <= -5160.0 and 92.0 <= x <= 108.0)
        self.assertEqual(world.run(Walker(WayAround())), "arrived")

    def test_escapes_u_shaped_pocket(self):
        camp = Place(1000, -5100)
        world = _World(
            1000.0,
            -5000.0,
            camp,
            blocked=lambda x, y: (
                (abs(y + 5060) < 2 and abs(x - 1000) < 20)
                or (abs(abs(x - 1000) - 20) < 2 and -5060.0 <= y <= -5035.0)
            ),
        )
        self.assertEqual(world.run(Walker(WayAround())), "arrived")

    def test_gives_up_on_closed_ring_within_time_limit(self):
        camp = Place(1000, -5100)
        world = _World(1000.0, -5000.0, camp, blocked=lambda x, y: math.hypot(x - 1000, y + 5000) >= 15.0)
        start = world.now
        result = world.run(Walker(WayAround()))
        self.assertEqual(result, "give_up")
        limit = WALK_BASE_SECONDS + 100.0 * SECONDS_PER_METER
        self.assertLessEqual(world.now - start, limit + 1.0)

    def test_lost_minus_signs_and_misreads_do_not_lead_astray(self):
        camp = Place(-40, -5160)
        count = 0

        def corrupt(text: str) -> str:
            nonlocal count
            count += 1
            if count % 5 == 0:
                return text.replace(",-5", ",-6")
            if count % 7 == 0:
                return text.replace(",", "")
            if count % 2 == 0:
                return text.replace("-", "")
            return text

        world = _World(60.0, -5135.0, camp, printer=corrupt)
        self.assertEqual(world.run(Walker(WayAround())), "arrived")

    def test_misread_rejected_until_three_agreeing_readings(self):
        walker = Walker(WayAround())
        walker.start(Place(100, -5000), 0, Place(100, -5100), 0.0)
        self.assertFalse(walker.saw("500,-5000,0", 0.0, 0.1))
        self.assertEqual(walker.here, Place(100, -5000))
        # Disagreeing jumps stay rejected.
        self.assertFalse(walker.saw("900,-5000,0", 0.0, 0.2))
        self.assertFalse(walker.saw("1300,-5000,0", 0.0, 0.3))
        self.assertEqual(walker.here, Place(100, -5000))
        # Three agreeing readings are believed.
        self.assertFalse(walker.saw("500,-5000,0", 0.0, 0.4))
        self.assertFalse(walker.saw("502,-5000,0", 0.0, 0.5))
        self.assertTrue(walker.saw("504,-5000,0", 0.0, 0.6))
        self.assertEqual(walker.here, Place(504, -5000))

    def test_stuck_without_a_camera_direction_tries_another_side(self):
        walker = Walker(WayAround())
        walker.start(Place(0, 0), 0, Place(0, -100), 0.0)
        kinds = []
        for tick in range(200):
            walker.saw("0,0,0", None, tick * 0.1)
            kinds.append(walker.step(tick * 0.1))
        self.assertTrue(any(step.kind == "jump" for step in kinds))
        self.assertTrue(any(step.kind == "walk" and abs(step.heading) > 90 for step in kinds))

    def test_most_obstacles_are_walked_around(self):
        courses = _courses()
        missed: list[str] = []
        total = 0
        for latency in (0.1, 1.2):
            for name, blocked in courses:
                total += 1
                camp = Place(1000, -5100)
                world = _World(
                    1000.0,
                    -5000.0,
                    camp,
                    blocked=lambda x, y, fn=blocked: fn(x - 1000.0, y + 5000.0),
                    latency=latency,
                )
                if world.run(Walker(WayAround())) != "arrived":
                    missed.append(f"{name} ({latency})")
        print(f"Reached {total - len(missed)}/{total} simulated courses")
        self.assertLessEqual(len(missed), 2, f"missed {len(missed)}: {missed}")

    def test_cliffs_are_climbed_or_walked_around(self):
        camp = Place(1000, -5100)
        # The phone test also has -75 degrees. On the PC the task turns the camera to the heading first, so that cannot occur.
        for camera in (0.0, 60.0):
            for cliff in (4.0, 12.0, 25.0):
                world = _World(
                    1000.0,
                    -5000.0,
                    camp,
                    ground=lambda _x, y, c=cliff: c if y < -5050 else 0.0,
                    camera=camera,
                    drift=0.0,
                )
                self.assertEqual(world.run(Walker(WayAround())), "arrived", f"camera {camera}, cliff {cliff}")
                self.assertEqual(world.falls, 0)
        for camera in (0.0, 60.0):
            for width in (20, 50):
                high = _World(
                    1000.0,
                    -5000.0,
                    camp,
                    ground=lambda x, y, w=width: 60.0 if -5060 < y < -5050 and abs(x - 1000) < w / 2 else 0.0,
                    camera=camera,
                    drift=0.0,
                )
                self.assertEqual(high.run(Walker(WayAround())), "arrived", f"high cliff camera {camera}, width {width}")
                over = _World(
                    1000.0,
                    -5000.0,
                    camp,
                    ground=lambda x, y, w=width: 30.0 if -5060 < y < -5050 and abs(x - 1000) < w / 2 else 0.0,
                    overhang=lambda _x, _y: True,
                    camera=camera,
                    drift=0.0,
                )
                self.assertEqual(over.run(Walker(WayAround())), "arrived", f"overhang camera {camera}, width {width}")


if __name__ == "__main__":
    unittest.main()

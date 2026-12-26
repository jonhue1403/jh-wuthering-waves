"""Walking decisions ported from HuntRunner's WALK phase, without any input or screen access."""

from __future__ import annotations

import math
from collections import deque
from typing import NamedTuple

from . import coordinates
from .catalog import Place
from .way_around import WayAround

PUSH_SECONDS = 0.6
NUDGE_SECONDS = 0.25
ARRIVED = 6.0
NEAR_ITEM = 10.0
WALK_BASE_SECONDS = 90.0
SECONDS_PER_METER = 1.0
UNREADABLE_SECONDS = 15.0
STUCK_SECONDS = 3.0
CLIMB_SECONDS = 3.0
FALL = 4
RUN_SPEED = 4.0

_WAIT_FOR_CAMERA = 1.0
_REACH_BASE = 20.0
_REACH_SPEED = 15.0
_MAX_STRAYS = 3
_EXPECTED_STEP = 6
_PROGRESS_DISTANCE = 4.0
_PROGRESS_HEIGHT = 1
_CLIMB_RADIUS = 2.0
_HEADING_CHANGE = 12.0
_CAMERA_KNOWN_TOL = 40.0
_CAMERA_SEEN_TOL = 15.0
_JUMPS = 3
_BLIND_DETOUR_STEPS = 4
_BLIND_DETOUR_ANGLE = 100.0


def _bearing(src: Place, dst: Place) -> float:
    return math.degrees(math.atan2(dst.x - src.x, src.y - dst.y))


def _turn(degrees: float) -> float:
    return (degrees % 360.0 + 540.0) % 360.0 - 180.0


def _mirrored(place: Place) -> Place:
    return Place(abs(place.x), abs(place.y))


class Step(NamedTuple):
    """One walking decision: walk, jump, release, wait, arrived or give_up."""

    kind: str
    heading: float
    seconds: float


class Walker:
    """Follows coordinates and camera angle toward a camp, detouring around obstacles."""

    def __init__(self, way: WayAround) -> None:
        self._way = way
        self.here = Place(0, 0)
        self.height = 0
        self.camera: float | None = None
        self._camera_seen: float | None = None
        self._camp = Place(0, 0)
        self._arrived = ARRIVED
        self._walk_at = 0.0
        self._walk_limit = WALK_BASE_SECONDS
        self._here_at = 0.0
        self._progress_at = Place(0, 0)
        self._best_height = 0
        self._progress_time = 0.0
        self._detours = 0
        self._trail: list[tuple[float, Place, int]] = []
        self._climbing = False
        self._queue: deque[Step] = deque()
        self._moved = False
        self._heading: float | None = None
        self._strays: list[Place] = []

    @property
    def distance(self) -> float:
        return self.here.distance_to(self._camp)

    def start(self, here: Place, height: int, camp: Place, now: float, arrived: float = ARRIVED,
              limit: float | None = None) -> None:
        """Begin walking from ``here`` at ``height`` toward ``camp``, for at most ``limit`` seconds."""
        self.here = here
        self.height = height
        self._camp = camp
        self._arrived = arrived
        self._walk_at = now
        self._walk_limit = WALK_BASE_SECONDS + here.distance_to(camp) * SECONDS_PER_METER if limit is None else limit
        self._here_at = now
        self._progress_at = here
        self._best_height = height
        self._progress_time = now
        self._detours = 0
        self._trail.clear()
        self._climbing = False
        self._queue.clear()
        self._moved = False
        self._heading = None
        self._strays.clear()

    def time_left(self, now: float) -> float:
        return self._walk_limit - (now - self._walk_at)

    def saw(self, text: str, camera: float | None, now: float) -> bool:
        """Process one coordinate and camera reading; False when the text made no sense."""
        seen = coordinates.parse(text)
        if seen is None:
            return False
        before = self.here
        # Close to zero both signs are near, so lean the way the player is walking.
        if self._heading is not None:
            angle = math.radians(self._heading)
            expected = Place(
                before.x + round(_EXPECTED_STEP * math.sin(angle)),
                before.y - round(_EXPECTED_STEP * math.cos(angle)),
            )
        else:
            expected = before
        place = coordinates.near(expected, seen[0], seen[1])
        reach = _REACH_BASE + (now - self._here_at) * _REACH_SPEED
        # A misread digit looks like a leap; three agreeing leaps in a row are believed.
        if _mirrored(place).distance_to(_mirrored(before)) > reach:
            if self._strays and _mirrored(place).distance_to(_mirrored(self._strays[-1])) <= _REACH_BASE:
                self._strays.append(place)
            else:
                self._strays = [place]
            if len(self._strays) < _MAX_STRAYS:
                return False
        self._strays.clear()
        # Falling off a wall means it is too high or hangs over, so try elsewhere next time.
        fell = self._climbing and self.height - seen[2] >= FALL
        self.here = place
        self.height = seen[2]
        self._here_at = now
        self._trail = [entry for entry in self._trail if now - entry[0] <= CLIMB_SECONDS]
        if self._trail:
            _, at, low = self._trail[0]
            self._climbing = self.height > low and self.here.distance_to(at) <= _CLIMB_RADIUS
        else:
            self._climbing = False
        self._trail.append((now, self.here, self.height))
        if fell:
            self._best_height = self.height
            self._heading = None
            self._way.stuck(self.here, _bearing(self.here, self._way.next(self.here, self._camp)))
        if camera is not None:
            self._see_camera(camera)
        self._moved = True
        return True

    def step(self, now: float) -> Step:
        """Return the next world-space walking step at time ``now``."""
        moved = self._moved
        self._moved = False
        distance = self.distance
        if distance <= self._arrived:
            return Step("arrived", 0.0, 0.0)
        if now - self._here_at > UNREADABLE_SECONDS or now - self._walk_at > self._walk_limit:
            return Step("give_up", 0.0, 0.0)
        if moved and (
            self.here.distance_to(self._progress_at) > _PROGRESS_DISTANCE
            or self.height > self._best_height + _PROGRESS_HEIGHT
        ):
            self._progress_at = self.here
            self._best_height = self.height
            self._progress_time = now
        if self._climbing:
            self._progress_time = now
        if not self._queue and now - self._progress_time > STUCK_SECONDS:
            self._detour(self._detours)
            self._detours += 1
            self._progress_time = now
        if self._queue:
            item = self._queue.popleft()
            if not self._queue:
                self._progress_time = now
            self._heading = item.heading if item.kind in ("walk", "jump") else None
            return item
        if self.camera is None and now - self._here_at > _WAIT_FOR_CAMERA:
            return Step("wait", 0.0, 0.0)
        # With late readings the player may be there already; running on would circle around it.
        if (now - self._here_at) * RUN_SPEED > distance and not moved:
            return Step("wait", 0.0, 0.0)
        if self._climbing:
            # On a wall, push into the camera direction to climb straight up.
            angle = (
                self.camera
                if self.camera is not None
                else (self._heading if self._heading is not None else _bearing(self.here, self._way.next(self.here, self._camp)))
            )
            self._heading = angle
        else:
            angle = _bearing(self.here, self._way.next(self.here, self._camp))
            if self._heading is None or abs(_turn(angle - self._heading)) > _HEADING_CHANGE:
                self._heading = angle
        seconds = NUDGE_SECONDS if self._arrived < ARRIVED and distance < NEAR_ITEM and self.camera is not None else PUSH_SECONDS
        return Step("walk", self._heading, seconds)

    def _see_camera(self, degrees: float) -> None:
        # A road or building can resemble the minimap wedge, so a sudden turn must be seen twice.
        if (self.camera is not None and abs(_turn(degrees - self.camera)) <= _CAMERA_KNOWN_TOL) or (
            self._camera_seen is not None and abs(_turn(degrees - self._camera_seen)) <= _CAMERA_SEEN_TOL
        ):
            self.camera = _turn(degrees)
        self._camera_seen = degrees

    def _detour(self, number: int) -> None:
        ahead = _bearing(self.here, self._way.next(self.here, self._camp))
        if number == 0:
            self._queue.extend(Step("jump", ahead, 0.0) for _ in range(_JUMPS))
            return
        # On a wall, attacking lets go; pushing sideways would only climb along it.
        self._queue.append(Step("release", 0.0, 0.0))
        if self.camera is None:
            self._queue.extend(
                Step("walk", _turn(ahead + _BLIND_DETOUR_ANGLE * number), PUSH_SECONDS)
                for _ in range(_BLIND_DETOUR_STEPS)
            )
            return
        self._way.stuck(self.here, ahead)

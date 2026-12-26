"""Parses the player coordinate line printed bottom left in the game."""

from __future__ import annotations

import re
from collections.abc import Collection, Sequence

from .catalog import Place

_DATE = re.compile(r"20\d\d-\d")
_NUMBER = re.compile(r"-?\d+")
_FAR = 1500.0


def parse(text: str) -> tuple[int, int, int] | None:
    """x, y and height in metres as printed, or None when the text is not three clear numbers."""
    match = _DATE.search(text)
    prefix = text[: match.start()] if match else text
    # On bright ground only the clock may be readable, such as "14:04+8", and that is no position.
    if ":" in prefix or "+" in prefix:
        return None
    numbers = _NUMBER.findall(prefix)
    # A height of more than four digits has run into the year.
    if len(numbers) != 3 or any(len(number) > 6 for number in numbers) or len(numbers[2]) > 5:
        return None
    return int(numbers[0]), int(numbers[1]), int(numbers[2])


def shown(text: str) -> bool:
    """Whether the game printed its coordinate line at all, readable or not."""
    return _DATE.search(text) is not None or parse(text) is not None


def _signs(x: int, y: int) -> list[Place]:
    # A printed minus is trusted; a missing one may have been lost by OCR.
    return [Place(a, b) for a in dict.fromkeys((x, -abs(x))) for b in dict.fromkeys((y, -abs(y)))]


def near(expected: Place, x: int, y: int) -> Place:
    """Restore lost minus signs by choosing the candidate closest to ``expected``."""
    return min(_signs(x, y), key=lambda place: place.distance_to(expected))


def _close(a: int, b: int) -> bool:
    return abs(abs(a) - abs(b)) <= 3


def first(readings: Sequence[tuple[int, int, int]], known: Collection[Place]) -> Place | None:
    """Initial position from steady readings, restoring lost minus signs using ``known`` places."""
    if not readings:
        return None
    last = readings[-1]
    steady = [reading for reading in readings if _close(reading[0], last[0]) and _close(reading[1], last[1])]
    if len(steady) < 2:
        return None
    shown_place = Place(
        -abs(last[0]) if any(reading[0] < 0 for reading in steady) else last[0],
        -abs(last[1]) if any(reading[1] < 0 for reading in steady) else last[1],
    )

    def gap(place: Place) -> float:
        return min((point.distance_to(place) for point in known), default=0.0)

    if gap(shown_place) <= _FAR:
        return shown_place
    best = min(_signs(shown_place.x, shown_place.y), key=gap)
    return best if gap(best) <= _FAR else shown_place

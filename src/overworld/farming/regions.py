"""The regions of the game's Switch Map list, and recognising which part of a map is on screen."""

from __future__ import annotations

from typing import NamedTuple

from . import map_view
from .catalog import Place, WorldCatalog

# Pixels per metre on a 1080p screen after an area was chosen in the list. It was the same on every map.
SWITCHED_SCALE_1080 = 0.993
MATCH_PIXELS = 15.0


class Region(NamedTuple):
    """An entry of the list; ``part`` is the one that unfolds below it, if any."""

    name: str
    part: str
    map_id: int
    box: tuple[int, int, int, int] | None = None  # Left, top, right and bottom of its beacons in metres.

    def gap(self, place: Place) -> float:
        if self.box is None:
            return 0.0
        left, top, right, bottom = self.box
        return place.distance_to(Place(min(max(place.x, left), right), min(max(place.y, top), bottom)))


REGIONS = (
    Region("New Federation", "Sierra Buffalo", 8, (11100, -5800, 13600, -3000)),
    Region("Roya Frostlands", "Frostlands Surface", 8, (-1800, -8800, 300, -5500)),
    Region("Roya Frostlands", "Dimmr Plains", 909),
    Region("Roya Frostlands", "Lahai-Roi", 906),
    Region("Rinascita", "Septimont", 8, (11000, 10500, 12900, 14000)),
    Region("Rinascita", "Ragunna", 8, (6600, 3800, 10300, 8400)),
    Region("Rinascita", "Ragunna", 902),
    Region("Rinascita", "Ragunna", 903),
    Region("Rinascita", "Ragunna", 905),
    # Its box touches that of Jinzhou, and the first one wins.
    Region("The Black Shores", "", 8, (2800, 800, 3400, 1500)),
    Region("The Black Shores", "", 900),
    Region("The Black Shores", "", 910),
    Region("Huanglong", "Mengzhou", 8, (-8600, -1000, -5700, 300)),
    Region("Huanglong", "Mengzhou", 912),
    Region("Huanglong", "Jinzhou", 8, (-1400, -1200, 3100, 3600)),
)


def region_of(map_id: int, place: Place) -> Region | None:
    return min((region for region in REGIONS if region.map_id == map_id), key=lambda region: region.gap(place), default=None)


def matches(
    icons: list[tuple[float, float]], view: map_view.MapView, here: Place, beacons: list[Place], reach: float
) -> int:
    """How many icons stand where a beacon should be."""
    spots = [map_view.on_screen(view, here, beacon) for beacon in beacons]
    return sum(any(abs(x - sx) < reach and abs(y - sy) < reach for sx, sy in spots) for x, y in icons)


def recognise(
    icons: list[tuple[float, float]], catalog: WorldCatalog, region: Region, here: Place, center: tuple[float, float]
) -> map_view.MapView | None:
    """The view of ``region`` that these beacon icons show, or None when they fit another map of the same list as well."""
    guess = map_view.MapView(SWITCHED_SCALE_1080 * center[1] / 540.0, center)

    def fit(wanted: Region) -> tuple[int, map_view.MapView | None]:
        beacons = [beacon for beacon in catalog.beacons.get(wanted.map_id, ()) if region_of(wanted.map_id, beacon) == wanted]
        view = map_view.fit(icons, beacons, here, center, guess=guess)
        if view is None:
            return 0, None
        return matches(icons, view, here, beacons, MATCH_PIXELS * center[1] / 540.0), view

    found, view = fit(region)
    others = [other for other in REGIONS if other[:2] == region[:2] and other != region]
    return view if found > max((fit(other)[0] for other in others), default=0) else None

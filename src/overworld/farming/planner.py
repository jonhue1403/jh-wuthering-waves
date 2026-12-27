"""Groups nearby places into camps and picks the quickest next leg."""

from __future__ import annotations

from collections.abc import Collection, Iterable
from typing import NamedTuple

from .catalog import Place

CAMP_RADIUS = 20.0
# Longer walks rarely end at the mob, because nothing shows what is in between.
MAX_WALK = 600.0
_WALK_SPEED = 2.0
_TRAVEL_SECONDS = 25.0
# Every 350 m of map takes one more drag.
_PAN_SPEED = 200.0


class Leg(NamedTuple):
    """Where to go next. Without a ``beacon`` the whole way is walked."""

    camp: Place
    beacon: Place | None


def camps(places: Iterable[Place], radius: float = CAMP_RADIUS) -> list[Place]:
    """Group places standing within ``radius`` into one stop, always chosen from the input places."""
    all_places = list(dict.fromkeys(places))
    near = {place: [other for other in all_places if place.distance_to(other) <= radius] for place in all_places}
    left = {place: len(group) for place, group in near.items()}
    result: list[Place] = []
    while left:
        center = max(left, key=lambda place: left[place])
        result.append(center)
        for gone in near[center]:
            if left.pop(gone, None) is not None:
                for neighbor in near[gone]:
                    if neighbor in left:
                        left[neighbor] -= 1
    return result


def next_leg(here: Place, camps: Collection[Place], beacons: Collection[Place]) -> Leg | None:
    """Quickest camp to reach within ``MAX_WALK``, or None when none is close enough."""
    options: list[Leg] = []
    for camp in camps:
        options.append(Leg(camp, None))
        if beacons:
            options.append(Leg(camp, min(beacons, key=lambda beacon: beacon.distance_to(camp))))
    reachable = [leg for leg in options if leg.camp.distance_to(here if leg.beacon is None else leg.beacon) <= MAX_WALK]
    if not reachable:
        return None

    def cost(leg: Leg) -> float:
        walk = leg.camp.distance_to(here if leg.beacon is None else leg.beacon)
        travel = 0.0 if leg.beacon is None else _TRAVEL_SECONDS + leg.beacon.distance_to(here) / _PAN_SPEED
        return walk / _WALK_SPEED + travel

    return min(reachable, key=cost)

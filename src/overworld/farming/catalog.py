"""Catalogue of farmable world entries, maps and fast travel beacons."""

from __future__ import annotations

import math
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, NamedTuple

KINDS = ("mob", "gather", "chest")
# One choice for every mob that drops the same material.
GROUPS = {
    "Warborn Core": (
        "Wreckborn Siren", "Wreckborn Siren: Fractured",
        "Wreck Shark", "Wreck Shark: Blast", "Wreck Shark: Swift",
        "Iron Roar", "Iron Roar: Fractured",
        "Ibar V2: Laser", "Ibar V2: Blast",
        "Boomie Zoomie", "Boomie Zoomie: Fractured",
        "Scavenging Miner", "Scavenging Miner: Fractured",
        "R8-DIO LDR600", "R8-DIO LDR600: Fractured",
    ),
    "Mech Core": (
        "Twin Nova: Nebulous Cannon", "Twin Nova: Collapsar Blade", "Spacetrek Explorer", "Geospider S4",
    ),
    "Exoswarm Core": (  # Flora Drone drops it too, but the world list has no places for it.
        "Flora Reindeer", "Mining Reindeer", "Ironhoof", "Sabercat Reaver", "Sabercat Prowler",
        "Mining Drone", "Kronablight", "Glommoth", "Voidwing Moth",
    ),
}


class Place(NamedTuple):
    """A place in the game world in metres. North is -y, east is +x."""

    x: int
    y: int

    def distance_to(self, other: Place) -> float:
        return math.hypot(self.x - other.x, self.y - other.y)


@dataclass(frozen=True)
class WorldEntry:
    """Something to farm; ``picture`` is a file name under pictures/, or empty."""

    kind: str
    english: str
    chinese: str
    picture: str
    places: dict[int, tuple[Place, ...]]

    @property
    def title(self) -> str:
        return self.english or self.chinese


def _group(name: str, mobs: list[WorldEntry]) -> WorldEntry:
    places: dict[int, dict[Place, None]] = {}
    for mob in mobs:
        for map_id, points in mob.places.items():
            places.setdefault(map_id, {}).update(dict.fromkeys(points))
    return WorldEntry("mob", name, "", mobs[0].picture, {map_id: tuple(points) for map_id, points in places.items()})


@dataclass(frozen=True)
class WorldCatalog:
    """Maps, beacons and farmable entries loaded from ``world.txt``."""

    maps: dict[int, str]
    beacons: dict[int, tuple[Place, ...]]
    entries: tuple[WorldEntry, ...]

    @classmethod
    def load(cls, folder: str | Path = "assets/farming") -> WorldCatalog:
        with (Path(folder) / "world.txt").open(encoding="utf-8") as file:
            return cls.parse(file)

    @classmethod
    def parse(cls, lines: Iterable[str]) -> WorldCatalog:
        maps: dict[int, str] = {}
        beacons: dict[int, list[Place]] = {}
        entries: list[WorldEntry] = []
        places: dict[int, tuple[Place, ...]] = {}
        for raw in lines:
            line = raw.rstrip("\r\n")
            if not line:
                continue
            cells = line.split("\t")
            tag = cells[0]
            if tag == "map":
                maps[int(cells[1])] = cells[2]
            elif tag == "beacon":
                beacons.setdefault(int(cells[1]), []).append(Place(int(cells[2]), int(cells[3])))
            elif tag in KINDS:
                places = {}
                entries.append(WorldEntry(tag, cells[1], cells[2], cells[3], places))
            elif tag == "at":
                coords = cells[2:]
                places[int(cells[1])] = tuple(
                    Place(int(coords[i]), int(coords[i + 1])) for i in range(0, len(coords), 2)
                )
            else:
                raise ValueError(f"Unknown line in the world list: {tag}")
        entries += [_group(name, mobs) for name, names in GROUPS.items()
                    if (mobs := [entry for entry in entries if entry.kind == "mob" and entry.english in names])]
        return cls(maps, {map_id: tuple(points) for map_id, points in beacons.items()}, tuple(entries))

    def on(self, map_id: int, search: str = "", kind: str | None = None) -> list[WorldEntry]:
        """Entries on ``map_id`` matching ``kind`` and whose English or Chinese name contains ``search``."""
        needle = search.strip()
        needle_lower = needle.lower()
        return sorted(
            (
                entry
                for entry in self.entries
                if map_id in entry.places
                and (kind is None or entry.kind == kind)
                and (needle_lower in entry.english.lower() or needle in entry.chinese)
            ),
            key=lambda entry: entry.title,
        )

    def find(self, title: str, kind: str | None = None) -> WorldEntry | None:
        """Exact match by English or Chinese name, optionally restricted to ``kind``."""
        if not title:
            return None
        for entry in self.entries:
            if (kind is None or entry.kind == kind) and title in (entry.english, entry.chinese):
                return entry
        return None

    def likely_map(self, reading: tuple[int, int, int], used: int) -> int:
        """Map the player is most likely on; overlapping coordinates keep ``used`` when a beacon is near."""
        from .coordinates import near
        from .planner import MAX_WALK

        def away(map_id: int) -> float:
            return min(
                (beacon.distance_to(near(beacon, reading[0], reading[1])) for beacon in self.beacons.get(map_id, ())),
                default=math.inf,
            )

        if away(used) <= MAX_WALK:
            return used
        return min(self.maps, key=away, default=used)

"""Remembers blocked spots and plans detours around them with A*."""

from __future__ import annotations

import heapq
import math

from .catalog import Place

# Cell size and side span in metres.
_CELL = 3
_SIDE = 18
_WALL = 60.0
_HALO = 12.0
# Cells to look ahead so heading does not change every step.
_AHEAD = 3
_MAX_CELLS = 20_000
_STEPS = tuple((dx, dy, math.hypot(dx, dy)) for dx in (-1, 0, 1) for dy in (-1, 0, 1) if dx or dy)


def _cell(x: float, y: float) -> tuple[int, int]:
    return math.floor(x / _CELL), math.floor(y / _CELL)


class WayAround:
    """Soft obstacle map: cells where the player stalled become expensive, never closed."""

    def __init__(self) -> None:
        self._cost: dict[tuple[int, int], float] = {}

    def stuck(self, at: Place, degrees: float) -> None:
        """Record that pushing towards ``degrees`` (0 north, 90 east) from ``at`` did not progress."""
        angle = math.radians(degrees)
        sin_a, cos_a = math.sin(angle), math.cos(angle)
        for side in range(-_SIDE, _SIDE + 1, _CELL):
            penalty = _WALL if abs(side) <= _CELL else _HALO * math.exp(-abs(side) / 8.0)
            for ahead in range(2, 9, _CELL):
                x = at.x + ahead * sin_a + side * cos_a
                y = at.y - ahead * cos_a + side * sin_a
                key = _cell(x, y)
                self._cost[key] = self._cost.get(key, 0.0) + penalty

    def next(self, start: Place, goal: Place) -> Place:
        """Next waypoint towards ``goal``, or ``goal`` itself while nothing is in the way."""
        if not self._cost:
            return goal
        origin = _cell(start.x, start.y)
        target = _cell(goal.x, goal.y)
        spent = {origin: 0.0}
        before: dict[tuple[int, int], tuple[int, int]] = {}
        heap: list[tuple[float, tuple[int, int]]] = [(0.0, origin)]
        while heap:
            _, at = heapq.heappop(heap)
            if at == target or len(spent) > _MAX_CELLS:
                if at != target:
                    return goal
                break
            here = spent[at]
            ax, ay = at
            for dx, dy, dist in _STEPS:
                nxt = (ax + dx, ay + dy)
                total = here + dist * (1.0 + self._cost.get(nxt, 0.0))
                if total < spent.get(nxt, math.inf):
                    spent[nxt] = total
                    before[nxt] = at
                    heapq.heappush(heap, (total + math.hypot(nxt[0] - target[0], nxt[1] - target[1]), nxt))
        else:
            return goal
        way = [target]
        while way[-1] in before:
            way.append(before[way[-1]])
        way.reverse()
        if len(way) <= _AHEAD:
            return goal
        wx, wy = way[_AHEAD]
        return Place(wx * _CELL + _CELL // 2, wy * _CELL + _CELL // 2)

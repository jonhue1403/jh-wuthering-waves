"""Reads camera heading from the lighter wedge on the north-up minimap."""

from __future__ import annotations

import numpy as np

# Phone reference sampled radii 30..94 px step 2 on a round minimap of radius ~104 px.
_RADII = np.arange(30, 95, 2, dtype=np.float64) / 104.0
_ANGLES = 180
_THETA = np.arange(_ANGLES, dtype=np.float64) * (2.0 * np.pi / _ANGLES)
# Half the wedge width in steps of 2 degrees.
_HALF = 17
_MAX_STEP = 14.0
_MIN_SCORE = 16.0
_MIN_LEAD = 2.0


def read_camera(gray: np.ndarray, center: tuple[float, float], unit: float) -> float | None:
    """Degrees clockwise from north, or None without a clear wedge.

    ``center`` is (x, y) in pixels and ``unit`` is the minimap radius in pixels.
    """
    if unit <= 0:
        return None
    cx, cy = center
    radii = _RADII * unit
    xs = np.rint(cx + radii[:, None] * np.sin(_THETA[None, :])).astype(np.intp)
    ys = np.rint(cy - radii[:, None] * np.cos(_THETA[None, :])).astype(np.intp)
    h, w = gray.shape[:2]
    if (xs < 0).any() or (xs >= w).any() or (ys < 0).any() or (ys >= h).any():
        return None
    ring = gray[ys, xs].astype(np.float64)
    step = (
        np.roll(ring, -2, axis=1)
        + np.roll(ring, -3, axis=1)
        - np.roll(ring, 2, axis=1)
        - np.roll(ring, 3, axis=1)
    ) / 2.0
    rise = np.clip(step, -_MAX_STEP, _MAX_STEP).mean(axis=0)
    # Clockwise the wedge gets lighter at its first edge and darker at its second.
    scores = np.roll(rise, _HALF) - np.roll(rise, -_HALF)
    best = int(np.argmax(scores))
    indices = np.arange(_ANGLES)
    diff = np.minimum((indices - best) % _ANGLES, (best - indices) % _ANGLES)
    second = float(scores[diff > 8].max())
    if scores[best] < _MIN_SCORE or scores[best] - second < _MIN_LEAD:
        return None
    return best * 360.0 / _ANGLES

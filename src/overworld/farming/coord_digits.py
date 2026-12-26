"""Reads the printed coordinates by the shape of their digits, for bright ground where OCR finds no text."""

from __future__ import annotations

import re
from functools import lru_cache

import cv2
import numpy as np

# The line has a fixed font and place; all numbers are pixels of a 1080p screen.
_TOP, _LEFT, _RIGHT = 1050, 30, 260
_ROWS = slice(6, 27)
_START = 11.0
_CELL = 12
_GLYPHS = "0123456789,-"
_WIDTH = {",": 5, "-": 7}
_ADVANCE = {",": 5.0, "-": 7.0}
_DIGIT_ADVANCE = 11.87
_MIN_SCORE = 0.45
_LINE = re.compile(r"-?\d{1,6},-?\d{1,6},-?\d{1,4}(?!\d)")


@lru_cache(maxsize=1)
def _templates() -> dict[str, np.ndarray]:
    sheet = cv2.imread("assets/farming/coord_digits.png", cv2.IMREAD_GRAYSCALE)
    return {
        glyph: sheet[:, i * _CELL : i * _CELL + _WIDTH.get(glyph, _CELL)].astype(np.float32)
        for i, glyph in enumerate(_GLYPHS)
    }


def _text_layer(frame: np.ndarray) -> np.ndarray:
    """The pale text without the ground: it lifts the darkest colour most, and is thinner than the ground's shapes."""
    scale = frame.shape[0] / 1080.0
    strip = frame[round(_TOP * scale) :, round(_LEFT * scale) : round(_RIGHT * scale), :3]
    if scale != 1.0:
        strip = cv2.resize(strip, (_RIGHT - _LEFT, 1080 - _TOP), interpolation=cv2.INTER_AREA)
    darkest = strip.min(axis=2)
    return np.minimum(cv2.subtract(darkest, cv2.medianBlur(darkest, 21)), 40).astype(np.float32)[_ROWS]


def read(frame: np.ndarray) -> str:
    """``x,y,height`` as printed, or an empty text unless every digit was recognised."""
    layer = _text_layer(frame)
    text, x = "", _START
    while len(text) < 20:
        left = round(x) - 1
        scores = {}
        for glyph, template in _templates().items():
            window = layer[:, left : left + template.shape[1] + 2]
            if window.shape[1] >= template.shape[1] and window.std() > 1.0:
                scores[glyph] = float(cv2.matchTemplate(window, template, cv2.TM_CCOEFF_NORMED).max())
        glyph = max(scores, key=scores.get, default="")
        if not glyph or not scores[glyph] >= _MIN_SCORE:
            break
        text += glyph
        x += _ADVANCE.get(glyph, _DIGIT_ADVANCE)
    match = _LINE.match(text)
    return match.group() if match else ""

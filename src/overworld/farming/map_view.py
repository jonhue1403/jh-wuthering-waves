import math
from typing import NamedTuple
import numpy as np
from src.overworld.farming.catalog import Place

_TOL, _BIN, _MIN_S, _MAX_S = 12.0, 24.0, 0.3, 6.0


class MapView(NamedTuple):
    scale: float
    origin: tuple[float, float]


def looks_locked(frame: np.ndarray, x: float, y: float) -> bool:
    """Whether the beacon at this point is grey. An unlocked one is blue; over water both look blue."""
    reach = round(40 * frame.shape[0] / 1080.0)
    left, top = max(0, round(x) - reach), max(0, round(y) - reach)
    area = frame[top : round(y) + reach, left : round(x) + reach].astype(np.int16)
    return bool(((area[..., 0] - area[..., 2]) > 60).mean() < 0.01)


def on_screen(view: MapView, here: Place, place: Place) -> tuple[float, float]:
    """Project a world place to screen pixel coordinates."""
    return view.origin[0] + view.scale * (place.x - here.x), view.origin[1] + view.scale * (place.y - here.y)


def _match(pts, rel, scale, origin):
    diff = pts[:, None, :] - (rel * scale + origin)[None, :, :]
    d2 = diff[:, :, 0] ** 2 + diff[:, :, 1] ** 2
    ii, jj = np.nonzero(d2 <= _TOL * _TOL)
    ui, uj, mi, mj = set(), set(), [], []
    for k in np.argsort(d2[ii, jj]):
        i, j = int(ii[k]), int(jj[k])
        if i not in ui and j not in uj:
            ui.add(i); uj.add(j); mi.append(i); mj.append(j)
    return np.array(mi, dtype=np.intp), np.array(mj, dtype=np.intp)


def _refine(pts, rel, scale, origin, min_need, fixed, min_s, max_s, bounds):
    best, cs, co = None, scale, origin
    for _ in range(3):
        mi, mj = _match(pts, rel, cs, co)
        if len(mi) < min_need:
            break
        p, v = pts[mi], rel[mj]
        pb, vb = p.mean(axis=0), v.mean(axis=0)
        if fixed:
            ns = scale
        else:
            dv = v - vb
            denom = float(np.sum(dv * dv))
            if denom <= 0.0 or not (min_s <= (ns := float(np.sum((p - pb) * dv) / denom)) <= max_s):
                break
        no = (float(pb[0] - ns * vb[0]), float(pb[1] - ns * vb[1]))
        if bounds and not (bounds[0] <= no[0] <= bounds[1] and bounds[2] <= no[1] <= bounds[3]):
            break
        rmi, rmj = _match(pts, rel, ns, no)
        if len(rmi) >= min_need:
            err = pts[rmi] - (rel[rmj] * ns + no)
            cand = (len(rmi), -float(np.sum(err * err)), ns, no)
            best = cand if best is None or cand[:2] > best[:2] else best
        cs, co = ns, no
    return best


def _vote_peaks(ox, oy, min_need, bounds):
    # 2x2 summed 24 px bins keep votes within 24 px together without border splits.
    if bounds:
        ox0, ox1, oy0, oy1 = bounds
        m_in = (ox >= ox0) & (ox <= ox1) & (oy >= oy0) & (oy <= oy1)
        ox, oy = ox[m_in], oy[m_in]
        if len(ox) < min_need:
            return []
        nx, ny = int((ox1 - ox0) / _BIN) + 3, int((oy1 - oy0) / _BIN) + 3
        gx, gy = ((ox - ox0) / _BIN).astype(np.int64), ((oy - oy0) / _BIN).astype(np.int64)
        g = np.bincount(gx * ny + gy, minlength=nx * ny).reshape(nx, ny)
        s2 = g[:-1, :-1] + g[1:, :-1] + g[:-1, 1:] + g[1:, 1:]
        if (top := int(s2.max())) < min_need:
            return []
        bxs, bys = np.nonzero(s2 == top)
        peaks = [(top, int(bx), int(by)) for bx, by in zip(bxs[:12].tolist(), bys[:12].tolist())]
    else:
        gx, gy = np.floor(ox / _BIN).astype(np.int64), np.floor(oy / _BIN).astype(np.int64)
        gx, gy = gx - int(gx.min()), gy - int(gy.min())
        ny = int(gy.max()) + 3
        uniq, cnts = np.unique(np.concatenate([(gx + dx) * ny + (gy + dy) for dx in (0, 1) for dy in (0, 1)]), return_counts=True)
        if (top := int(cnts.max())) < min_need:
            return []
        peaks = [(top, wx - 1, wy - 1) for h in np.nonzero(cnts == top)[0][:16] for wx, wy in (divmod(int(uniq[h]), ny),)]
    return [(v, float(np.median(ox[m])), float(np.median(oy[m]))) for v, bx, by in peaks
            if np.any(m := (gx >= bx) & (gx <= bx + 1) & (gy >= by) & (gy <= by + 1))]


def fit(icons, beacons, here: Place, center: tuple[float, float], guess: MapView | None = None) -> MapView | None:
    """Fit screen = origin + scale * (place - here) from beacon icons and known beacons."""
    pts = np.array([(p[0], p[1]) for p in icons], dtype=np.float64)
    rel = np.array([(b.x - here.x, b.y - here.y) for b in beacons], dtype=np.float64)
    # Few icons fit somewhere by chance, so most of them have to agree.
    min_need = max(2, math.ceil(len(pts) * 0.5)) if guess is not None else max(3, math.ceil(len(pts) * 0.6))
    if len(pts) < min_need or len(rel) < min_need:
        return None
    if guess is not None:
        s0 = float(guess.scale)
        if not (s0 > 0.0 and math.isfinite(s0)):
            return None
        scales, bounds, min_s, max_s = [s0], None, s0, s0
    else:
        cx, cy = float(center[0]), float(center[1])
        if cx <= 0.0 or cy <= 0.0:
            return None
        min_s, max_s = _MIN_S * cy / 540.0, _MAX_S * cy / 540.0
        scales = np.geomspace(min_s, max_s, max(2, math.ceil(math.log(max_s / min_s) / math.log(1.015)) + 1)).tolist()
        bounds = (-_TOL, 2.0 * cx + _TOL, -_TOL, 2.0 * cy + _TOL)
    ix, iy, rx, ry, peaks, seen = pts[:, 0:1], pts[:, 1:2], rel[:, 0], rel[:, 1], [], set()
    for sf in scales:
        for v, mx, my in _vote_peaks((ix - sf * rx).ravel(), (iy - sf * ry).ravel(), min_need, bounds):
            key = (int(round(math.log(sf) * 20.0)), int(round(mx / _BIN)), int(round(my / _BIN)))
            if key not in seen:
                seen.add(key); peaks.append((v, sf, (mx, my)))
    if not peaks:
        return None
    peaks.sort(key=lambda c: c[0], reverse=True)
    cands = [c for c in peaks if c[0] >= max(min_need, peaks[0][0] - 2)][:64]
    results = [r for _, sf, o in cands
               if (r := _refine(pts, rel, sf, o, min_need, guess is not None, min_s, max_s, bounds)) is not None]
    if not results:
        return None
    bc, _, bs, bo = max(results, key=lambda r: (r[0], r[1]))
    if any(c == bc and (abs(s - bs) > 0.05 * max(s, bs) or math.hypot(o[0] - bo[0], o[1] - bo[1]) > 2.0 * _TOL)
           for c, _, s, o in results):
        return None
    return MapView(bs, bo)

"""Hush 4K scenic wallpapers: layered, atmospheric illustrated landscapes.

    python3 tools/scenes4k.py <scene> <time> <out.jpg>
    python3 tools/scenes4k.py all <outdir>

Scenes: alpine_lake, lighthouse_coast, desert_milky_way, misty_forest, city_rain, tropical_bay,
winter_village, autumn_valley, blue_hour_living.  Times: dawn, day, dusk, night.
Renders 3840x2160, JPEG q92 sRGB.  Needs numpy and Pillow.

Home-screen rules every scene follows: the top-right corner (clock, ~1280x640 at 4K) stays calm
and fairly dark, and the bottom ~30% (app tiles) is darker and low in detail.

Everything is composited in linear light as float32 arrays; edges are antialiased with
signed-distance-style masks (clip(d + 0.5)) or 4x-supersampled polygons; the final image gets
film grain and triangular dither before quantising so gradients don't band on TVs.
"""
import math
import os
import sys
import time as _time

import numpy as np
from PIL import Image, ImageDraw

W, H = 3840, 2160
F32 = np.float32
SCENES = ("alpine_lake", "lighthouse_coast", "desert_milky_way", "misty_forest", "city_rain", "tropical_bay",
          "winter_village", "autumn_valley", "blue_hour_living")
TIMES = ("dawn", "day", "dusk", "night")

# ----------------------------------------------------------------------------- colour


def lin(hexstr):
    """'#rrggbb' -> linear RGB float32 triple."""
    h = hexstr.lstrip("#")
    c = np.array([int(h[i:i + 2], 16) / 255 for i in (0, 2, 4)], F32)
    return c ** 2.2


def mix(a, b, t):
    return a + (b - a) * t


def smooth(e0, e1, x):
    t = np.clip((x - e0) / (e1 - e0), 0, 1)
    return t * t * (3 - 2 * t)


def luma(c):
    return c[..., 0] * 0.2126 + c[..., 1] * 0.7152 + c[..., 2] * 0.0722


# ----------------------------------------------------------------------------- noise / blur


def _up(a, w, h):
    return np.asarray(Image.fromarray(np.ascontiguousarray(a, F32)).resize((w, h), Image.BICUBIC), F32).copy()


def noise2(w, h, cells_x, seed, octaves=4, aspect=1.0, gain=0.5):
    """Smooth fbm value noise in roughly [-1, 1]; aspect > 1 stretches it horizontally."""
    rng = np.random.default_rng(seed)
    out = np.zeros((h, w), F32)
    amp, tot = 1.0, 0.0
    cx = cells_x
    for _ in range(octaves):
        cy = max(2, int(round(cx * h / w * aspect)))
        g = rng.uniform(-1, 1, (cy + 3, int(cx) + 3)).astype(F32)
        big = _up(g, (int(cx) + 3) * 16, (cy + 3) * 16)
        # crop the inner part so edges of the interpolation don't show
        big = big[16:-16, 16:-16]
        out += amp * _up(big, w, h)
        tot += amp
        amp *= gain
        cx *= 2
    return out / tot


def noise1(n, cells, seed, octaves=5, gain=0.5):
    """1D fbm in roughly [-1, 1] with n samples."""
    rng = np.random.default_rng(seed)
    x = np.linspace(0, 1, n, dtype=F32)
    out = np.zeros(n, F32)
    amp, tot, c = 1.0, 0.0, cells
    for _ in range(octaves):
        k = int(c) + 4
        g = rng.uniform(-1, 1, k).astype(F32)
        p = x * c + 1
        i = np.floor(p).astype(int)
        f = p - i
        # cubic (Catmull-Rom) interpolation
        p0, p1, p2, p3 = g[i - 1], g[i], g[np.minimum(i + 1, k - 1)], g[np.minimum(i + 2, k - 1)]
        v = p1 + 0.5 * f * (p2 - p0 + f * (2 * p0 - 5 * p1 + 4 * p2 - p3 + f * (3 * (p1 - p2) + p3 - p0)))
        out += amp * v
        tot += amp
        amp *= gain
        c *= 2.1
    return out / tot


def _box(a, r, axis):
    if r < 1:
        return a
    n = a.shape[axis]
    pad = [(0, 0)] * a.ndim
    pad[axis] = (r + 1, r)
    c = np.cumsum(np.pad(a, pad, mode="edge"), axis=axis, dtype=F32)
    hi = np.take(c, np.arange(2 * r + 1, 2 * r + 1 + n), axis=axis)
    lo = np.take(c, np.arange(0, n), axis=axis)
    return (hi - lo) / (2 * r + 1)


def blur(a, sx, sy=None):
    """Approximate gaussian (three box passes). Large blurs run at reduced resolution."""
    sy = sx if sy is None else sy
    s = max(sx, sy)
    if s > 24 and a.ndim >= 2:
        k = int(s // 8)
        h, w = a.shape[:2]
        small = a[::k, ::k] if a.ndim == 2 else a[::k, ::k, :]
        small = blur(small, sx / k, sy / k)
        if a.ndim == 2:
            return _up(small, w, h)
        return np.stack([_up(small[..., c], w, h) for c in range(a.shape[2])], -1)
    out = a.astype(F32, copy=True)
    for _ in range(3):
        out = _box(out, int(round(sx * 0.58)), 1)
        out = _box(out, int(round(sy * 0.58)), 0)
    return out


# ----------------------------------------------------------------------------- palettes

PAL = {
    "dawn": dict(light_k=0.9, snow_k=0.95,
        sky=[(0.0, "#232a4e"), (0.22, "#4a4a78"), (0.40, "#9a7ea6"), (0.52, "#e6a8a0"), (0.60, "#ffd0a8")],
        sun=(0.30, 0.50), sun_col="#ffd2a0", sun_r=55, sun_glow=0.9, glow_col="#ffb48a",
        haze="#d8a8b0", far="#8c7c9e", near="#141428", rim="#ffc7a0", water="#3a3a5a",
        mist=0.85, stars=0.10, milky=0.0, cloud_lit="#ffc0a8", cloud_dark="#7a6a94", clouds=0.55,
        windows=0.6, beam=0.0, corner=0.30, sat=1.0, con=1.03),
    "day": dict(light_k=1.0, snow_k=1.0,
        sky=[(0.0, "#1c4888"), (0.25, "#3a74b8"), (0.45, "#7aaad8"), (0.60, "#c8dcea")],
        sun=(0.20, 0.16), sun_col="#fffaf0", sun_r=48, sun_glow=0.45, glow_col="#fff4dc",
        haze="#a8c4dc", far="#6688b0", near="#142234", rim="#fff2d8", water="#3c6a8e",
        mist=0.35, stars=0.0, milky=0.0, cloud_lit="#ffffff", cloud_dark="#9ab4cc", clouds=0.75,
        windows=0.0, beam=0.0, corner=0.65, sat=1.02, con=1.04),
    "dusk": dict(light_k=0.85, snow_k=0.85,
        sky=[(0.0, "#1a1440"), (0.20, "#3a2464"), (0.36, "#7a3a78"), (0.48, "#d45c5c"), (0.58, "#f6a052")],
        sun=(0.34, 0.545), sun_col="#ffb060", sun_r=62, sun_glow=1.2, glow_col="#ff8a48",
        haze="#b0607a", far="#6a3e6e", near="#120c22", rim="#ff9a5a", water="#2a1c3c",
        mist=0.55, stars=0.25, milky=0.0, cloud_lit="#ff9a6a", cloud_dark="#5a2e5e", clouds=0.6,
        windows=0.8, beam=0.7, corner=0.25, sat=0.98, con=1.03),
    "night": dict(light_k=0.4, snow_k=0.5,
        sky=[(0.0, "#03050c"), (0.25, "#070d20"), (0.45, "#10203c"), (0.60, "#1e3454")],
        sun=(0.22, 0.20), sun_col="#eef0ff", sun_r=40, sun_glow=0.35, glow_col="#8ca4d8",
        haze="#2a3e62", far="#223454", near="#04070e", rim="#9ab0dc", water="#0a1426",
        mist=0.40, stars=1.0, milky=1.0, cloud_lit="#4a5a80", cloud_dark="#0e1628", clouds=0.30,
        windows=1.0, beam=1.0, corner=0.0, sat=0.95, con=1.02),
}


class P:
    """Resolved palette (linear colours) for a time of day, overridable per scene."""

    def __init__(self, t, **over):
        d = dict(PAL[t])
        d.update(over)
        self.t = t
        for k, v in d.items():
            setattr(self, k, lin(v) if isinstance(v, str) else v)
        self.sky_stops = [(s, lin(c)) for s, c in d["sky"]]
        self.sx, self.sy = d["sun"][0] * W, d["sun"][1] * H
        self.lightx = -1.0 if self.sx < W / 2 else 1.0  # direction the light comes FROM
        LIGHT[0] = self.lightx

    def layer(self, depth):
        """Silhouette colour at depth 0 (near) .. 1 (far): aerial perspective toward the haze."""
        c = mix(self.near, self.far, depth ** 1.35)
        return mix(c, self.haze, smooth(0.6, 1.0, depth) * 0.45)


# ----------------------------------------------------------------------------- canvas pieces

YY, XX = np.mgrid[0:H, 0:W].astype(F32)  # shared coordinate grids (4K, ~66MB each)
XS = np.arange(W, dtype=F32)
LIGHT = [-1.0]  # direction the light comes from, set by P()


def sky(p, horizon):
    """Multi-stop vertical gradient (stops are fractions of the horizon height), plus a wide
    warm glow around the light."""
    t = YY[:, :1] / horizon
    col = np.zeros((H, 1, 3), F32) + p.sky_stops[0][1]
    for (a, ca), (b, cb) in zip(p.sky_stops, p.sky_stops[1:]):
        a, b = a / p.sky_stops[-1][0], b / p.sky_stops[-1][0]
        k = smooth(a, b, t)[..., None] if b > a else 0
        col = mix(col, cb, k * (t[..., None] >= a))
    img = np.broadcast_to(col, (H, W, 3)).copy()
    dx = (XX - p.sx) / W
    dy = (YY - p.sy) / H
    d2 = dx * dx * 0.55 + dy * dy * 2.2
    g = np.exp(-d2 / 0.05) * 0.55 + np.exp(-d2 / 0.006) * 0.45
    img += (g * p.sun_glow * 0.35)[..., None] * p.glow_col
    return img


def light_disc(img, p, moon=False):
    d = np.hypot(XX - p.sx, YY - p.sy)
    r = p.sun_r * 0.62 * (W / 1920)
    disc = np.clip(r - d + 1.0, 0, 1)
    bloom = np.exp(-(d / (r * 2.2)) ** 2) * 0.55 + np.exp(-(d / (r * 6)) ** 2) * 0.25
    if moon:
        # a few soft maria
        n = noise2(W // 8, H // 8, 40, 7, 3)
        n = _up(n, W, H)
        disc = disc * (0.86 + 0.14 * smooth(-0.1, 0.4, n))
    img[:] = img * (1 - disc[..., None]) + disc[..., None] * p.sun_col * (2.4 if not moon else 1.6)
    img += (bloom * p.sun_glow)[..., None] * p.glow_col
    return img


def rays(img, p, strength=0.12, below=None):
    """Very soft crepuscular rays fanning out from the light."""
    ang = np.arctan2(YY - p.sy, XX - p.sx)
    rng = np.random.default_rng(3)
    a = np.zeros_like(ang)
    for k, ph, w in zip(rng.integers(3, 8, 5), rng.uniform(0, 6.3, 5), rng.uniform(0.3, 1, 5)):
        a += w * np.cos(ang * k + ph)
    a = smooth(0.3, 1.8, a)
    d = np.hypot(XX - p.sx, YY - p.sy) / W
    f = a * np.exp(-d / 0.22) * smooth(0.0, 0.05, d) * smooth(p.sy - H * 0.35, p.sy, YY)
    if below is not None:
        f *= below
    img += (f * strength)[..., None] * p.glow_col
    return img


def clouds(img, p, y0, y1, seed, cover=0.5, avoid_corner=True):
    """Soft, horizontally stretched cloud banks lit from the light's side."""
    h = int(y1 - y0)
    sw, sh = W // 4, h // 4
    n = noise2(sw, sh, 6, seed, 5, aspect=3.5, gain=0.55)
    band = np.clip(np.sin(np.linspace(0, math.pi, sh, dtype=F32)), 0, 1)[:, None] ** 0.8
    th = 0.62 - cover * 0.25
    dens = smooth(th, th + 0.07, (n * 0.5 + 0.5) * band ** 0.5) * band
    # lighting: compare a blurred density with a copy shifted toward the light
    bd = blur(dens, 3)
    pad = np.pad(bd, 12, mode="edge")
    sh_x = int(-p.lightx * 8)
    shifted = pad[12 + 5:12 + 5 + sh, 12 + sh_x:12 + sh_x + sw]
    lit = np.clip(0.55 + (bd - shifted) * 4.0, 0, 1)
    under = smooth(0.0, 1.0, (np.arange(sh, dtype=F32)[:, None] / sh))  # darker undersides lower down
    lit = lit * (1 - 0.35 * under)
    dens, lit = _up(dens, W, h), _up(lit, W, h)
    if avoid_corner:
        dens *= 1 - 0.85 * smooth(W * 0.55, W * 0.75, XS)[None, :] * smooth(H * 0.36, H * 0.2, YY[y0:y1, :1])
    # nearer the light, clouds glow
    dl = np.hypot(XX[y0:y1] - p.sx, YY[y0:y1] - p.sy) / W
    glow = np.exp(-dl / 0.18)
    col = mix(p.cloud_dark, p.cloud_lit, (lit * (0.55 + 0.45 * glow))[..., None])
    col += (glow * 0.6)[..., None] * p.glow_col * lit[..., None]
    a = np.clip(dens * p.clouds, 0, 1)[..., None]
    img[y0:y1] = img[y0:y1] * (1 - a) + col * a
    return img


def stars(img, p, seed, ymax, count=4200, milky=None):
    """Stars with varied size/brightness, fading toward the horizon; optional Milky Way band given
    as (x0, y0, x1, y1, width) in pixels, a straight band from (x0,y0) to (x1,y1)."""
    if p.stars <= 0:
        return img
    rng = np.random.default_rng(seed)
    ymax = int(ymax)
    acc = np.zeros((ymax, W), F32)
    band = None
    if milky is not None and p.milky > 0:
        x0, y0, x1, y1, wd = milky
        vx, vy = x1 - x0, y1 - y0
        L = math.hypot(vx, vy)
        dist = ((XX[:ymax] - x0) * vy - (YY[:ymax] - y0) * vx) / L
        along = ((XX[:ymax] - x0) * vx + (YY[:ymax] - y0) * vy) / L / L
        band = np.exp(-(dist / wd) ** 2) * smooth(-0.15, 0.25, along) * smooth(1.15, 0.8, along)
    n = count
    xs = rng.uniform(0, W, n)
    ys = rng.uniform(0, ymax, n) ** 1.0
    br = rng.pareto(2.6, n) * 0.06 + 0.02
    if band is not None:
        extra = 26000
        ex = rng.uniform(0, W, extra * 3)
        ey = rng.uniform(0, ymax, extra * 3)
        keep = rng.uniform(0, 1, extra * 3) < band[ey.astype(int), ex.astype(int)]
        xs = np.concatenate([xs, ex[keep]])
        ys = np.concatenate([ys, ey[keep]])
        br = np.concatenate([br, rng.pareto(3.0, keep.sum()) * 0.03 + 0.012])
    xi, yi = xs.astype(int), ys.astype(int)
    np.add.at(acc, (yi, xi), br.astype(F32))
    acc = blur(acc, 0.9) * 9.0
    # a handful of brighter stars with halo
    big = np.zeros_like(acc)
    for _ in range(40):
        x, y = rng.integers(0, W), int(rng.uniform(0, ymax) ** 1.0)
        big[y, x] += rng.uniform(0.3, 1.2)
    big = blur(big, 1.6) * 14 + blur(big, 6) * 8
    fade = smooth(ymax, ymax * 0.45, YY[:ymax, :1])
    tint = np.array([0.85, 0.9, 1.0], F32)
    img[:ymax] += ((acc + big) * fade * p.stars)[..., None] * tint
    if band is not None:
        n1 = _up(noise2(W // 4, ymax // 4, 18, seed + 1, 5, gain=0.6), W, ymax)
        n2 = _up(noise2(W // 4, ymax // 4, 9, seed + 2, 4), W, ymax)
        glow = band * smooth(-0.6, 0.8, n1)
        dust = np.exp(-((dist + wd * 0.12 * n2 * 3) / (wd * 0.22)) ** 2) * smooth(-0.3, 0.5, n2)
        glow = glow * (1 - 0.75 * dust)
        core = band ** 3 * smooth(-0.2, 0.6, n1)
        col = np.array([0.50, 0.58, 0.90], F32) * 0.06 * glow[..., None]
        col += np.array([1.0, 0.84, 0.66], F32) * 0.08 * (core * (1 - 0.8 * dust))[..., None]
        img[:ymax] += col * (fade[..., None] * 0.5 + 0.5) * p.milky
    return img


def corner_calm(img, p, amount=None):
    """Keeps the top-right clock area calm and dark: blur detail out and pull toward the darker
    top sky colour."""
    amount = p.corner if amount is None else amount
    x0, y0 = W - 1280, 640
    m = smooth(x0 - 500, x0 + 260, XX[:y0 + 400]) * smooth(y0 + 380, y0 - 200, YY[:y0 + 400])
    top = p.sky_stops[0][1]
    reg = img[:y0 + 400]
    reg[:] = mix(reg, reg * 0.55 + top * 0.45, (m * (0.35 + amount))[..., None])
    return img


def finish(img, p, seed, corner_target=55.0):
    """Bottom tile ramp, vignette, colour grade, adaptive clock-corner darkening, grain, dither
    -> 8-bit sRGB PIL image."""
    y = YY[:, :1] / H
    ramp = 1 - 0.72 * smooth(0.55, 0.92, y)
    img *= ramp[..., None]
    v = ((XX - W / 2) / W) ** 2 * 1.1 + ((YY - H * 0.45) / H) ** 2 * 1.4
    img *= (1 - 0.40 * smooth(0.05, 0.55, v))[..., None]
    s = np.clip(img, 0, None) / (1 + np.clip(img, 0, None) * 0.22)  # gentle highlight shoulder
    s = np.clip(s * 1.06, 0, 1) ** (1 / 2.2)
    # grade: saturation and a mild S-curve
    l = luma(s)[..., None]
    s = l + (s - l) * getattr(p, "sat", 1.12)
    con = getattr(p, "con", 1.08)
    s = np.clip(s, 0, 1)
    s = s + (con - 1) * (s - 0.5) * (1 - np.abs(2 * s - 1)) * 2
    # adaptive soft darkening so the clock corner (1280x640 top-right) averages < corner_target
    mc = smooth(W - 1280 - 900, W - 1280 + 350, XX[:1300]) * smooth(640 + 600, 640 - 200, YY[:1300])
    reg = s[:1300]
    lc = luma(reg) * 255
    cur = lc[:640, -1280:].mean()
    if cur > corner_target:
        k = min(0.75, (cur - corner_target) / max(1e-3, (lc * mc)[:640, -1280:].mean()))
        reg *= (1 - k * mc)[..., None]
    rng = np.random.default_rng(seed)
    grain = rng.standard_normal((H // 2, W // 2), dtype=F32)
    grain = np.repeat(np.repeat(grain, 2, 0), 2, 1)
    g = grain * (0.004 + 0.005 * (1 - s.mean(-1)))
    tri = (rng.random((H, W), dtype=F32) - rng.random((H, W), dtype=F32)) / 255
    s = s + (g + tri)[..., None]
    return Image.fromarray((np.clip(s, 0, 1) * 255 + 0.5).astype(np.uint8))


# ----------------------------------------------------------------------------- silhouettes


def paint(img, mask, col, y0=0):
    """Composite a (rows, W) mask starting at row y0 with colour col (triple or (rows,W,3))."""
    a = mask[..., None]
    img[y0:y0 + mask.shape[0]] = img[y0:y0 + mask.shape[0]] * (1 - a) + col * a
    return img


def ridge_heights(base, amp, seed, cells=3.0, jag=0.0, octaves=6, peaks=None):
    """Heightfield (top-y per column).  jag>0 mixes in ridged noise for sharp alpine crests.
    peaks: list of (x_frac, height_px, half_width_px) triangular summits added on top."""
    n = noise1(W, cells, seed, octaves, 0.52)
    if jag:
        r = 1 - np.abs(noise1(W, cells * 1.7, seed + 9, octaves, 0.55))
        n = n * (1 - jag) + (r * 2 - 1.2) * jag
    h = base - amp * n
    if peaks:
        for xf, ph, hw in peaks:
            t = np.clip(1 - np.abs(XS - xf * W) / hw, 0, None)
            sh_ = t ** 1.25 * (1 + 0.25 * noise1(W, 12, seed + int(xf * 97), 3))
            h = np.minimum(h, base - ph * sh_)
        rd = 1 - np.abs(noise1(W, 28, seed + 5, 4, 0.55))
        h = h + (base - h) * 0.16 * (rd - 0.5) * 2
    return h.astype(F32)


def mountain(img, p, h, depth, seed, snow=0.0, snowline=None, rim=0.6, facet=0.55, fog=0.5, bottom=None):
    """Mountain layer: faceted light/shadow split from the crest slope, snow caps with a lit side,
    rim light along the crest, and haze pooling at the foot."""
    top = int(max(0, h.min() - 2))
    bot = H if bottom is None else int(bottom)
    ys = YY[top:bot, :1]
    m = np.clip(ys - h[None, :] + 0.5, 0, 1)
    depthpx = np.clip(ys - h[None, :], 0, None)
    hs = blur(h[None, :], 26)[0]
    # slope sampled at a laterally displaced column -> diagonal-ish facet boundaries
    wob = noise1(W, 9, seed + 3, 3)
    xi = np.clip(XS[None, :] + depthpx * (0.18 * wob[None, :] - 0.10 * p.lightx), 0, W - 1).astype(int)
    slope = np.gradient(hs)[xi]
    lit = smooth(-0.15, 0.35, slope * p.lightx * -1 * -1)  # facing the light
    lit = smooth(-0.25, 0.25, slope * p.lightx)
    base = p.layer(depth)
    shadow = base * 0.80
    litc = mix(base, p.rim, 0.10 + 0.15 * (1 - depth)) * 1.12
    col = mix(shadow, mix(shadow, litc, p.light_k), (lit * facet)[..., None])
    # couloir streaks
    st = _up(noise2(W // 8, max(2, (bot - top) // 8), 60, seed + 5, 3, aspect=0.15), W, bot - top)
    col = col * (1 + 0.02 * st)[..., None]
    if snow > 0:
        sl = h.min() + (snowline if snowline is not None else 0.4) * (np.median(h) - h.min())
        sn = noise1(W, 40, seed + 7, 4)
        # snow line wanders down gullies on the lit faces, stays higher in shadow
        edge = sl + 70 * sn[None, :] + 45 * lit
        snowm = smooth(edge + 12, edge - 12, ys) * smooth(0, 3, depthpx)
        snow_lit = mix(p.rim, lin("#ffffff"), 0.45) * 0.9
        snow_sh = mix(p.haze, p.sky_stops[0][1], 0.35) * 1.1
        snowc = mix(snow_sh, snow_lit, lit[..., None])
        snowc = mix(snowc, p.haze, depth * 0.35) * p.snow_k
        col = mix(col, snowc, (snowm * snow)[..., None])
    # rim light on the crest, strongest on lit faces
    rimm = np.exp(-depthpx / 5.0) * (0.4 + 0.6 * lit)
    col += (rimm * rim * 0.18)[..., None] * p.rim
    # haze pooling toward the bottom of the layer
    hz = smooth(np.median(h), np.median(h) + (bot - np.median(h)) * 0.8 + 1, ys) * fog
    col = mix(col, p.haze, hz[..., None] * (0.15 + 0.4 * depth) * (0.4 + 0.6 * p.mist))
    return paint(img, m, col, top)


def hills(img, p, h, depth, lit_amt=0.25, fog=0.4, bottom=None):
    top = int(max(0, h.min() - 2))
    bot = H if bottom is None else int(bottom)
    ys = YY[top:bot, :1]
    m = np.clip(ys - h[None, :] + 0.5, 0, 1)
    dp = np.clip(ys - h[None, :], 0, None)
    slope = np.gradient(blur(h[None, :], 20)[0])
    lit = smooth(-0.3, 0.3, slope * p.lightx)
    base = p.layer(depth)
    col = mix(base * 0.9, mix(base, p.rim, 0.10) * 1.1, (lit * lit_amt * 2)[None, :, None] * np.exp(-dp / 160)[..., None])
    col = col + (np.exp(-dp / 3) * 0.10)[..., None] * p.rim * (1 - depth * 0.5)
    hz = smooth(h.mean(), bot, ys) * fog
    col = mix(col, p.haze, hz[..., None] * (0.2 + 0.4 * depth))
    return paint(img, m, col, top)


def fog_band(img, p, yc, width, amount, seed, col=None, xfade=None):
    """Soft volumetric haze band centred at row yc."""
    y0, y1 = int(max(0, yc - width * 2.5)), int(min(H, yc + width * 2.5))
    n = _up(noise2(W // 8, max(2, (y1 - y0) // 8), 5, seed, 4, aspect=4), W, y1 - y0)
    a = np.exp(-((YY[y0:y1, :1] - yc) / width) ** 2) * (0.65 + 0.35 * n) * amount
    if xfade is not None:
        a = a * xfade[None, :]
    c = p.haze if col is None else col
    img[y0:y1] = mix(img[y0:y1], c, np.clip(a, 0, 1)[..., None])
    return img


def poly_mask(pts, ss=4):
    """Antialiased full-res mask of a polygon (pixel coords), drawn at ss x in its bbox only.
    Returns (mask, x0, y0)."""
    xs = [q[0] for q in pts]
    ys = [q[1] for q in pts]
    x0, y0 = int(max(0, min(xs) - 2)), int(max(0, min(ys) - 2))
    x1, y1 = int(min(W, max(xs) + 3)), int(min(H, max(ys) + 3))
    if x1 <= x0 or y1 <= y0:
        return np.zeros((0, 0), F32), 0, 0
    im = Image.new("L", ((x1 - x0) * ss, (y1 - y0) * ss), 0)
    ImageDraw.Draw(im).polygon([((x - x0) * ss, (y - y0) * ss) for x, y in pts], fill=255)
    im = im.resize((x1 - x0, y1 - y0), Image.BOX)
    return np.asarray(im, F32) / 255, x0, y0


def paint_poly(img, pts, col, alpha=1.0):
    m, x0, y0 = poly_mask(pts)
    if m.size == 0:
        return m, x0, y0
    a = (m * alpha)[..., None]
    reg = img[y0:y0 + m.shape[0], x0:x0 + m.shape[1]]
    reg[:] = reg * (1 - a) + (col if np.ndim(col) == 1 else col[y0:y0 + m.shape[0], x0:x0 + m.shape[1]]) * a
    return m, x0, y0


def fir(mask, litm, cx, base, ht, rng, ratio=None, top_off=0):
    """Adds one fir/pine to a (rows, W) mask (row 0 == top_off): tiered, slightly ragged."""
    ratio = ratio or rng.uniform(0.17, 0.25)
    hw = ht * ratio
    tiers = rng.integers(5, 9)
    y0, y1 = int(base - ht), int(base + 2)
    x0, x1 = int(max(0, cx - hw - 2)), int(min(W, cx + hw + 3))
    if x1 <= x0 or y1 <= top_off:
        return
    yy = np.arange(max(y0, top_off), min(y1, top_off + mask.shape[0]), dtype=F32)
    if yy.size == 0:
        return
    d = np.clip((yy - (base - ht)) / ht, 0, 1)
    f = (d * tiers + rng.uniform(0, 1)) % 1.0
    w = hw * (0.06 + 0.94 * d ** 0.95) * (0.62 + 0.38 * f ** 0.7)
    w += rng.normal(0, 0.8, yy.size) * (ht / 400)
    w = np.maximum(w, np.where(d > 0.93, hw * 0.09, 0))
    xx = np.arange(x0, x1, dtype=F32)
    dx = xx[None, :] - cx
    mm = np.clip(w[:, None] - np.abs(dx) + 0.5, 0, 1)
    r0 = int(yy[0]) - top_off
    sl = (slice(r0, r0 + yy.size), slice(x0, x1))
    mask[sl] = np.maximum(mask[sl], mm)
    if litm is not None:
        litm[sl] = np.maximum(litm[sl], mm * np.clip(-LIGHT[0] * dx / (w[:, None] + 1), 0, 1))


def forest(img, p, ground, depth, seed, density=1.0, hmin=60, hmax=160, gaps=None, bottom=None, lit=0.35,
           decid=0.0, xr=(0, W)):
    """Fir forest standing on a ground heightfield (top-y per column), plus deciduous clumps.
    gaps: optional (W,) array in [0,1], tree probability along x."""
    rng = np.random.default_rng(seed)
    top = int(max(0, ground.min() - hmax * 1.05 - 4))
    bot = H if bottom is None else int(bottom)
    rows = bot - top
    m = np.clip(YY[top:bot, :1] - ground[None, :] + 0.5, 0, 1).copy()
    lm = np.zeros_like(m)
    x = xr[0] - hmax * 0.2
    while x < xr[1] + hmax * 0.2:
        x += rng.uniform(0.18, 0.55) * hmin / density
        xi = int(np.clip(x, 0, W - 1))
        if gaps is not None and rng.uniform() > gaps[xi]:
            continue
        ht = rng.uniform(hmin, hmax) * (0.7 + 0.3 * rng.uniform()) ** 0.5
        if gaps is not None:
            ht *= 0.55 + 0.45 * gaps[xi]
        b = ground[xi] + rng.uniform(4, 18) * (hmax / 150)
        if rng.uniform() < decid:
            clump(m, lm, x, b, ht * 0.65, rng, top)
        else:
            fir(m, lm, x, b, ht, rng, top_off=top)
    base = p.layer(depth)
    lmd = lm
    col = base + (lmd * lit * 0.5)[..., None] * (mix(base, p.rim, 0.25) * 1.6 - base)
    col = mix(col, p.haze, (smooth(ground.mean(), bot, YY[top:bot, :1]) * 0.15 * depth)[..., None])
    return paint(img, m, col, top)


def clump(m, lm, cx, base, ht, rng, top_off):
    """Deciduous tree: union of soft discs on a short trunk."""
    r = ht * 0.32
    for _ in range(rng.integers(5, 9)):
        ox, oy = rng.normal(0, r * 0.6), -ht * 0.55 + rng.normal(0, r * 0.4)
        rr = r * rng.uniform(0.55, 0.95)
        x0, x1 = int(max(0, cx + ox - rr - 2)), int(min(W, cx + ox + rr + 3))
        y0, y1 = int(max(top_off, base + oy - rr - 2)), int(min(top_off + m.shape[0], base + oy + rr + 3))
        if x1 <= x0 or y1 <= y0:
            continue
        yy, xx = np.mgrid[y0:y1, x0:x1].astype(F32)
        d = np.hypot(xx - cx - ox, yy - base - oy)
        mm = np.clip(rr - d + 0.5, 0, 1)
        sl = (slice(y0 - top_off, y1 - top_off), slice(x0, x1))
        m[sl] = np.maximum(m[sl], mm)
        lm[sl] = np.maximum(lm[sl], mm * np.clip(-LIGHT[0] * (xx - cx - ox) / rr, 0, 1))
    tw = max(1.5, ht * 0.03)
    x0, x1 = int(cx - tw - 1), int(cx + tw + 2)
    y0, y1 = int(base - ht * 0.4), int(base + 2)
    if x0 >= 0 and x1 < W and y0 >= top_off:
        m[y0 - top_off:y1 - top_off, x0:x1] = np.maximum(m[y0 - top_off:y1 - top_off, x0:x1], 1.0)


def rock(img, p, cx, base, w, h, seed, depth=0.0):
    rng = np.random.default_rng(seed)
    n = 9
    pts = []
    for i in range(n + 1):
        t = i / n
        ang = math.pi * (1 - t)
        rr = rng.uniform(0.75, 1.0)
        pts.append((cx + math.cos(ang) * w * rr, base - math.sin(ang) * h * rr ** 1.5))
    m, x0, y0 = poly_mask(pts)
    base_c = p.layer(depth)
    xx = np.arange(x0, x0 + m.shape[1], dtype=F32)
    lit = np.clip((xx - cx) / w * p.lightx, 0, 1)[None, :]
    col = base_c * (0.9 + 0.5 * lit[..., None]) + (lit * 0.04)[..., None] * p.rim
    reg = img[y0:y0 + m.shape[0], x0:x0 + m.shape[1]]
    reg[:] = mix(reg, col, m[..., None])
    return img


def skyline(img, p, ground_y, seed, depth=0.3, x0=0, x1=W, hmin=80, hmax=420):
    """Buildings with lit windows (warm at night/dusk/dawn)."""
    rng = np.random.default_rng(seed)
    base = p.layer(depth)
    x = x0
    win = np.zeros((H, W), F32)
    while x < x1:
        bw = rng.uniform(60, 220)
        bh = rng.uniform(hmin, hmax)
        pts = [(x, ground_y), (x, ground_y - bh), (x + bw, ground_y - bh), (x + bw, ground_y)]
        paint_poly(img, pts, base * rng.uniform(0.85, 1.1))
        if p.windows > 0:
            for wy in np.arange(ground_y - bh + 18, ground_y - 14, 26):
                for wx in np.arange(x + 12, x + bw - 14, 22):
                    if rng.uniform() < 0.35:
                        win[int(wy):int(wy) + 10, int(wx):int(wx) + 8] = rng.uniform(0.4, 1.0)
        x += bw + rng.uniform(-10, 30)
    wc = lin("#ffc27a")
    img += (win * p.windows * 0.5 + blur(win, 6) * p.windows * 0.25)[..., None] * wc
    return img


def lighthouse(img, p, cx, base, ht, beam_dir=1.0):
    """Tapered tower with bands, gallery, lantern; lamp glow and a soft beam at dusk/night."""
    bw, tw = ht * 0.13, ht * 0.085
    dark = p.layer(0.05)
    paleL = mix(lin("#e8e2d8"), p.haze, 0.25) * (0.35 if p.t == "night" else 0.75 if p.t != "day" else 1.0)
    red = lin("#7a3c38") * (0.4 if p.t == "night" else 0.9)
    top = base - ht
    # body with light/shadow side
    m, x0, y0 = poly_mask([(cx - bw, base), (cx - tw, top), (cx + tw, top), (cx + bw, base)])
    yy = np.arange(y0, y0 + m.shape[0], dtype=F32)[:, None]
    xx = np.arange(x0, x0 + m.shape[1], dtype=F32)[None, :]
    halfw = tw + (bw - tw) * np.clip((yy - top) / ht, 0, 1)
    side = np.clip((xx - cx) / halfw * -p.lightx, -1, 1)  # +1 on lit side
    shade = 0.55 + 0.45 * smooth(-0.6, 0.8, side)
    bands = (np.floor((yy - top) / (ht / 5.0)) % 2 == 1)
    col = np.where(bands[..., None], red, paleL) * shade[..., None]
    col = mix(col, dark, 0.15)
    reg = img[y0:y0 + m.shape[0], x0:x0 + m.shape[1]]
    reg[:] = mix(reg, col, m[..., None])
    # gallery + lantern + cap
    g = top
    paint_poly(img, [(cx - tw * 1.45, g), (cx + tw * 1.45, g), (cx + tw * 1.45, g - ht * 0.025), (cx - tw * 1.45, g - ht * 0.025)], dark * 1.2)
    lw = tw * 0.8
    lt = g - ht * 0.025
    lh = ht * 0.10
    lampc = lin("#ffe2a8")
    on = p.beam > 0
    paint_poly(img, [(cx - lw, lt), (cx + lw, lt), (cx + lw, lt - lh), (cx - lw, lt - lh)], lampc * 2.5 if on else dark * 1.6)
    paint_poly(img, [(cx - lw * 1.25, lt - lh), (cx + lw * 1.25, lt - lh), (cx, lt - lh - ht * 0.09)], dark * 1.1)
    if on:
        ly = lt - lh * 0.5
        d = np.hypot(XX - cx, YY - ly)
        img += (np.exp(-(d / (ht * 0.08)) ** 2) * 1.4 + np.exp(-(d / (ht * 0.35)) ** 2) * 0.18)[..., None] * lampc * p.beam
        # beam: a soft volumetric cone, angled down over the sea and fading before the clock corner
        ang = math.radians(9)
        vx, vy = beam_dir * math.cos(ang), math.sin(ang)
        rx, ry = XX - cx, YY - ly
        along = rx * vx + ry * vy
        perp = np.abs(-rx * vy + ry * vx)
        width = 10 + along * 0.11
        cone = np.exp(-(perp / np.maximum(width, 1)) ** 2) * smooth(0, 60, along)
        fall = np.exp(-np.clip(along, 0, None) / (W * 0.16)) * smooth(W * 0.62, W * 0.45, XX)
        dust = 0.8 + 0.2 * _up(noise2(W // 8, H // 8, 6, 77, 3, aspect=3), W, H)
        img += (cone * fall * dust * 0.16 * p.beam)[..., None] * lampc
    return img


def water(img, p, wl, seed, tint=0.35, ripple=1.0, glitter=1.0, blur_px=3):
    """Mirror everything above row wl into the water: darkened, tinted, rippled, with horizontal
    streaks and a glitter path under the light."""
    wl = int(wl)
    n = H - wl
    rng = np.random.default_rng(seed)
    dy = np.arange(n, dtype=F32)
    src = np.clip(wl - 1 - dy, 0, wl - 1).astype(int)
    k = dy / n
    # per-row ripple offset grows toward the viewer
    off = (noise1(n, 120, seed, 4) * 6 + np.sin(dy * 0.11 + rng.uniform(0, 6)) * 2.0) * (0.3 + 3.0 * k ** 1.4) * ripple
    # per-pixel wobble from stretched noise
    wob = _up(noise2(W // 8, n // 4 + 2, 80, seed + 1, 3, aspect=0.12), W, n) * (2 + 10 * k[:, None]) * ripple
    xi = np.clip(XS[None, :] + off[:, None] + wob, 0, W - 1).astype(np.int32)
    refl = img[src[:, None], xi]
    refl = blur(refl, blur_px, blur_px * 1.5)
    streak = _up(noise2(W // 16, n // 2 + 2, 3, seed + 2, 4, aspect=0.04), W, n)
    s2 = smooth(0.15, 0.6, streak)
    wc = p.water
    out = mix(refl * 0.78, wc, tint + 0.25 * k[:, None, None])
    out *= (0.9 + 0.2 * s2)[..., None]
    # thin light lines (wind streaks) brighter near the horizon
    fine = _up(noise2(W // 8, n, 4, seed + 3, 3, aspect=0.015), W, n)
    lines = smooth(0.55, 0.8, fine) * (1 - k[:, None]) ** 2
    skyc = p.sky_stops[-1][1]
    out = mix(out, skyc * 0.8, (lines * 0.18)[..., None])
    if glitter > 0:
        gx = np.exp(-((XS - p.sx) / (W * (0.02 + 0.08 * k[:, None]))) ** 2)
        sp = smooth(0.45, 0.85, _up(noise2(W // 4, n // 2 + 2, 60, seed + 4, 3, aspect=0.08), W, n))
        out += (gx * sp * glitter * 0.5 * (1 - 0.6 * k[:, None]))[..., None] * p.sun_col
    img[wl:] = out
    # thin bright line at the waterline
    img[wl:wl + 3] = mix(img[wl:wl + 3], skyc, 0.25)
    return img


# ----------------------------------------------------------------------------- premium toolkit


def sample(a, x, y):
    """Bilinear lookup of 2D array a at float coords (any broadcastable shapes)."""
    h, w = a.shape
    x = np.clip(x, 0, w - 1.001)
    y = np.clip(y, 0, h - 1.001)
    x0 = x.astype(np.int32)
    y0 = y.astype(np.int32)
    fx, fy = x - x0, y - y0
    return ((a[y0, x0] * (1 - fx) + a[y0, x0 + 1] * fx) * (1 - fy)
            + (a[y0 + 1, x0] * (1 - fx) + a[y0 + 1, x0 + 1] * fx) * fy)


def terrain(img, p, h, depth, seed, snow=0.0, snowline=0.45, rim=0.8, detail=1.0, fog=0.5, bottom=None,
            gully=26, tint=None, lit_boost=1.0, shadow_k=0.70, strata=0.0):
    """Painterly mountain layer.  The crest heightfield h (top-y per column) gives the big forms;
    a sheared ridged-noise field adds spurs, gullies and striations that run downhill away from the
    summits, so faces get soft irregular light/shadow instead of a hard split.  Snow collects in
    gullies, rim light catches the crest on the lit side, haze pools at the foot."""
    top = int(max(0, h.min() - 3))
    bot = H if bottom is None else int(bottom)
    R = bot - top
    ys = YY[top:bot, :1]
    d = ys - h[None, :]
    m = np.clip(d + 0.5, 0, 1)
    dp = np.clip(d, 0, None)
    s1 = np.gradient(blur(h[None, :], 10)[0])
    s2 = np.gradient(blur(h[None, :], 70)[0])
    wob = noise1(W, 7, seed + 3, 3)
    xs_ = XS[None, :] + dp * (0.22 * wob[None, :])
    k = smooth(0, 380, dp)
    form = np.interp(xs_, XS, s1) * (1 - k) + np.interp(xs_, XS, s2) * k
    form = np.clip(form, -2.5, 2.5)
    # downhill shear: gullies lean away from summits
    shear = np.clip(np.interp(xs_, XS, s2) * 2.0, -1.2, 1.2)
    sw, sh = W // 2, R // 2 + 2
    n = noise2(sw, sh, gully, seed + 5, 5, aspect=0.40, gain=0.55)
    sx = (XS[None, :] + dp * shear * 0.9) / 2
    syy = (ys + 0 * XS[None, :] - top) / 2
    nn = sample(n, sx, syy)
    r = 1 - np.abs(nn) * 1.6
    r = np.clip(r, -0.6, 1)
    gx = np.gradient(r, axis=1) * 9.0
    gx = blur(gx, 1.2)
    lightv = form * 1.7 + gx * detail * 0.9
    lit = smooth(-0.55, 0.55, lightv * p.lightx)
    lit = lit * (1 - 0.35 * smooth(0, 700, dp))  # light falls off down the face
    base = p.layer(depth) if tint is None else tint
    shadow = mix(base * shadow_k, p.sky_stops[0][1], 0.12)
    litc = mix(base, p.rim, 0.18 + 0.12 * (1 - depth)) * (1.25 + 0.25 * p.light_k) * lit_boost
    col = mix(shadow, mix(shadow, litc, p.light_k), lit[..., None])
    # fine striations along the shear direction
    st = sample(noise2(sw, sh, 160, seed + 6, 3, aspect=0.25), sx * 1.0, syy)
    col = col * (1 + (0.07 * r + 0.05 * st) * detail)[..., None]
    if strata:
        sl_ = np.sin((ys + 18 * nn) / strata * 2 * math.pi) * 0.5 + 0.5
        col = col * (1 - 0.10 * smooth(0.6, 0.95, sl_))[..., None]
    col = col * (1.06 - 0.14 * smooth(0, 520, dp))[..., None]
    if snow > 0:
        sl = h.min() + snowline * (np.median(h) - h.min())
        n2 = sample(noise2(W // 4, R // 4 + 2, 30, seed + 7, 4), XS[None, :] / 4, (ys - top) / 4)
        score = (sl - ys) + 150 * (0.25 - r) * -1 + 55 * n2 + 50 * lit + 220 * np.exp(-dp / 60)
        score = score + 60 * (r - 0.2)  # ridges keep snow too on top; gullies carry it down
        gul = smooth(0.2, -0.3, r) * smooth(sl + 260, sl - 40, ys) * 120
        snowm = smooth(-8, 10, score + gul) * snow
        snowm *= smooth(0, 2.5, dp + 0.5)
        snow_lit = mix(lin("#ffffff"), p.rim, 0.30) * 1.25 * p.snow_k
        snow_sh = mix(mix(p.haze, p.sky_stops[0][1], 0.45), lin("#a8b8e0"), 0.25) * 0.95 * p.snow_k
        sl2 = smooth(-0.35, 0.45, lightv * p.lightx)
        snowc = mix(snow_sh, snow_lit, sl2[..., None])
        snowc = mix(snowc, p.haze, depth * 0.30) * (1 + 0.05 * st)[..., None]
        col = mix(col, snowc, snowm[..., None])
    rimm = np.exp(-dp / 4.0) * (0.25 + 0.75 * smooth(-0.3, 0.6, lightv * p.lightx))
    col += (rimm * rim * 0.35)[..., None] * p.rim
    med = np.median(h)
    hz = smooth(med - 60, bot + 1, ys) * fog
    col = mix(col, p.haze, np.clip(hz * (0.25 + 0.5 * depth) * (0.5 + 0.6 * p.mist) + depth * 0.10, 0, 1)[..., None])
    return paint(img, m, col, top)


def mist(img, p, yc, width, amount, seed, col=None, xfade=None, wisp=1.0, stretch=6.0):
    """Wispy fog: a soft band broken into long horizontal wisps."""
    y0, y1 = int(max(0, yc - width * 2.6)), int(min(H, yc + width * 2.6))
    if y1 <= y0:
        return img
    n = _up(noise2(W // 8, max(2, (y1 - y0) // 8), 4, seed, 5, aspect=stretch, gain=0.6), W, y1 - y0)
    yy = YY[y0:y1, :1]
    prof = np.exp(-((yy - yc) / width) ** 2)
    a = prof * (1 - wisp + wisp * smooth(-0.45, 0.55, n + 0.35 * (prof - 0.5))) * amount
    if xfade is not None:
        a = a * xfade[None, :]
    c = p.haze if col is None else col
    img[y0:y1] = mix(img[y0:y1], c, np.clip(a, 0, 1)[..., None])
    return img


def godrays(img, p, strength=0.25, steps=48, decay=0.965, thr=None, ymax=None, col=None):
    """Volumetric light shafts: radial blur of the bright sky toward the light source (1/4 res)."""
    s = 4
    sm = img[::s, ::s]
    L = luma(sm)
    if thr is None:
        thr = np.percentile(L, 75)
    b = np.clip(L - thr, 0, None)
    b = b / (b.max() + 1e-6)
    h4, w4 = b.shape
    yy, xx = np.mgrid[0:h4, 0:w4].astype(F32)
    cx, cy = p.sx / s, p.sy / s
    acc = np.zeros_like(b)
    wsum = 0.0
    for i in range(steps):
        t = i / steps * 0.85
        wgt = decay ** i
        acc += sample(b, xx + (cx - xx) * t, yy + (cy - yy) * t) * wgt
        wsum += wgt
    acc /= wsum
    acc = blur(acc, 1.5)
    if ymax is not None:
        acc *= smooth(ymax / s, ymax / s - 60, yy)
    up = _up(acc, W, H)
    c = p.glow_col if col is None else col
    img += (up * strength)[..., None] * c
    return img


def cloud_layer(img, p, seed, y0, y1, clusters=7, cover=1.0, kind="cumulus", avoid_corner=True, xr=(0.0, 1.0),
                scale=1.0, alpha=1.0):
    """Billowy cumulus banks (flat bases, puffy lit tops) or long stratus streaks, built at 1/4 res
    from soft puffs, broken up with noise, and lit from the light source."""
    s = 4
    w4, h4 = W // s, H // s
    rng = np.random.default_rng(seed)
    yy, xx = np.mgrid[0:h4, 0:w4].astype(F32)
    D = np.zeros((h4, w4), F32)
    if kind == "cumulus":
        for _ in range(clusters):
            cx = rng.uniform(xr[0], xr[1]) * w4
            yb = rng.uniform(y0, y1) / s
            wc = rng.uniform(160, 420) * scale / s * (0.6 + 0.6 * (yb * s - y0) / max(1, y1 - y0))
            dc = np.zeros_like(D)
            for _ in range(int(14 * wc / 60) + 6):
                u = rng.uniform(-1, 1)
                r = wc * 0.22 * (1 - abs(u)) ** 0.6 * rng.uniform(0.6, 1.15) + 2
                px = cx + u * wc * 0.55
                py = yb - r * rng.uniform(0.35, 0.9) - (1 - abs(u)) * wc * 0.12 * rng.uniform(0, 1)
                x0_, x1_ = int(max(0, px - r * 1.6)), int(min(w4, px + r * 1.6))
                y0_, y1_ = int(max(0, py - r * 1.6)), int(min(h4, py + r * 1.6))
                if x1_ <= x0_ or y1_ <= y0_:
                    continue
                dd = np.hypot(xx[y0_:y1_, x0_:x1_] - px, (yy[y0_:y1_, x0_:x1_] - py) * 1.1) / r
                dc[y0_:y1_, x0_:x1_] = np.maximum(dc[y0_:y1_, x0_:x1_], np.clip(1.15 - dd, 0, 1))
            dc *= smooth(yb + 3, yb - 4, yy)  # flat base
            D = np.maximum(D, dc)
        n = noise2(w4, h4, 40, seed + 1, 4, gain=0.55)
        D = smooth(0.12, 0.55, D * (0.85 + 0.35 * n)) * cover
    else:
        n = noise2(w4, h4, 3, seed + 1, 6, aspect=9, gain=0.6)
        n2 = noise2(w4, h4, 14, seed + 2, 4, aspect=4)
        band = smooth(y0 / s, (y0 + (y1 - y0) * 0.3) / s, yy) * smooth(y1 / s, (y1 - (y1 - y0) * 0.3) / s, yy)
        D = smooth(0.05, 0.45, n + 0.25 * n2 - (1 - cover) * 0.5) * band
    D = blur(D, 0.8)
    # lighting: density gradient toward the light
    bd = blur(D, 4)
    lx, ly = p.sx / s - xx, p.sy / s - yy
    ln = np.hypot(lx, ly) + 1e-3
    lx, ly = lx / ln, ly / ln
    sh = sample(bd, xx + lx * 6, yy + ly * 6)
    lit = np.clip(0.6 + (bd - sh) * 3.0, 0, 1)
    lit = lit * (1 - 0.30 * smooth(0.3, 1.0, bd))
    dl = np.hypot(xx * s - p.sx, yy * s - p.sy) / W
    glow = np.exp(-dl / 0.16)
    edge = smooth(0.5, 0.05, D) * (D > 0.01)
    col = mix(p.cloud_dark, p.cloud_lit, np.clip(lit * (0.6 + 0.4 * glow), 0, 1)[..., None])
    col += ((glow * 0.7 + edge * glow * 1.4) * lit)[..., None] * p.glow_col * 0.6
    a = np.clip(D * p.clouds * alpha, 0, 1)
    if avoid_corner:
        a *= 1 - 0.9 * smooth(0.55 * w4, 0.72 * w4, xx) * smooth(0.36 * h4, 0.22 * h4, yy)
    A = _up(a, W, H)
    C = np.stack([_up(col[..., c], W, H) for c in range(3)], -1)
    img[:] = img * (1 - A[..., None]) + C * A[..., None]
    return img


TREE_SEQ = [0]


def _fir_mask(cx, base, ht, rng, ratio=None, ragged=1.0):
    ratio = ratio or rng.uniform(0.17, 0.25)
    hw = ht * ratio
    tiers = rng.integers(6, 11)
    y0, y1 = int(base - ht), int(base + 2)
    x0, x1 = int(cx - hw - 3), int(cx + hw + 4)
    yy = np.arange(y0, y1, dtype=F32)
    d = np.clip((yy - (base - ht)) / ht, 0, 1)
    f = (d * tiers + rng.uniform(0, 1)) % 1.0
    w = hw * (0.05 + 0.95 * d ** 0.9) * (0.58 + 0.42 * f ** 0.6)
    w += rng.normal(0, 1.0, yy.size) * (ht / 300) * ragged
    w = np.maximum(w, np.where(d > 0.95, hw * 0.08, 0))
    xx = np.arange(x0, x1, dtype=F32)
    dx = xx[None, :] - cx
    # droop: branch tips hang lower at the edges
    mm = np.clip(w[:, None] - np.abs(dx) + 0.5, 0, 1)
    side = np.clip(dx / (w[:, None] + 1), -1, 1)
    return mm, side, x0, y0


def _round_mask(cx, base, ht, rng, lumpy=1.0):
    r = ht * 0.36
    x0, x1 = int(cx - r * 1.9), int(cx + r * 1.9)
    y0, y1 = int(base - ht * 1.05), int(base + 2)
    yy, xx = np.mgrid[y0:y1, x0:x1].astype(F32)
    m = np.zeros_like(xx)
    for _ in range(rng.integers(6, 11)):
        ox, oy = rng.normal(0, r * 0.55), -ht * 0.62 + rng.normal(0, r * 0.35)
        rr = r * rng.uniform(0.5, 0.85)
        dd = np.hypot(xx - cx - ox, (yy - base - oy) * 1.05)
        m = np.maximum(m, np.clip(rr - dd + 0.5, 0, 1))
    tw = max(1.5, ht * 0.035)
    trunk = np.clip(tw - np.abs(xx - cx) + 0.5, 0, 1) * (yy > base - ht * 0.45)
    m = np.maximum(m, trunk)
    side = np.clip((xx - cx) / (r * 1.3), -1, 1) * 0.7 + np.clip((base - ht * 0.75 - yy) / r, -1, 1) * 0.3
    return m, side, x0, y0


def trees(img, p, ground, depth, seed, density=1.0, hmin=60, hmax=160, gaps=None, kinds=None, cols=None,
          lit=0.6, xr=(0, W), bottom=None, rim=0.5, tex=0.15, sink=(4, 18), fill=True):
    """Individually coloured trees standing on a ground heightfield (top-y per column).
    kinds: list of (kind, weight) with kind in fir/round; cols: list of linear colours (tree hues)
    blended with the layer colour for this depth."""
    rng = np.random.default_rng(seed)
    kinds = kinds or [("fir", 1.0)]
    kn = [k for k, _ in kinds]
    kw = np.array([w for _, w in kinds], float)
    kw /= kw.sum()
    top = int(max(0, ground.min() - hmax * 1.1 - 6))
    bot = H if bottom is None else int(bottom)
    rows = bot - top
    base_c = p.layer(depth)
    C = np.zeros((rows, W, 3), F32) + base_c
    M = np.clip(YY[top:bot, :1] - ground[None, :] + 0.5, 0, 1).copy() * fill
    Lt = np.zeros((rows, W), F32)
    x = xr[0] - hmax * 0.3
    while x < xr[1] + hmax * 0.3:
        x += rng.uniform(0.2, 0.6) * hmin / density
        xi = int(np.clip(x, 0, W - 1))
        if gaps is not None and rng.uniform() > gaps[xi]:
            continue
        ht = rng.uniform(hmin, hmax) * (0.6 + 0.4 * rng.uniform()) ** 0.5
        if gaps is not None:
            ht *= 0.5 + 0.5 * gaps[xi]
        b = ground[xi] + rng.uniform(*sink) * (hmax / 150)
        kind = kn[rng.choice(len(kn), p=kw)]
        mm, side, x0, y0 = _fir_mask(x, b, ht, rng) if kind == "fir" else _round_mask(x, b, ht, rng)
        # clip to canvas rows/cols
        ya, xa = max(y0, top), max(x0, 0)
        yb, xb = min(y0 + mm.shape[0], bot), min(x0 + mm.shape[1], W)
        if yb <= ya or xb <= xa:
            continue
        mm = mm[ya - y0:yb - y0, xa - x0:xb - x0]
        side = side[ya - y0:yb - y0, xa - x0:xb - x0]
        tc = base_c
        if cols is not None:
            hue = cols[rng.integers(len(cols))] * rng.uniform(0.8, 1.15)
            tc = mix(hue, base_c, min(1.0, depth * 1.1))
        else:
            tc = base_c * rng.uniform(0.85, 1.12)
        sl = (slice(ya - top, yb - top), slice(xa, xb))
        a = mm[..., None]
        C[sl] = C[sl] * (1 - a) + tc * a
        M[sl] = np.maximum(M[sl], mm)
        lv = np.clip(-LIGHT[0] * side, 0, 1)
        Lt[sl] = Lt[sl] * (1 - mm) + lv * mm
    # foliage texture
    if tex:
        n = _up(noise2(W // 4, rows // 4 + 2, max(8, int(W / max(hmin, 8) * 1.2)), seed + 1, 3), W, rows)
        C *= (1 + tex * n)[..., None]
    litc = mix(C, p.rim, 0.25) * (1.15 + 0.35 * p.light_k)
    C = mix(C * 0.82, litc, (smooth(0.15, 1.0, Lt) * lit * p.light_k)[..., None])
    # rim: brightest on the lit edge of each tree (edge detected from mask)
    if rim:
        e = np.clip(M - _shift(M, int(-LIGHT[0] * 3), 0), 0, 1) * smooth(0.5, 1, Lt)
        C += (e * rim * 0.3)[..., None] * p.rim
    hzv = smooth(ground.mean() - hmax * 0.3, bot, YY[top:bot, :1])
    C = mix(C, p.haze, (0.12 * depth + hzv * 0.15 * depth)[..., None] * np.ones((1, 1, 1), F32))
    return paint(img, M, C, top)


def _shift(a, dx, dy):
    out = np.roll(a, (dy, dx), (0, 1))
    return out


def textured_rock(img, p, mask, x0, y0, seed, base, strata=40.0, crack=1.0, lit_dir=None, rimw=0.0, grassy=None):
    """Shade a rock mass (mask region at x0,y0) with warped strata, vertical cracks, noise faces and
    a lit edge."""
    hh, ww = mask.shape
    n = _up(noise2(max(2, ww // 4), max(2, hh // 4), max(3, ww / 220), seed, 5, gain=0.55), ww, hh)
    yy = np.arange(hh, dtype=F32)[:, None] + y0
    xx = np.arange(ww, dtype=F32)[None, :] + x0
    sl_ = np.sin((yy + 90 * n) / strata * 2 * math.pi) * 0.5 + 0.5
    lines = smooth(0.82, 0.97, sl_)
    cr = _up(noise2(max(2, ww // 4), max(2, hh // 4), max(3, ww / 60), seed + 1, 3, aspect=0.2), ww, hh)
    cracks = smooth(0.08, 0.0, np.abs(cr)) * crack
    gx = np.gradient(n, axis=1) * 40
    ld = p.lightx if lit_dir is None else lit_dir
    face = smooth(-0.6, 0.6, -gx * ld * 1.0 + 0.0)
    col = base * (0.75 + 0.55 * face)[..., None] * (1 - 0.12 * lines - 0.25 * cracks)[..., None]
    col = col * (1 + 0.12 * n)[..., None]
    if rimw:
        # brighten mask pixels near the lit-side / top edge
        e = np.clip(mask - _shift(mask, int(-ld * rimw), int(rimw)), 0, 1)
        col += (blur(e, 1.0) * 0.9)[..., None] * p.rim * p.light_k
    reg = img[y0:y0 + hh, x0:x0 + ww]
    reg[:] = mix(reg, col, mask[..., None])
    return img


def water2(img, p, wl, seed, tint=0.35, ripple=1.0, glitter=1.0, blur_px=3, breaks=1.0, path_w=1.0, moon=False):
    """Reflective water: mirror of the scene with ripple distortion that grows toward the viewer,
    wind-ruffled breaks (lighter matte patches with fine ripple lines), and a glitter path."""
    wl = int(wl)
    n = H - wl
    rng = np.random.default_rng(seed)
    dy = np.arange(n, dtype=F32)
    k = dy / n
    src = np.clip(wl - 1 - dy, 0, wl - 1)
    off = (noise1(n, 140, seed, 4) * 5 + np.sin(dy * 0.13 + rng.uniform(0, 6)) * 1.5) * (0.3 + 3.0 * k ** 1.3) * ripple
    wob = _up(noise2(W // 8, n // 4 + 2, 90, seed + 1, 3, aspect=0.10), W, n) * (1.5 + 12 * k[:, None]) * ripple
    xi = np.clip(XS[None, :] + off[:, None] + wob, 0, W - 1).astype(np.int32)
    vy = np.clip(src[:, None] + wob * 0.4 * k[:, None] * 0, 0, wl - 1).astype(np.int32)
    refl = img[vy, xi]
    refl = blur(refl, blur_px, blur_px * 1.6)
    wc = p.water
    out = mix(refl * 0.80, wc, np.clip(tint + 0.25 * k, 0, 1)[:, None, None])
    skyc = p.sky_stops[-1][1]
    # wind breaks: patches where the mirror is broken into a lighter matte surface
    if breaks:
        bn = _up(noise2(W // 8, n // 8 + 2, 3, seed + 5, 5, aspect=7, gain=0.6), W, n)
        bm = smooth(0.10, 0.45, bn) * breaks
        rip = _up(noise2(W // 4, n, 12, seed + 6, 3, aspect=0.03), W, n)
        ripl = smooth(0.2, 0.7, rip) * (0.6 + 0.4 * (1 - k[:, None]))
        matte = mix(wc * 1.1, skyc * 0.75, 0.35 + 0.25 * ripl[..., None])
        out = mix(out, matte, (bm * (0.55 + 0.25 * ripl))[..., None])
    fine = _up(noise2(W // 8, n, 4, seed + 3, 3, aspect=0.015), W, n)
    lines = smooth(0.55, 0.82, fine) * (1 - k[:, None]) ** 2
    out = mix(out, skyc * 0.85, (lines * 0.14)[..., None])
    if glitter > 0:
        gx = np.exp(-((XS - p.sx) / (W * (0.012 + 0.07 * k[:, None]) * path_w)) ** 2)
        sp = _up(noise2(W // 4, n // 2 + 2, 60, seed + 4, 2, aspect=6.0), W, n)
        sp = smooth(0.35, 0.75, sp)
        g = gx * sp * glitter * (0.9 - 0.5 * k[:, None])
        out += g[..., None] * p.sun_col * (1.2 if moon else 0.8)
        out += (gx * glitter * 0.08 * (1 - k[:, None]))[..., None] * p.glow_col
    img[wl:] = out
    img[wl:wl + 2] = mix(img[wl:wl + 2], skyc, 0.3)
    return img


# ----------------------------------------------------------------------------- heightfield terrain


def ridged(w, h, cells, seed, octaves=5, aspect=1.0, gain=0.5, sharp=2.0):
    """Ridged multifractal in [0,1] (1 on ridge lines), detail weighted by the coarser octaves."""
    rng = np.random.default_rng(seed)
    out = np.zeros((h, w), F32)
    weight = np.ones((h, w), F32)
    amp, tot, cx = 1.0, 0.0, cells
    for _ in range(octaves):
        cy = max(2, int(round(cx * h / w * aspect)))
        g = rng.uniform(-1, 1, (cy + 3, int(cx) + 3)).astype(F32)
        big = _up(g, (int(cx) + 3) * 16, (cy + 3) * 16)[16:-16, 16:-16]
        n = _up(big, w, h)
        r = np.clip(1 - np.abs(n), 0, 1) ** sharp
        out += r * amp * weight
        weight = np.clip(r * 1.4, 0, 1)
        tot += amp
        amp *= gain
        cx *= 2.1
    return out / tot


def hfield(img, p, E, zn, horizon, camh, bottom, rock, seed, light=None, snow_e=None, snow_amt=1.0,
           haze_far=0.6, haze_near=0.05, rim=0.8, strata=0.0, shadow=0.85, ambient=0.32, zscale=1800.0,
           grass=None, grass_col=None, tex=1.0, xwarp=None, snow_col=None, extra=None, wall_strata=0.0):
    """Render a heightfield E (S slices x W columns, near -> far, in near-distance pixels) as seen
    from a camera camh above E=0 with the eye level at row `horizon`.  zn: (S,) relative distance of
    each slice (1 = nearest).  Every pixel is shaded from the terrain normal (Lambert + horizon cast
    shadows), with snow on gentle high ground, strata, aerial perspective and rim light on ridges
    that stand in front of farther ground."""
    S = E.shape[0]
    zc = zn[:, None]
    ytop = horizon - (E - camh) / zc  # (S, W)
    if xwarp is not None:
        pass
    ymin = np.minimum.accumulate(ytop, axis=0)
    top = int(max(0, ymin[-1].min() - 2))
    bot = int(bottom)
    rows = np.arange(top, bot, dtype=F32)
    idx = np.empty((bot - top, W), np.int32)
    neg = -ymin
    for x in range(W):
        idx[:, x] = np.searchsorted(neg[:, x], -rows, side="left")
    sky = idx >= S
    idc = np.minimum(idx, S - 1)
    # normals
    dEx = np.gradient(E, axis=1)
    dz = np.gradient(zn) * zscale
    dEz = np.gradient(E, axis=0) / dz[:, None]
    if light is None:
        light = (p.lightx * 0.7, 0.55, -0.35)
    L = np.array(light, F32)
    L /= np.linalg.norm(L)
    nrm = np.sqrt(dEx ** 2 + 1 + dEz ** 2)
    lam = (-dEx * L[0] + L[1] - dEz * L[2]) / nrm
    slope = np.sqrt(dEx ** 2 + dEz ** 2)
    # cast shadows along x from the light side
    if abs(L[0]) > 0.05:
        tA = L[1] / abs(L[0]) * 1.0
        xs = XS[None, :] if L[0] < 0 else XS[None, ::-1]
        Ed = E if L[0] < 0 else E[:, ::-1]
        # light from +x when L[0] > 0: march from right
        v = Ed + (xs if L[0] < 0 else XS[None, :]) * 0
        PADX = 600
        Ep = np.concatenate([np.repeat(Ed[:, :1], PADX, 1), Ed], 1)
        v = Ep - np.arange(W + PADX, dtype=F32)[None, :] * tA
        cm = np.maximum.accumulate(v, axis=1)[:, PADX:]
        v = v[:, PADX:]
        sh = smooth(2, 30, cm - v)
        sh = sh if L[0] < 0 else sh[:, ::-1]
    else:
        sh = np.zeros_like(E)
    sh = np.clip(sh, 0, 1)
    diff = np.clip(lam, 0, 1) * (1 - shadow * sh)
    v = (zn - zn[0]) / max(1e-6, zn[-1] - zn[0])
    # colour per slice/column
    n1 = noise2(W, S, 60, seed + 11, 4, aspect=1.0)
    rk = rock if np.ndim(rock) == 3 else np.broadcast_to(rock, (S, W, 3))
    base = rk * (1 + 0.18 * n1 * tex)[..., None]
    if grass is not None:
        base = mix(base, grass_col, grass[..., None])
    if strata:
        st = np.sin(E / strata * 2 * math.pi + n1 * 1.5) * 0.5 + 0.5
        base = base * (1 - 0.22 * smooth(0.55, 0.95, st) * tex)[..., None]
    snowm = None
    if snow_e is not None:
        sn = noise2(W, S, 30, seed + 12, 4)
        snowm = smooth(snow_e - 60, snow_e + 40, E + 90 * sn) * smooth(1.6, 0.7, slope) * snow_amt
        sc = mix(lin("#f4f6ff"), p.rim, 0.25) if snow_col is None else snow_col
        base = mix(base, sc * 1.0, snowm[..., None])
    if extra is not None:
        base = extra(base, E, slope, lam)
    shadow_c = mix(p.sky_stops[0][1], p.haze, 0.5) * 0.9
    litc = mix(lin("#ffffff"), p.rim, 0.6) * (1.0 + 1.2 * p.light_k)
    shade = base * (shadow_c * ambient * 2.2 + litc * diff[..., None] * 1.0)
    col_s = mix(shade, p.haze, (haze_near + (haze_far - haze_near) * v ** 0.9)[:, None, None])
    # gather to the screen
    xg = np.broadcast_to(np.arange(W)[None, :], idc.shape)
    col = col_s[idc, xg]
    # antialias the edge where a slice starts (vertical coverage)
    yt = ymin[idc, xg]
    cov = np.clip(rows[:, None] + 1 - yt, 0, 1)
    above = np.vstack([col[:1], col[:-1]])
    col = mix(above, col, cov[..., None])
    if wall_strata:
        hp = camh + (horizon - rows[:, None]) * zn[idc]
        wn = _up(noise2(W // 8, (bot - top) // 8 + 2, 30, seed + 21, 3), W, bot - top)
        bands = np.sin(hp / wall_strata * 2 * math.pi + wn * 2.0) * 0.5 + 0.5
        bands2 = np.sin(hp / (wall_strata * 3.7) * 2 * math.pi + 1.3) * 0.5 + 0.5
        col = col * (1 - 0.05 * smooth(0.5, 0.95, bands) - 0.07 * bands2)[..., None]
    # rim light where a nearer ridge stands in front of farther ground
    ida = np.vstack([idc[:1], idc[:-1]])
    jump = smooth(3, 40, (ida - idc).astype(F32)) + sky[:-0 or None].astype(F32) * 0
    ridge = np.zeros_like(cov)
    jj = jump > 0
    ridge[jj] = 1
    rimm = blur(ridge, 0.8, 4.0) * 3.0
    rl = np.clip((-dEx * L[0] * 0.5 + 0.6), 0.2, 1)[idc, xg]
    col += (np.clip(rimm, 0, 1) * rim * rl * 0.35)[..., None] * p.rim
    m = np.clip(rows[:, None] + 1 - ymin[-1][None, :], 0, 1)
    paint(img, m, col, top)
    return dict(top=top, idx=idc, ytop=ytop, ymin=ymin, sky=sky)


# ----------------------------------------------------------------------------- scenes


def crest(base, seed, peaks, rough=1.0, cells=4.0, amp=50):
    """Irregular crest line: asymmetric summits with shoulders and secondary spurs, jagged in
    proportion to their height.  peaks: (x_frac, height, half_width)."""
    rng = np.random.default_rng(seed)
    h = base - amp * noise1(W, cells, seed, 5, 0.5)
    for i, (xf, ph, hw) in enumerate(peaks):
        cx = xf * W
        wl_, wr_ = hw * rng.uniform(0.75, 1.25), hw * rng.uniform(0.75, 1.25)
        u = np.where(XS < cx, (cx - XS) / wl_, (XS - cx) / wr_)
        t = np.clip(1 - u, 0, None)
        prof = t ** rng.uniform(1.05, 1.5)
        # shoulders: a secondary summit on one side
        sx_ = cx + rng.choice([-1, 1]) * hw * rng.uniform(0.35, 0.6)
        sh_ = np.clip(1 - np.abs(XS - sx_) / (hw * 0.35), 0, None) ** 1.3 * rng.uniform(0.25, 0.45)
        prof = np.maximum(prof, sh_ * (t > 0))
        h = np.minimum(h, base - ph * prof)
    jag = 1 - np.abs(noise1(W, 34, seed + 5, 5, 0.55))
    fine = noise1(W, 140, seed + 6, 3, 0.5)
    rel = np.clip((base - h) / 400, 0, 1.5)
    h = h + (base - h) * 0.10 * (jag - 0.5) * 2 * rough + fine * 6 * rel * rough
    return blur(h[None, :].astype(F32), 0.8)[0]


def scene_alpine_lake(t):
    over = {"dawn": {"sun": (0.27, 0.42)}, "dusk": {"sun": (0.30, 0.47)}, "day": {"sun": (0.22, 0.16)},
            "night": {"sun": (0.24, 0.19)}}[t]
    p = P(t, **over)
    wl = int(H * 0.585)
    img = sky(p, wl)
    if t == "night":
        img = stars(img, p, 11, wl, milky=(-W * 0.02, H * 0.58, W * 0.46, -H * 0.08, H * 0.11))
        img = light_disc(img, p, moon=True)
    else:
        img = light_disc(img, p)
    if t in ("dawn", "dusk"):
        img = cloud_layer(img, p, 21, int(H * 0.10), int(H * 0.34), kind="stratus", cover=0.75)
    img = cloud_layer(img, p, 22, int(H * 0.08), int(H * 0.30), kind="stratus", cover=0.55 if t == "day" else 0.4,
                      alpha=0.7)
    # the range: one heightfield, rendered with real normals and cast shadows
    S = 640
    zn = np.geomspace(1.0, 2.8, S).astype(F32)
    u = XS[None, :] / W
    v = ((zn - 1) / 1.8)[:, None]
    E = np.zeros((S, W), F32)
    for (mu, mv, A, ru, rv, ex) in [(0.33, 0.80, 1650, 0.17, 0.45, 1.5), (0.18, 0.62, 1150, 0.12, 0.35, 1.3),
                                    (0.47, 0.62, 1050, 0.11, 0.33, 1.4), (0.60, 0.92, 1100, 0.13, 0.35, 1.3),
                                    (0.08, 0.45, 700, 0.10, 0.30, 1.2), (0.76, 0.55, 600, 0.12, 0.30, 1.2),
                                    (0.92, 0.75, 650, 0.12, 0.35, 1.2), (0.25, 0.18, 330, 0.16, 0.18, 1.1),
                                    (0.70, 0.15, 300, 0.14, 0.16, 1.1), (0.97, 0.20, 320, 0.10, 0.2, 1.1),
                                    (0.03, 0.22, 380, 0.08, 0.2, 1.1)]:
        c = np.clip(1 - np.sqrt(((u - mu) / ru) ** 2 + ((v - mv) / rv) ** 2), 0, 1) ** ex
        E = np.maximum(E, A * c * 1.22)
    R = ridged(W, S, 7, 401, 6, aspect=2.4, gain=0.5)
    R2 = ridged(W, S, 22, 402, 4, aspect=2.4, gain=0.5)
    E = E * (0.55 + 0.55 * R) - E * 0.10 * (1 - R2) + 25 * noise2(W, S, 12, 403, 3, aspect=2.4)
    E = np.clip(E, 0, None)
    horizon, camh = wl - 46, 46
    Lz = {"dawn": 0.35, "dusk": 0.35, "day": -0.35, "night": -0.2}[t]
    Ly = {"dawn": 0.40, "dusk": 0.35, "day": 0.65, "night": 0.6}[t]
    rockc = mix(p.layer(0.25), lin("#6a6660"), 0.25 if t == "day" else 0.1)
    low = smooth(420, 150, E)[..., None]
    rockc = mix(np.broadcast_to(rockc, (S, W, 3)), mix(p.layer(0.2), lin("#2e4a34"), 0.45 if t == "day" else 0.2), low)
    hfield(img, p, E, zn, horizon, camh, wl, rockc, 404, light=(p.lightx * 0.75, Ly, Lz), snow_e=900,
           snow_amt=1.0, haze_far=0.42 * (0.7 + 0.3 * p.mist), haze_near=0.08, rim=1.0, zscale=2200,
           ambient=0.30 if t != "night" else 0.4)
    img = mist(img, p, wl - 120, 60, 0.30 * p.mist + 0.08, 5)
    h2 = np.full(W, wl - 40, F32)
    gx = XS / W
    img = mist(img, p, wl - 30, 45, 0.45 * p.mist + 0.1, 6)
    # forested shores on both sides with open water in the middle
    g = np.clip(np.maximum(smooth(0.44, 0.16, gx), smooth(0.64, 0.88, gx)), 0, 1)
    ground = (wl + 4 - 90 * g * (0.6 + 0.4 * noise1(W, 6, 31, 3))).astype(F32)
    ground = np.where(g > 0.02, ground, wl + 40)
    img = hills(img, p, ground, 0.34, fog=0.2, bottom=wl)
    img = trees(img, p, ground, 0.32, 31, density=1.6, hmin=50, hmax=130, gaps=np.clip(g * 1.3, 0, 1),
                bottom=wl, lit=0.6, rim=0.5)
    img = water2(img, p, wl, 41, tint=0.28 if t != "night" else 0.35, ripple=0.7, breaks=0.8,
                 glitter=0.25 if t != "day" else 0.1, moon=t == "night")
    img = mist(img, p, wl + 20, 40, 0.55 * p.mist + 0.08, 7, wisp=0.9, stretch=9)
    img = mist(img, p, wl + 120, 70, 0.25 * p.mist, 17, wisp=1.0, stretch=10)
    # foreground shores: layered forest framing both sides
    for i, (d, sd, x_l, x_r, hmn, hmx, lift) in enumerate([(0.22, 51, 0.34, 0.74, 130, 300, 300),
                                                         (0.10, 52, 0.27, 0.80, 220, 520, 420),
                                                         (0.0, 53, 0.19, 0.87, 420, 900, 560)]):
        gf = np.maximum(smooth(x_l, x_l - 0.22, gx), smooth(x_r, x_r + 0.2, gx))
        fg = (H - 40 - lift * gf ** 1.2 + 25 * noise1(W, 8, sd, 4) + i * 40).astype(F32)
        fg = np.where(gf > 0.01, fg, H + 200)
        img = hills(img, p, fg, d + 0.02, lit_amt=0.15, fog=0.0)
        img = trees(img, p, fg, d, sd, density=1.3 - 0.25 * i, hmin=hmn, hmax=hmx,
                    gaps=np.clip(gf * 1.8 - 0.2, 0, 1), lit=0.35, rim=0.4, tex=0.08)
    # shoreline boulders
    for i, (x, w_, h_) in enumerate([(0.30, 170, 110), (0.335, 80, 50), (0.75, 190, 120), (0.78, 70, 40)]):
        bx, by = W * x, int(H * 0.93) + i * 6
        pts = []
        rr = np.random.default_rng(60 + i)
        for j in range(11):
            a_ = math.pi * (1 - j / 10)
            q = rr.uniform(0.78, 1.0)
            pts.append((bx + math.cos(a_) * w_ * q, by - math.sin(a_) * h_ * q ** 1.4))
        mk, x0, y0 = poly_mask(pts)
        img = textured_rock(img, p, mk, x0, y0, 70 + i, p.layer(0.10) * 1.3, strata=18, crack=0.5, rimw=3)
    img = corner_calm(img, p)
    return finish(img, p, 1)


def scene_lighthouse_coast(t):
    over = {"day": {"sun": (0.30, 0.14)}, "dawn": {"sun": (0.62, 0.53)}, "dusk": {"sun": (0.58, 0.55)},
            "night": {"sun": (0.52, 0.20)}}[t]
    p = P(t, **over)
    wl = int(H * 0.60)
    img = sky(p, wl)
    if t == "night":
        img = stars(img, p, 12, wl, count=1800)
        img = light_disc(img, p, moon=True)
    else:
        img = light_disc(img, p)
    img = cloud_layer(img, p, 22, int(H * 0.10), int(H * 0.44), kind="stratus", cover=0.6, alpha=0.75)
    # receding headlands on the right: heightfield cliffs dropping into the sea
    S = 360
    zn = np.geomspace(1.0, 4.0, S).astype(F32)
    u = XS[None, :] / W
    v = ((zn - 1) / 3.0)[:, None]
    edge = 0.66 + 0.22 * v + 0.04 * noise2(W, S, 3, 701, 3, aspect=2)
    land = smooth(edge, edge + 0.05, u)
    R = ridged(W, S, 6, 702, 5, aspect=2.0)
    E = land * (120 + 90 * R + 110 * smooth(edge + 0.05, edge + 0.35, u)) * (1 - 0.3 * v)
    rockc = mix(p.layer(0.5), lin("#4a5a48"), 0.3 if t == "day" else 0.12)
    hfield(img, p, E.astype(F32), zn, wl - 4, 4, wl + 2, rockc, 703, light=(p.lightx * 0.7, 0.5, -0.2),
           haze_far=0.75, haze_near=0.35, rim=0.6, zscale=3000, strata=40, tex=0.6)
    img = mist(img, p, wl - 10, 26, 0.35 * p.mist + 0.05, 80)
    img = water2(img, p, wl, 42, tint=0.42, ripple=1.4, breaks=1.0, glitter=0.9 if t != "day" else 0.35,
                 blur_px=5, path_w=1.4, moon=t == "night")
    # long, low swell lines
    n = H - wl
    k = np.arange(n, dtype=F32)[:, None] / n
    sw = _up(noise2(W // 8, n // 2, 2, 44, 4, aspect=14), W, n)
    lines = np.sin(np.arange(n, dtype=F32)[:, None] ** 0.75 * 2.2 + sw * 3) * 0.5 + 0.5
    img[wl:] *= (1 - 0.08 * smooth(0.7, 1.0, lines) * (0.3 + k))[..., None]
    img = mist(img, p, wl + 10, 30, 0.30 * p.mist, 9)
    # the headland and cliff on the left
    gx = XS / W
    cliff_edge = 0.44
    ch = (H * 0.545 + 30 * noise1(W, 5, 81, 4) - 40 * smooth(0.35, 0.0, gx) + 4 * noise1(W, 60, 82, 3)).astype(F32)
    pts = [(0, H)] + [(x, float(ch[int(x)])) for x in np.arange(0, W * cliff_edge, 8)]
    rng = np.random.default_rng(84)
    y = ch[int(W * cliff_edge)]
    x = W * cliff_edge
    while y < H + 10:  # ragged cliff face stepping down and out
        x += rng.uniform(4, 30)
        y += rng.uniform(25, 90)
        pts.append((x, y))
    pts.append((x, H + 10))
    mk, x0, y0 = poly_mask(pts)
    rockc = p.layer(0.10) * 1.25
    img = textured_rock(img, p, mk, x0, y0, 85, rockc, strata=55, crack=0.6, rimw=0)
    # grassy top with a rim of light
    top0 = int(ch.min())
    dpg = np.clip(YY[top0:, :1] - ch[None, :], 0, None)
    inside = np.clip(YY[top0:, :1] - ch[None, :] + 0.5, 0, 1) * smooth(cliff_edge + 0.005, cliff_edge - 0.02, gx)
    gn = _up(noise2(W // 4, (H - top0) // 4, 40, 86, 3), W, H - top0)
    grassd = smooth(70 + 25 * gn, 10, dpg) * inside
    gc = mix(lin("#3a4a2c"), p.layer(0.15), 0.45) * (0.9 + 0.2 * gn)[..., None]
    img[top0:] = mix(img[top0:], gc, grassd[..., None])
    img[top0:] += (np.exp(-dpg / 3) * inside * 0.5)[..., None] * p.rim * p.light_k
    # a worn footpath from the cottage toward the edge and a short fence
    lx = int(W * 0.26)
    pth = [(lx - 420 + 60 * math.sin(i * 0.3) + i * 22, ch[int(lx - 420 + i * 22)] + 8 + i * 0.9) for i in range(30)]
    for (xa, ya), (xb, yb) in zip(pth, pth[1:]):
        paint_poly(img, [(xa, ya), (xb, yb), (xb, yb + 4), (xa, ya + 4)], mix(gc.mean((0, 1)), p.haze, 0.35) * 1.2, 0.5)
    fc = p.layer(0.05) * 0.9
    for i in range(7):
        fx = W * 0.335 + i * 52
        fy = ch[int(fx)] + 6
        paint_poly(img, [(fx - 2.5, fy), (fx + 2.5, fy), (fx + 2.5, fy - 34), (fx - 2.5, fy - 34)], fc)
        if i:
            for dyr in (12, 25):
                ya, yb = ch[int(fx - 52)] + 6 - dyr, fy - dyr
                paint_poly(img, [(fx - 52, ya), (fx, yb), (fx, yb + 2.5), (fx - 52, ya + 2.5)], fc)
    for i, (x_, w_, h_) in enumerate([(0.50, 70, 110), (0.535, 40, 55)]):
        img = rock(img, p, W * x_, wl + 30 + i * 10, w_, h_, 90 + i, depth=0.15)
    img = lighthouse(img, p, lx, int(ch[lx]) + 10, H * 0.30, beam_dir=1.0)
    cxh, cb = lx - 230, int(ch[lx - 230]) + 12
    paint_poly(img, [(cxh - 110, cb), (cxh - 110, cb - 90), (cxh + 100, cb - 90), (cxh + 100, cb)], p.layer(0.04) * 1.15)
    paint_poly(img, [(cxh - 130, cb - 88), (cxh + 120, cb - 88), (cxh + 70, cb - 160), (cxh - 80, cb - 160)], p.layer(0.04) * 0.8)
    if p.windows > 0:
        paint_poly(img, [(cxh + 20, cb - 30), (cxh + 50, cb - 30), (cxh + 50, cb - 65), (cxh + 20, cb - 65)], lin("#ffc27a") * 1.0 * p.windows)
    img = corner_calm(img, p)
    return finish(img, p, 2)


def dunes(img, p, base, amp, depth, seed, cells=3.0, bottom=None, sharp=0.75):
    """Dune layer with sharp asymmetric crests and a two-tone lit/shadow face."""
    n = noise1(W, cells, seed, 3, 0.4)
    ph = np.cumsum(1 + 0.4 * n) / W * cells * 2 * math.pi
    saw = (ph / (2 * math.pi)) % 1.0
    # skewed triangle: slow rise, quick fall (or mirrored to face the light)
    if p.lightx > 0:
        saw = 1 - saw
    prof = np.where(saw < sharp, saw / sharp, (1 - saw) / (1 - sharp))
    prof = prof ** 1.4
    h = (base - amp * (0.55 * prof + 0.45 * (noise1(W, cells * 0.6, seed + 1, 3) * 0.5 + 0.5))).astype(F32)
    h = blur(h[None, :], 1.5)[0]
    top = int(h.min() - 2)
    bot = H if bottom is None else int(bottom)
    ys = YY[top:bot, :1]
    m = np.clip(ys - h[None, :] + 0.5, 0, 1)
    dp = np.clip(ys - h[None, :], 0, None)
    # face split: the crest line drops diagonally from each summit
    xi = np.clip(XS[None, :] - p.lightx * dp * (1.9 - np.clip(dp / (amp * 2.5), 0, 1.2)), 0, W - 1).astype(int)
    slope = np.gradient(blur(h[None, :], 14)[0])[xi]
    lit = smooth(-0.08, 0.08, slope * p.lightx) * np.exp(-dp / (amp * 2.2))
    base_c = p.layer(depth)
    warm = mix(base_c, p.rim, 0.14 + 0.30 * depth) * (0.95 + 0.4 * depth)
    col = mix(base_c * 0.78, warm, lit[..., None] * 0.85)
    col += (np.exp(-dp / 3) * 0.18)[..., None] * p.rim
    col = mix(col, p.haze, (smooth(h.mean(), h.mean() + amp * 3, ys) * 0.2 * depth)[..., None])
    return paint(img, m, col, top)


def butte(img, p, cx, base, w, h, depth, seed):
    """Mesa/butte: flat cap, steep stepped sides, talus slope."""
    rng = np.random.default_rng(seed)
    cap = w * rng.uniform(0.45, 0.6)
    pts = [(cx - w * 1.3, base), (cx - w * 0.9, base - h * 0.28), (cx - w * 0.72, base - h * 0.42),
           (cx - cap * 1.02, base - h * 0.95), (cx - cap, base - h), (cx + cap, base - h),
           (cx + cap * 1.04, base - h * 0.93), (cx + w * 0.7, base - h * 0.40), (cx + w * 0.95, base - h * 0.25),
           (cx + w * 1.35, base)]
    m, x0, y0 = poly_mask(pts)
    xx = np.arange(x0, x0 + m.shape[1], dtype=F32)[None, :]
    yy = np.arange(y0, y0 + m.shape[0], dtype=F32)[:, None]
    lit = smooth(-0.02, 0.02, ((xx - cx + p.lightx * w * 0.15) * p.lightx) / w) * np.ones_like(yy)
    base_c = p.layer(depth)
    warm = mix(base_c, p.rim, 0.35) * 1.3
    col = mix(base_c * 0.82, warm, lit[..., None] * 0.8)
    strata = np.sin((yy - base) / h * 26 + 0.4 * np.sin(xx * 0.01)) * 0.5 + 0.5
    col = col * (1 - 0.07 * strata)[..., None]
    col = mix(col, p.haze, (smooth(base - h * 0.3, base, yy) * 0.35)[..., None])
    reg = img[y0:y0 + m.shape[0], x0:x0 + m.shape[1]]
    reg[:] = mix(reg, col, m[..., None])
    return img


def scene_desert_milky_way(t):
    over = {"dawn": {"sun": (0.66, 0.53), "haze": "#d8a090", "far": "#a07080", "near": "#2a1a24",
                     "rim": "#ffc090"},
            "day": {"sun": (0.22, 0.15), "haze": "#d0c4bc", "far": "#b08a74", "near": "#4a2e22",
                    "rim": "#ffe0b0", "clouds": 0.5},
            "dusk": {"sun": (0.30, 0.545), "far": "#8a4a5a", "near": "#1e0e1a", "rim": "#ff9a50",
                     "haze": "#c07068"},
            "night": {"sun": (0.18, 0.25), "far": "#161c34", "near": "#05060c", "haze": "#222a46", "rim": "#5a6688",
                      "sun_r": 0, "sun_glow": 0.15, "clouds": 0.0}}[t]
    p = P(t, **over)
    hz = int(H * 0.60)
    img = sky(p, hz)
    if t == "night":
        img = stars(img, p, 13, hz + 40, count=2200,
                    milky=(W * 0.02, H * 0.66, W * 0.50, -H * 0.10, H * 0.13))
    else:
        img = light_disc(img, p)
        img = cloud_layer(img, p, 23, int(H * 0.06), int(H * 0.36), kind="stratus", cover=0.45, alpha=0.6)
    # one heightfield from the foreground dunes to the mesas on the horizon
    S = 900
    zn = np.geomspace(1.0, 40.0, S).astype(F32)
    u = XS[None, :] / W
    zc = zn[:, None]
    rng = np.random.default_rng(141)
    E = np.zeros((S, W), F32)
    # dunes: curved asymmetric crests (gentle windward slope, steep slip face)
    wav = noise2(W, S, 3, 142, 3, aspect=3)
    ph = (np.log(zc) * 2.4 + 0.45 * np.sin(u * 5 + np.log(zc) * 1.7) + 0.9 * wav) % 1.0
    prof = np.where(ph < 0.8, ph / 0.8, (1 - ph) / 0.2) ** 2.0
    amp = 240 * (0.5 + 0.5 * noise2(W, S, 3, 143, 3, aspect=3))
    E += prof * amp
    E += 6 * noise2(W, S, 30, 144, 2, aspect=3)
    # mesas and buttes: flat caps, steep eroded walls, talus aprons
    xworld = (u - 0.5) * zc  # world x (in near-screen widths)
    zw = zc
    for (mx, mz, rx, rz, A) in [(-1.7, 14, 0.55, 1.2, 4800), (-0.55, 22, 0.75, 1.8, 7200), (0.2, 25, 0.22, 0.8, 6400),
                                (-1.25, 13, 0.07, 0.25, 4300), (0.42, 24, 0.06, 0.25, 5200),
                                (3.6, 24, 1.3, 2.2, 4200), (-5.2, 32, 2.0, 3, 4600), (6.5, 34, 1.2, 3, 3400)]:
        ax_, az_ = (xworld - mx) / rx, (zw - mz) / rz
        ca, sa = math.cos(mx), math.sin(mx)
        bx_, bz_ = ax_ * ca - az_ * sa, ax_ * sa + az_ * ca
        dd = (np.abs(bx_) ** 3.5 + np.abs(bz_) ** 3.5) ** (1 / 3.5)
        dd = dd * (1 + 0.16 * noise2(W, S, 10, int(mx * 10 + 300), 3, aspect=3)
                   + 0.10 * (ridged(W, S, 40, int(mx * 10 + 310), 3, aspect=3) - 0.5))
        dd = dd * (1 + 0.06 * smooth(0.6, 0.9, E / A))
        wall = smooth(1.0, 0.86, dd)
        talus = smooth(1.6, 1.0, dd) * 0.28
        E = np.maximum(E, A * np.maximum(wall, talus * (0.8 + 0.2 * wall)))
    horizon, camh = hz - 20, 20 + (H - hz)
    sandc = {"dawn": "#c08070", "day": "#c08a62", "dusk": "#b06a50", "night": "#3a3e58"}[t]
    rockc = {"dawn": "#a85a4a", "day": "#a85e40", "dusk": "#94503c", "night": "#343852"}[t]
    rk = mix(lin(sandc), lin(rockc), smooth(300, 700, E)[..., None])
    Lz = {"dawn": 0.45, "dusk": 0.4, "day": -0.3, "night": -0.2}[t]
    Ly = {"dawn": 0.25, "dusk": 0.25, "day": 0.7, "night": 0.6}[t]
    hfield(img, p, E, zn, horizon, camh, H, rk, 145, light=(p.lightx * 0.85, Ly, Lz), haze_far=0.55,
           haze_near=0.0, rim=0.35, zscale=60, strata=0, wall_strata=320, tex=0.5, ambient=0.34 if t != "night" else 0.5)
    img = mist(img, p, hz - 10, 30, 0.25 * p.mist + 0.05, 132, wisp=0.6)
    # a few desert shrubs and a lone tree in the near ground
    gy = np.full(W, H * 0.86, F32) + 30 * noise1(W, 3, 150, 3)
    gaps = np.zeros(W, F32)
    for x_ in (0.08, 0.13, 0.36, 0.58, 0.86):
        gaps = np.maximum(gaps, np.exp(-((XS / W - x_) / 0.012) ** 2))
    img = trees(img, p, gy.astype(F32), 0.05, 151, density=0.9, hmin=40, hmax=90, gaps=gaps,
                kinds=[("round", 1.0)], lit=0.3, rim=0.3, tex=0.05, sink=(0, 4), fill=False)
    img = joshua(img, p, W * 0.17, H * 0.80, 520, 152)
    img = corner_calm(img, p)
    return finish(img, p, 3)


def joshua(img, p, cx, base, ht, seed):
    """Lone desert tree: a forking trunk with tufted crowns, painted as a soft silhouette."""
    rng = np.random.default_rng(seed)
    col = p.layer(0.02) * 0.9
    tips = []

    def branch(x, y, ang, ln, wd, lvl):
        x2, y2 = x + math.cos(ang) * ln, y - math.sin(ang) * ln
        nx, ny = -math.sin(ang), -math.cos(ang)
        w2 = wd * 0.72
        paint_poly(img, [(x + nx * wd, y + ny * wd), (x2 + nx * w2, y2 + ny * w2), (x2 - nx * w2, y2 - ny * w2),
                         (x - nx * wd, y - ny * wd)], col)
        if lvl == 0:
            tips.append((x2, y2))
            return
        for da in (rng.uniform(0.35, 0.6), -rng.uniform(0.35, 0.6)):
            branch(x2, y2, ang + da, ln * rng.uniform(0.6, 0.8), w2, lvl - 1)

    branch(cx, base, math.pi / 2 + rng.uniform(-0.05, 0.05), ht * 0.42, ht * 0.045, 3)
    for (x, y) in tips:
        r = ht * rng.uniform(0.05, 0.07)
        pts = []
        for j in range(28):
            a_ = j / 28 * 2 * math.pi
            rr = r * (0.75 + 0.35 * abs(math.sin(a_ * 5 + rng.uniform(0, 6))))
            pts.append((x + math.cos(a_) * rr, y + math.sin(a_) * rr * 0.9))
        paint_poly(img, pts, col * 1.05)
    return img


# ----------------------------------------------------------------------------- new scenes


def scene_misty_forest(t):
    over = {"dawn": {"sun": (0.40, 0.40), "haze": "#c8a8b0", "far": "#8a8aa8", "near": "#141a26"},
            "day": {"sun": (0.42, 0.20), "haze": "#a8bccc", "far": "#7890a4", "near": "#16222a", "sun_glow": 0.25},
            "dusk": {"sun": (0.38, 0.42), "haze": "#c08a8a", "far": "#7a6080", "near": "#140e1c"},
            "night": {"sun": (0.36, 0.22), "haze": "#2e4060", "far": "#22324e", "near": "#04070c"}}[t]
    p = P(t, **over)
    img = sky(p, int(H * 0.62))
    if t == "night":
        img = stars(img, p, 31, int(H * 0.5), count=1400)
        img = light_disc(img, p, moon=True)
    else:
        img = light_disc(img, p)
    img = cloud_layer(img, p, 32, int(H * 0.08), int(H * 0.34), kind="stratus", cover=0.5, alpha=0.6)
    # successive forested ridges stepping down into a fog-filled valley
    layers = [(H * 0.50, 140, 0.92, 2.0, 20, 40), (H * 0.57, 170, 0.78, 2.6, 30, 60),
              (H * 0.65, 200, 0.60, 3.0, 45, 95), (H * 0.74, 230, 0.40, 3.4, 70, 150),
              (H * 0.86, 260, 0.18, 3.8, 120, 260)]
    for i, (base, amp, d, cells, hmn, hmx) in enumerate(layers):
        side = (XS / W - 0.5) * (1 if i % 2 else -1)
        hgt = (base - amp * (0.55 + 0.45 * noise1(W, cells * 0.5, 300 + i, 4)) - amp * 1.4 * side
               - amp * 0.5 * np.abs(XS / W - 0.45)).astype(F32)
        img = hills(img, p, hgt, d, lit_amt=0.15, fog=0.3)
        img = trees(img, p, hgt, d, 310 + i, density=1.3, hmin=hmn, hmax=hmx, lit=0.35, rim=0.3, tex=0.06)
        img = mist(img, p, base + amp * 0.1, 70 + i * 25, (0.55 - 0.08 * i) * (0.6 + 0.5 * p.mist), 320 + i,
                   wisp=0.8, stretch=8)
    if t != "night":
        img = godrays(img, p, strength=0.9 if t != "day" else 0.5, ymax=H * 0.85, thr=None)
    else:
        img = godrays(img, p, strength=0.18, ymax=H * 0.85)
    # dark framing firs
    gx = XS / W
    gf = np.maximum(smooth(0.16, 0.0, gx), smooth(0.86, 1.0, gx))
    fg = (H - 30 - 80 * gf).astype(F32)
    img = trees(img, p, fg, 0.0, 340, density=0.9, hmin=600, hmax=1100, gaps=np.clip(gf * 2, 0, 1), lit=0.25,
                rim=0.3, tex=0.05)
    img = corner_calm(img, p)
    return finish(img, p, 4)


def scene_city_rain(t):
    over = {"dawn": {"sky": [(0.0, "#2a2e44"), (0.3, "#4a4a62"), (0.55, "#8a7a88"), (0.62, "#b49a98")],
                     "haze": "#8a7e8e", "far": "#5a5a70", "near": "#16161e", "sun_r": 0, "sun_glow": 0.3,
                     "windows": 0.5, "cloud_lit": "#8a8094", "cloud_dark": "#4a4a5e"},
            "day": {"sky": [(0.0, "#323c48"), (0.3, "#4e5a66"), (0.55, "#76808a"), (0.62, "#8a929a")],
                    "haze": "#8a949e", "far": "#68727e", "near": "#1e242a", "sun_r": 0, "sun_glow": 0.0,
                    "windows": 0.15, "rim": "#c0c8d0", "cloud_lit": "#9aa2aa", "cloud_dark": "#5e6670"},
            "dusk": {"sky": [(0.0, "#1a1630"), (0.3, "#3a2a4a"), (0.55, "#7a4a5a"), (0.62, "#a86a62")],
                     "haze": "#7a5a6a", "far": "#4a3a54", "near": "#100c16", "sun_r": 0, "sun_glow": 0.3,
                     "windows": 0.8},
            "night": {"sky": [(0.0, "#05070e"), (0.3, "#0c1220"), (0.55, "#1a2436"), (0.62, "#2a3044")],
                      "haze": "#2a3248", "far": "#1a2234", "near": "#05070c", "sun_r": 0, "sun_glow": 0.0,
                      "windows": 1.0, "cloud_lit": "#2a3044", "cloud_dark": "#0e121c"}}[t]
    over["sun"] = (0.3, 0.5)
    p = P(t, **over)
    street = int(H * 0.66)
    img = sky(p, street)
    img = cloud_layer(img, p, 41, int(H * 0.02), int(H * 0.40), kind="stratus", cover=0.9, alpha=0.8,
                      avoid_corner=True)
    rng = np.random.default_rng(42)
    wc = lin("#ffc684")
    glow = np.zeros((H, W), F32)
    # three rows of towers fading into the rain haze
    for row, (d, hmin, hmax, wmin, wmax, base) in enumerate([(0.85, 300, 700, 120, 260, street - 40),
                                                             (0.62, 250, 900, 160, 340, street - 10),
                                                             (0.35, 200, 620, 220, 420, street + 5)]):
        x = -rng.uniform(0, 200)
        while x < W:
            bw = rng.uniform(wmin, wmax)
            gxf = (x + bw / 2) / W
            bh = rng.uniform(hmin, hmax) * (1 - 0.55 * smooth(0.55, 0.8, gxf))  # lower under the clock
            col = p.layer(d) * rng.uniform(0.9, 1.08)
            top = base - bh
            pts = [(x, base + 400), (x, top), (x + bw, top), (x + bw, base + 400)]
            if rng.uniform() < 0.3:
                pts = [(x, base + 400), (x, top), (x + bw * 0.5, top - bh * 0.06), (x + bw, top), (x + bw, base + 400)]
            paint_poly(img, pts, col)
            # windows: sparse, soft, a few lit floors
            if p.windows > 0:
                fy = top + 30
                while fy < base - 20:
                    if rng.uniform() < 0.12:
                        for wx in np.arange(x + 14, x + bw - 20, 26):
                            if rng.uniform() < 0.45:
                                glow[int(fy):int(fy) + 9, int(wx):int(wx) + 12] = rng.uniform(0.3, 1.0) * (1 - d * 0.6)
                    fy += 30
            x += bw + rng.uniform(4, 40)
        img = mist(img, p, base - 40, 120, 0.35, 43 + row, wisp=0.5)
    gl = glow * p.windows
    img += (gl * 0.5 + blur(gl, 5) * 0.6 + blur(gl, 40) * 0.5)[..., None] * wc
    # wet street: blurred, vertically smeared reflection of the city
    n = H - street
    src = np.clip(street - 1 - np.arange(n) * 0.9, 0, street - 1).astype(int)
    refl = img[src]
    refl = blur(refl, 10, 50)
    k = np.arange(n, dtype=F32)[:, None] / n
    road = p.near * 1.4
    img[street:] = mix(refl * 0.55, road, (0.35 + 0.4 * k)[..., None])
    # street lamps with glow pools and long reflections
    for lx in (0.08, 0.30, 0.52):
        x = W * lx
        paint_poly(img, [(x - 5, street + 10), (x + 5, street + 10), (x + 4, street - 330), (x - 4, street - 330)], p.near * 0.8)
        paint_poly(img, [(x - 4, street - 330), (x + 60, street - 335), (x + 60, street - 325), (x - 4, street - 322)], p.near * 0.8)
        lc = lin("#ffd8a0") * (0.2 + 0.7 * p.windows)
        d = np.hypot(XX - x - 56, YY - street + 318)
        img += (np.exp(-(d / 12) ** 2) * 1.2 + np.exp(-(d / 90) ** 2) * 0.07)[..., None] * lc
        rx = np.exp(-((XS - x - 56) / 40) ** 2)[None, :]
        ry = np.exp(-(np.arange(n, dtype=F32)[:, None]) / 500)
        img[street:] += (rx * ry * 0.25)[..., None] * lc
    # light rain: thin slanted streaks, sparse and faint
    rain = np.zeros((H // 2, W // 2), F32)
    nr = 1800
    xs_ = rng.uniform(0, W // 2, nr).astype(int)
    ys_ = rng.uniform(0, H // 2, nr).astype(int)
    rain[ys_, xs_] = rng.uniform(0.3, 1.0, nr)
    rain = _box(_box(rain, 0, 1), 18, 0)
    rain = np.roll(rain, 0, 1)
    R = _up(rain, W, H)
    img += (R * 0.6 * (0.3 + 0.7 * smooth(H * 0.9, H * 0.3, YY)))[..., None] * mix(p.haze, lin("#ffffff"), 0.3)
    img = corner_calm(img, p)
    return finish(img, p, 5)


def palm(img, p, x, base, ht, lean, seed, col=None):
    """Palm silhouette: a curved, tapering trunk and drooping fronds."""
    rng = np.random.default_rng(seed)
    col = p.layer(0.02) * 0.9 if col is None else col
    N = 30
    pts_l, pts_r = [], []
    tx, ty = x, base
    for i in range(N + 1):
        t = i / N
        cx = x + lean * ht * t ** 1.6
        cy = base - ht * t
        w = ht * (0.022 - 0.010 * t)
        pts_l.append((cx - w, cy))
        pts_r.append((cx + w, cy))
        tx, ty = cx, cy
    paint_poly(img, pts_l + pts_r[::-1], col)
    for k in range(rng.integers(8, 11)):
        a = rng.uniform(-math.pi, 0) if k > 1 else (-0.2 if k == 0 else -math.pi + 0.2)
        a = -math.pi / 2 + (k / 9 - 0.5) * 3.3 + rng.uniform(-0.12, 0.12)
        L = ht * rng.uniform(0.33, 0.45)
        droop = rng.uniform(0.6, 1.1)
        spine = []
        NS = 48
        for j in range(NS + 1):
            s = j / NS
            px = tx + math.cos(a) * L * s
            py = ty + math.sin(a) * L * s + droop * L * 0.55 * s * s
            spine.append((px, py))
        # rachis
        for j in range(NS):
            (xa, ya), (xb, yb) = spine[j], spine[j + 1]
            wd = ht * 0.004 * (1 - j / NS) + 1.0
            paint_poly(img, [(xa, ya - wd), (xb, yb - wd), (xb, yb + wd), (xa, ya + wd)], col)
        # leaflets hanging from both sides, longest mid-frond
        for j in range(2, NS, 2):
            px, py = spine[j]
            s_ = j / NS
            dx, dy = spine[j + 1][0] - px, spine[j + 1][1] - py
            dn = math.hypot(dx, dy) + 1e-6
            tx_, ty_ = dx / dn, dy / dn
            Ll = ht * 0.085 * math.sin(math.pi * min(1, s_ * 1.05)) ** 0.6 * rng.uniform(0.85, 1.1)
            for sgn in (-1, 1):
                ex, ey = -ty_ * sgn, tx_ * sgn
                lx_, ly_ = ex * 0.75 + tx_ * 0.55, ey * 0.75 + ty_ * 0.55 + 0.45
                ln_ = math.hypot(lx_, ly_)
                qx, qy = px + lx_ / ln_ * Ll, py + ly_ / ln_ * Ll
                lw = ht * 0.0035 + 0.8
                paint_poly(img, [(px - tx_ * lw * 2, py - ty_ * lw * 2), (px + tx_ * lw * 2, py + ty_ * lw * 2),
                                 (qx, qy)], col)
    return img


def scene_tropical_bay(t):
    over = {"dawn": {"sun": (0.30, 0.52), "water": "#3a5a72", "haze": "#d8b0a8", "far": "#7a7a92"},
            "day": {"sun": (0.28, 0.16), "water": "#2a7a86", "haze": "#a8ccd8", "far": "#5a8a9a",
                    "sky": [(0.0, "#2a5c92"), (0.25, "#4a86b8"), (0.45, "#86b8d6"), (0.60, "#c4dee6")]},
            "dusk": {"sun": (0.34, 0.54), "water": "#3a2a4a"},
            "night": {"sun": (0.34, 0.22), "water": "#081824"}}[t]
    p = P(t, **over)
    wl = int(H * 0.58)
    img = sky(p, wl)
    if t == "night":
        img = stars(img, p, 51, wl, count=1600)
        img = light_disc(img, p, moon=True)
    else:
        img = light_disc(img, p)
    img = cloud_layer(img, p, 52, int(H * 0.12), int(H * 0.46), kind="stratus", cover=0.5,
                      alpha=0.6 if t != "night" else 0.3)
    # distant islands: soft volcanic humps
    S = 300
    zn = np.geomspace(1.0, 3.0, S).astype(F32)
    u = XS[None, :] / W
    v = ((zn - 1) / 2.0)[:, None]
    E = np.zeros((S, W), F32)
    for (mu, mv, A, ru, rv) in [(0.58, 0.7, 380, 0.11, 0.25), (0.68, 0.45, 210, 0.08, 0.2), (0.50, 0.9, 200, 0.07, 0.2),
                                (0.22, 0.85, 170, 0.10, 0.2), (0.78, 0.8, 120, 0.05, 0.2)]:
        c = np.clip(1 - np.sqrt(((u - mu) / ru) ** 2 + ((v - mv) / rv) ** 2), 0, 1)
        E = np.maximum(E, A * smooth(0.0, 0.6, c) * (0.55 + 0.45 * c))
    E = E * (0.55 + 0.6 * ridged(W, S, 9, 53, 5, aspect=1.5))
    isl = mix(p.layer(0.5), lin("#2e5a3a"), 0.45 if t == "day" else 0.15)
    hfield(img, p, E, zn, wl - 3, 3, wl + 2, isl, 54, light=(p.lightx * 0.7, 0.55, -0.2), haze_far=0.6,
           haze_near=0.35, rim=0.5, zscale=1200, tex=0.4)
    img = mist(img, p, wl - 6, 20, 0.3 * p.mist, 55)
    img = water2(img, p, wl, 56, tint=0.55, ripple=0.8, breaks=0.6, glitter=0.6 if t != "day" else 0.25,
                 blur_px=4, moon=t == "night")
    # shallow-water gradient: lighter turquoise in the middle distance
    if t == "day":
        n = H - wl
        k = np.arange(n, dtype=F32)[:, None] / n
        img[wl:] = mix(img[wl:], lin("#3aa8a8"), (0.30 * smooth(0.1, 0.5, k) * smooth(1.0, 0.6, k))[..., None])
    # sandbar / beach sweep at the bottom
    gx = XS / W
    beach = (H * 0.90 - 120 * smooth(0.6, 0.0, gx) + 20 * noise1(W, 4, 57, 3)).astype(F32)
    sandc = mix(lin("#c8b090"), p.layer(0.2), 0.5) * (0.6 if t == "night" else 1.0)
    bt = int(beach.min())
    sand = sandc * 0.38 * (1 - 0.5 * smooth(beach.min(), H, YY[bt:, :1]))[..., None]
    img = paint(img, np.clip(YY[bt:, :1] - beach[None, :] + 0.5, 0, 1), sand, bt)
    # palms on the left leaning over the water
    for i, (x, b, h, lean) in enumerate([(0.06, H * 0.95, 1300, 0.30), (0.13, H * 0.93, 1050, 0.42),
                                         (0.02, H * 0.98, 900, 0.18), (0.93, H * 0.99, 820, -0.25)]):
        img = palm(img, p, W * x, b, h, lean, 60 + i)
    img = corner_calm(img, p)
    return finish(img, p, 6)


def house(img, p, x, base, w, h, roof, seed, snow=True, win=1.0, gable=True):
    rng = np.random.default_rng(seed)
    wall = mix(p.layer(0.15), lin("#5a4a44"), 0.25) * rng.uniform(0.85, 1.1)
    paint_poly(img, [(x - w / 2, base), (x - w / 2, base - h), (x + w / 2, base - h), (x + w / 2, base)], wall)
    rc = p.layer(0.10) * 0.8
    ov = w * 0.08
    paint_poly(img, [(x - w / 2 - ov, base - h), (x, base - h - roof), (x + w / 2 + ov, base - h)], rc)
    if snow:
        sc = mix(lin("#e8eef8"), p.haze, 0.35) * (0.45 if p.t == "night" else 0.9)
        th = roof * 0.22
        paint_poly(img, [(x - w / 2 - ov, base - h + 2), (x, base - h - roof - 3), (x + w / 2 + ov, base - h + 2),
                         (x + w / 2 + ov - th * 0.6, base - h + th * 0.5), (x, base - h - roof + th),
                         (x - w / 2 - ov + th * 0.6, base - h + th * 0.5)], sc)
    if win * p.windows > 0:
        wcol = lin("#ffbe78")
        for j in range(rng.integers(1, 3)):
            wx = x - w / 2 + w * rng.uniform(0.2, 0.75)
            wy = base - h * rng.uniform(0.35, 0.6)
            ww, wh = w * 0.11, h * 0.22
            paint_poly(img, [(wx, wy), (wx + ww, wy), (wx + ww, wy + wh), (wx, wy + wh)], wcol * 1.1 * p.windows)
            d = np.hypot(XX[int(wy - 200):int(wy + 200), int(wx - 200):int(wx + 200)] - wx - ww / 2,
                         YY[int(wy - 200):int(wy + 200), int(wx - 200):int(wx + 200)] - wy - wh / 2)
            img[int(wy - 200):int(wy + 200), int(wx - 200):int(wx + 200)] += (np.exp(-(d / 70) ** 2) * 0.10 * p.windows)[..., None] * wcol
    return img


def snow_ground(img, p, h, depth, seed, lit=0.5):
    """Snowy rolling ground: soft blue shadows, warm lit tops, faint sparkle-free texture."""
    top = int(max(0, h.min() - 2))
    ys = YY[top:, :1]
    m = np.clip(ys - h[None, :] + 0.5, 0, 1)
    dp = np.clip(ys - h[None, :], 0, None)
    slope = np.gradient(blur(h[None, :], 30)[0])
    lv = smooth(-0.4, 0.4, slope * p.lightx)[None, :] * np.exp(-dp / 260)
    sn_sh = mix(lin("#8a9cc4"), p.haze, 0.4)
    sn_lt = mix(lin("#f4f2f0"), p.rim, 0.3)
    k = 0.24 if p.t == "night" else 0.52
    col = mix(sn_sh, sn_lt, (0.3 + lv * lit)[..., None]) * k
    col = mix(col, p.haze, depth * 0.5)
    col = col * (1 - 0.55 * (1 - depth) * smooth(0, 420, dp))[..., None]
    col = col * (1 - 0.5 * smooth(0.15, 0.0, depth))
    return paint(img, m, col, top)


def scene_winter_village(t):
    over = {"dawn": {"sun": (0.30, 0.46)}, "day": {"sun": (0.28, 0.18), "haze": "#b4c4d8"},
            "dusk": {"sun": (0.32, 0.50)}, "night": {"sun": (0.28, 0.20)}}[t]
    p = P(t, **over)
    hz = int(H * 0.50)
    img = sky(p, hz)
    if t == "night":
        img = stars(img, p, 71, hz, count=1600)
        img = light_disc(img, p, moon=True)
    else:
        img = light_disc(img, p)
    img = cloud_layer(img, p, 72, int(H * 0.08), int(H * 0.36), kind="stratus", cover=0.5, alpha=0.6)
    # distant snowy mountains (heightfield)
    S = 400
    zn = np.geomspace(1.0, 2.5, S).astype(F32)
    u = XS[None, :] / W
    v = ((zn - 1) / 1.5)[:, None]
    E = np.zeros((S, W), F32)
    for (mu, mv, A, ru, rv) in [(0.12, 0.6, 700, 0.12, 0.4), (0.30, 0.8, 900, 0.14, 0.4), (0.50, 0.6, 600, 0.11, 0.4),
                                (0.72, 0.7, 450, 0.13, 0.4), (0.92, 0.6, 380, 0.1, 0.4)]:
        c = np.clip(1 - np.sqrt(((u - mu) / ru) ** 2 + ((v - mv) / rv) ** 2), 0, 1) ** 1.3
        E = np.maximum(E, A * c)
    E = E * (0.6 + 0.5 * ridged(W, S, 7, 731, 5, aspect=2.4))
    hfield(img, p, E, zn, hz + 40, 10, hz + 80, mix(p.layer(0.5), lin("#8a90a0"), 0.2), 732,
           light=(p.lightx * 0.7, 0.5, -0.2), snow_e=200, haze_far=0.6, haze_near=0.4, rim=0.6, zscale=2000,
           ambient=0.4)
    img = mist(img, p, hz + 10, 50, 0.4 * p.mist + 0.15, 74)
    # forested hills behind the village
    gx = XS / W
    h2 = (hz + 90 - 110 * (0.5 + 0.5 * noise1(W, 3, 75, 4))).astype(F32)
    img = snow_ground(img, p, h2, 0.45, 75)
    img = trees(img, p, h2, 0.45, 76, density=1.4, hmin=50, hmax=110,
                gaps=np.clip(0.9 - smooth(0.42, 0.6, gx) * smooth(0.75, 0.6, gx), 0, 1), lit=0.3, rim=0.2, tex=0.05)
    img = mist(img, p, h2.mean() + 40, 40, 0.25 * p.mist + 0.1, 77)
    # village on a gentle rise
    h3 = (H * 0.66 - 190 * np.exp(-((gx - 0.36) / 0.20) ** 2) + 15 * noise1(W, 5, 78, 3)).astype(F32)
    img = snow_ground(img, p, h3, 0.2, 78)
    vg = np.clip(smooth(0.05, 0.14, gx) * smooth(0.72, 0.64, gx) * (0.35 + 0.65 * (noise1(W, 14, 83, 2) > 0.1)), 0, 1)
    img = trees(img, p, (h3 + 10).astype(F32), 0.22, 84, density=0.9, hmin=110, hmax=220, gaps=vg * 0.8, lit=0.25,
                rim=0.2, tex=0.04, fill=False)
    # church with spire (focal point)
    cx = W * 0.38
    cb = h3[int(cx)] + 20
    img = house(img, p, cx + 120, cb, 300, 190, 120, 79, win=0.6)
    tw = 70
    tc = mix(p.layer(0.15), lin("#5a4e4a"), 0.25)
    paint_poly(img, [(cx - tw, cb), (cx - tw, cb - 360), (cx + tw, cb - 360), (cx + tw, cb)], tc * 1.05)
    paint_poly(img, [(cx - tw - 8, cb - 360), (cx, cb - 680), (cx + tw + 8, cb - 360)], p.layer(0.1) * 0.8)
    paint_poly(img, [(cx - 3, cb - 680), (cx + 3, cb - 680), (cx + 3, cb - 740), (cx - 3, cb - 740)], p.layer(0.1))
    paint_poly(img, [(cx - 18, cb - 718), (cx + 18, cb - 718), (cx + 18, cb - 712), (cx - 18, cb - 712)], p.layer(0.1))
    if p.windows > 0:
        wcol = lin("#ffbe78")
        paint_poly(img, [(cx - 18, cb - 300), (cx + 18, cb - 300), (cx + 18, cb - 250), (cx, cb - 320),
                         (cx - 18, cb - 250)][:3] + [(cx + 18, cb - 250), (cx - 18, cb - 250)], wcol * p.windows)
    sc = mix(lin("#e8eef8"), p.haze, 0.35) * (0.45 if t == "night" else 0.9)
    paint_poly(img, [(cx - tw - 8, cb - 360), (cx, cb - 680), (cx - tw * 0.2, cb - 560)], sc * 0.9, 0.6)
    for i, (xx_, w_, h_, r_) in enumerate([(0.22, 220, 150, 110), (0.28, 180, 130, 100), (0.50, 240, 160, 120),
                                           (0.57, 200, 140, 100), (0.16, 160, 120, 90), (0.63, 170, 120, 90)]):
        img = house(img, p, W * xx_, h3[int(W * xx_)] + 30 + (i % 2) * 20, w_, h_, r_, 80 + i)
    # snow-laden firs framing the edges
    gf = np.maximum(smooth(0.12, 0.0, gx), smooth(0.80, 0.98, gx))
    fg = (H * 0.84 - 120 * gf).astype(F32)
    img = snow_ground(img, p, (H * 0.82 + 40 * noise1(W, 3, 81, 3) - 60 * smooth(0.5, 1.0, gx)).astype(F32), 0.05, 81)
    img = trees(img, p, fg, 0.05, 82, density=1.0, hmin=300, hmax=650, gaps=np.clip(gf * 2, 0, 1), lit=0.3, rim=0.3,
                tex=0.05, fill=False)
    img = corner_calm(img, p)
    return finish(img, p, 7)


def scene_autumn_valley(t):
    over = {"dawn": {"sun": (0.32, 0.44)}, "day": {"sun": (0.26, 0.17), "haze": "#c4c8c8"},
            "dusk": {"sun": (0.30, 0.48)}, "night": {"sun": (0.28, 0.20)}}[t]
    p = P(t, **over)
    hz = int(H * 0.52)
    img = sky(p, hz)
    if t == "night":
        img = stars(img, p, 91, hz, count=1500)
        img = light_disc(img, p, moon=True)
    else:
        img = light_disc(img, p)
    img = cloud_layer(img, p, 92, int(H * 0.10), int(H * 0.36), kind="stratus", cover=0.5, alpha=0.6)
    # rolling hills in a heightfield with a winding river carved through the valley floor
    S = 800
    zn = np.geomspace(1.0, 22.0, S).astype(F32)
    zc = zn[:, None]
    u = XS[None, :] / W
    xw = (u - 0.5) * zc
    rx = 0.25 * np.sin(np.log(zc) * 2.6 + 0.6) * zc ** 0.5 + 0.15 * zc ** 0.6 * np.sin(np.log(zc) * 5.1)
    dr = np.abs(xw - rx) / (0.08 * zc ** 0.75)
    hillsE = (220 + 700 * smooth(0.5, 3.0, np.abs(xw - rx) / zc ** 0.6)) * (0.5 + 0.7 * noise2(W, S, 4, 93, 4, aspect=4))
    E = hillsE * smooth(0.6, 2.5, dr) + 5200 * smooth(7, 22, zc) ** 1.5 * (0.45 + 0.55 * noise2(W, S, 3, 94, 4, aspect=4))
    E = E * smooth(0.0, 1.5, dr)
    E = np.clip(E, 0, None)
    crowns = ridged(W, S, 300, 104, 2, aspect=6, sharp=0.6)
    E = E + 35 * crowns * smooth(120, 260, E) / (zc ** 0.3)
    river = smooth(0.9, 0.6, dr)
    # canopy: mottled orange/red/gold clumps, fields in the valley floor
    cn = noise2(W, S, 120, 95, 3, aspect=4)
    cn2 = noise2(W, S, 30, 96, 3, aspect=4)
    pal = [lin("#b8501c"), lin("#d88a2a"), lin("#8a2a1a"), lin("#c8a040"), lin("#5a5a2a")]
    tt = np.clip(cn2 * 0.5 + 0.5, 0, 1)[..., None]
    canopy = mix(mix(pal[2], pal[0], smooth(0.0, 0.45, tt)), pal[1], smooth(0.45, 0.9, tt))
    canopy = mix(canopy, pal[3], smooth(0.3, 0.8, cn)[..., None] * 0.35) * (0.85 + 0.25 * cn)[..., None]
    field = mix(lin("#8a8040"), lin("#6a7a3a"), 0.5)
    base = mix(field, canopy, smooth(40, 140, E + 60 * cn)[..., None])
    k = {"day": 1.0, "dawn": 0.85, "dusk": 0.8, "night": 0.22}[t]
    base = mix(base * k, p.layer(0.4), 0.25 if t != "night" else 0.6)
    Lz = {"dawn": 0.3, "dusk": 0.3, "day": -0.3, "night": -0.2}[t]
    Ly = {"dawn": 0.35, "dusk": 0.35, "day": 0.65, "night": 0.6}[t]

    def tex(b, E_, sl, lam):
        bump = noise2(W, S, 260, 97, 2, aspect=4)
        return b * (1 + 0.25 * bump * smooth(80, 200, E_))[..., None]

    info = hfield(img, p, E.astype(F32), zn, hz - 10, 10 + (H - hz) * 1.0, H, base, 98,
                  light=(p.lightx * 0.8, Ly, Lz), haze_far=0.6, haze_near=0.0, rim=0.0, zscale=80, tex=0.3,
                  extra=tex, ambient=0.34 if t != "night" else 0.5)
    # paint the river: sky-coloured water where the visible ground is river
    idc, top = info["idx"], info["top"]
    xg = np.broadcast_to(np.arange(W)[None, :], idc.shape)
    rv = river[idc, xg] * (~info["sky"])
    skyc = mix(p.sky_stops[-1][1], p.sky_stops[1][1], 0.4) * (0.75 if t != "night" else 0.6)
    skyc = skyc * (1 - 0.6 * smooth(H * 0.6, H, YY[top:H, :1]))[..., None]
    rows = YY[top:H, :1]
    shim = 1 + 0.15 * _up(noise2(W // 4, (H - top) // 4 + 2, 40, 99, 2, aspect=6), W, H - top)
    img[top:] = mix(img[top:], skyc * shim[..., None], (rv * 0.8)[..., None])
    img = mist(img, p, hz + 20, 40, 0.35 * p.mist + 0.1, 100)
    img = mist(img, p, hz + 160, 60, 0.20 * p.mist, 101)
    gx = XS / W
    fgh = (H * 0.80 + 120 * smooth(0.0, 0.7, gx) + 30 * noise1(W, 3, 105, 3) + 160 * smooth(0.75, 1.0, gx)).astype(F32)
    img = hills(img, p, fgh, 0.04, lit_amt=0.1, fog=0.0)
    img = trees(img, p, fgh, 0.05, 106, density=1.2, hmin=120, hmax=260, gaps=np.clip(smooth(0.55, 0.0, gx), 0, 1),
                kinds=[("round", 1.0)], cols=[mix(c, p.layer(0.05), 0.55) * (0.25 if t == "night" else 0.75)
                                              for c in (lin("#8a3216"), lin("#9a5018"), lin("#6a2412"))],
                lit=0.25, rim=0.2, tex=0.12, fill=False)
    img = corner_calm(img, p)
    return finish(img, p, 8)


# ----------------------------------------------------------------------------- blue hour (living)

BH = {
    # sky stops (y fraction, sRGB), horizon glow, ridge colours far -> near, valley mist, stars, rim
    "dawn": dict(sky=[(0.0, "#070c1e"), (0.22, "#10203f"), (0.40, "#24406e"), (0.505, "#40608c"),
                      (0.565, "#7a88a6")],
                 glow="#d8aa94", glow_k=0.55, glow2="#9aa8c4",
                 ridges=["#4a6890", "#2e4c7a", "#1a3460", "#0c1c38", "#04070f"],
                 mist="#8a9ab8", mist_k=0.42, stars=0.10, rim="#c8b4b0", rim_k=0.18),
    "day": dict(sky=[(0.0, "#1a2c4a"), (0.22, "#2a4468"), (0.40, "#46648a"), (0.50, "#6c84a4"),
                     (0.565, "#8a9cb4")],
                glow="#c4ccd6", glow_k=0.35, glow2="#a8b8cc",
                ridges=["#647e9e", "#46607f", "#2e4664", "#192a42", "#080d18"],
                mist="#9aacc2", mist_k=0.45, stars=0.0, rim="#d4dce6", rim_k=0.10),
    "dusk": dict(sky=[(0.0, "#03050f"), (0.20, "#060f27"), (0.38, "#0f2048"), (0.47, "#1c3a6a"),
                      (0.525, "#2c5286"), (0.565, "#4c6e9a")],
                 glow="#a8a8b2", glow_k=0.42, glow2="#5a7aa4",
                 ridges=["#3c5c88", "#24426e", "#132a52", "#091530", "#030509"],
                 mist="#5a7aa8", mist_k=0.36, stars=0.55, rim="#8aa4cc", rim_k=0.12),
    "night": dict(sky=[(0.0, "#020309"), (0.22, "#040a1a"), (0.40, "#08142e"), (0.50, "#0e1e3e"),
                       (0.56, "#18294a")],
                  glow="#4a5670", glow_k=0.18, glow2="#22385e",
                  ridges=["#1c2e4e", "#122240", "#0a162e", "#050b1a", "#020306"],
                  mist="#22365a", mist_k=0.30, stars=1.0, rim="#7890bc", rim_k=0.30),
}


def _srgb_lin(hexstr):
    return lin(hexstr)


def scene_blue_hour_living(t):
    d = BH[t]
    p = P(t, sun=(0.58, 0.56), corner=0.0)
    # sky: smooth multi-stop gradient, extended below the last stop
    stops = [(a, lin(c)) for a, c in d["sky"]]
    y = (YY[:, :1] / H)
    col = np.zeros((H, 1, 3), F32) + stops[0][1]
    for (a, ca), (b, cb) in zip(stops, stops[1:]):
        k = smooth(a, b, y)
        col = np.where((y >= a)[..., None], mix(ca, cb, ((y - a) / (b - a)).clip(0, 1)[..., None] ** 1.0), col)
    col = blur(np.pad(col, ((300, 300), (0, 0), (0, 0)), mode="edge"), 1, 90)[300:-300]  # no kinks at the stops
    img = np.broadcast_to(col, (H, W, 3)).copy()
    # horizon glow: wide and soft, slightly right of centre, a tighter warm core on the skyline
    gx, gy = W * 0.58, H * 0.555
    dx = (XX - gx) / W
    dy = (YY - gy) / H
    above = np.where(dy < 0, 1.0, 0.35).astype(F32)
    wide = np.exp(-(dx * dx / 0.10 + dy * dy / 0.0035 / above))
    core = np.exp(-(dx * dx / 0.03 + dy * dy / 0.0006 / above))
    img += (wide * 0.06 * d["glow_k"])[..., None] * lin(d["glow2"])
    img += (core * 0.07 * d["glow_k"])[..., None] * lin(d["glow"])
    # very soft, large-scale variation so the sky isn't a dead gradient
    n = _up(noise2(W // 8, H // 8, 3, 901, 3, aspect=0.6), W, H)
    img *= (1 + 0.035 * n * smooth(0.6, 0.2, y))[..., None]
    # stars only where the sky is dark enough, thinning toward the horizon
    if d["stars"] > 0:
        rng = np.random.default_rng(902)
        ymax = int(H * 0.50)
        cnt = int(260 + 900 * d["stars"])
        xs, ys = rng.uniform(0, W, cnt), rng.uniform(0, ymax, cnt) ** 1.0
        keep = rng.uniform(0, 1, cnt) < smooth(ymax, ymax * 0.3, ys)
        acc = np.zeros((ymax, W), F32)
        br = (rng.pareto(2.8, cnt) * 0.05 + 0.03) * keep
        np.add.at(acc, (ys.astype(int), xs.astype(int)), br.astype(F32))
        acc = blur(acc, 1.3) * 11
        img[:ymax] += (acc * d["stars"] * 0.35)[..., None] * np.array([0.80, 0.88, 1.0], F32)
    # five rolling ridges, far -> near: crest control points traced from the original blue_hour.jpg
    crests = [
        [(0, .600), (.05, .585), (.12, .560), (.18, .530), (.27, .512), (.36, .508), (.42, .500), (.47, .522),
         (.55, .545), (.62, .540), (.70, .530), (.78, .545), (.85, .552), (1, .560)],
        [(0, .590), (.04, .592), (.11, .612), (.20, .632), (.30, .612), (.36, .606), (.43, .622), (.52, .650),
         (.62, .655), (.72, .620), (.80, .565), (.86, .545), (.93, .548), (1, .560)],
        [(0, .655), (.09, .675), (.19, .700), (.29, .712), (.37, .722), (.45, .668), (.55, .640), (.66, .625),
         (.75, .636), (.85, .630), (.93, .615), (1, .618)],
        [(0, .745), (.10, .742), (.20, .735), (.28, .728), (.38, .732), (.48, .705), (.58, .682), (.68, .688),
         (.78, .712), (.88, .758), (1, .770)],
        [(0, .790), (.10, .788), (.24, .800), (.38, .842), (.50, .856), (.62, .836), (.75, .805), (.87, .790),
         (1, .798)],
    ]
    spec = [(18, 12.0, 911), (16, 11.0, 912), (16, 10.0, 913), (14, 9.0, 914), (12, 8.0, 915)]
    u = XS / W
    mist_c = lin(d["mist"])
    rim = lin(d["rim"])
    for i, ((amp, cells, sd), cr) in enumerate(zip(spec, crests)):
        cx, cy = zip(*cr)
        h = np.interp(u, cx, cy).astype(F32) * H
        h = blur(np.pad(h, 400, mode="edge")[None, :], 70)[0][400:-400]
        h = h + amp * (W / 1920) * noise1(W, cells, sd, 4, 0.5)
        h = blur(h[None, :].astype(F32), 4)[0]
        top = int(max(0, h.min() - 4))
        ys = YY[top:, :1]
        m = np.clip(ys - h[None, :] + 0.5, 0, 1)
        dp = np.clip(ys - h[None, :], 0, None)
        c = lin(d["ridges"][i])
        far = 1 - i / 4
        # gentle aerial lift at the crest fading into the body; deeper layers settle darker
        lift = np.exp(-dp / (220 - 30 * i))
        colr = c * (0.93 + 0.12 * lift)[..., None]
        # rim: thin light line where the sky light grazes the crest (stronger toward the glow)
        side = np.exp(-((u - 0.58) / 0.45) ** 2)[None, :]
        colr = colr + (np.exp(-dp / 2.2) * d["rim_k"] * 0.12 * (0.4 + 0.6 * side) * (0.5 + 0.5 * far))[..., None] * rim
        # valley mist pooling low in each layer (shows just above the next nearer crest)
        if i < 3:
            nm = _up(noise2(W // 8, max(2, (H - top) // 8), 4, sd + 50, 4, aspect=5), W, H - top)
            mz = smooth(0, 300, dp) * (0.88 + 0.12 * nm) * d["mist_k"] * (0.55 + 0.45 * far)
            colr = mix(colr, mix(c, mist_c, 0.8), np.clip(mz, 0, 1)[..., None])
        img = paint(img, m, colr, top)
    # bottom: settle to near-black for the tiles
    img *= (1 - 0.55 * smooth(0.78, 1.0, y))[..., None]
    # light grade, grain and dither
    s = np.clip(img, 0, 1) ** (1 / 2.2)
    rng = np.random.default_rng(903)
    grain = rng.standard_normal((H // 2, W // 2), dtype=F32)
    grain = np.repeat(np.repeat(grain, 2, 0), 2, 1)
    g = grain * 0.0045
    tri = (rng.random((H, W), dtype=F32) - rng.random((H, W), dtype=F32)) / 255
    s = s + (g + tri)[..., None]
    return Image.fromarray((np.clip(s, 0, 1) * 255 + 0.5).astype(np.uint8))


SCENE_FN = {"blue_hour_living": scene_blue_hour_living, "alpine_lake": scene_alpine_lake, "lighthouse_coast": scene_lighthouse_coast,
            "desert_milky_way": scene_desert_milky_way, "misty_forest": scene_misty_forest,
            "city_rain": scene_city_rain, "tropical_bay": scene_tropical_bay, "winter_village": scene_winter_village,
            "autumn_valley": scene_autumn_valley}


def render(scene, t, out):
    t0 = _time.time()
    im = SCENE_FN[scene](t)
    for q in (92, 90, 88, 86, 84, 82, 80):
        im.save(out, "JPEG", quality=q, optimize=True, subsampling="4:2:0")
        if os.path.getsize(out) < 1.45e6:
            break
    dt = _time.time() - t0
    print(f"{scene:18s} {t:6s} {dt:5.1f}s q{q} {os.path.getsize(out) / 1e6:5.2f}MB -> {out}")


def main(argv):
    if len(argv) == 3 and argv[0] == "all" or (len(argv) == 2 and argv[0] == "all"):
        outdir = argv[1]
        os.makedirs(outdir, exist_ok=True)
        for s in SCENES:
            for t in TIMES:
                render(s, t, os.path.join(outdir, f"{s}_{t}.jpg"))
    elif len(argv) == 3 and argv[0] in SCENE_FN and argv[1] in TIMES:
        render(argv[0], argv[1], argv[2])
    else:
        print(__doc__)
        sys.exit(1)


if __name__ == "__main__":
    main(sys.argv[1:])

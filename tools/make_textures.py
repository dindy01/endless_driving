#!/usr/bin/env python3
"""Paints every texture used by the game (all original, nothing downloaded).

    python3 tools/make_textures.py            # writes engine/src/main/resources/tex/*.bin
    python3 tools/make_textures.py --preview DIR

.bin format: big-endian int width, height, levels, then a zlib stream holding every mip level as RGBA8.
Needs numpy, scipy and Pillow, and the Inter font for the sign lettering (SIL OFL).
"""
import os, struct, sys, zlib
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageFilter
from scipy import ndimage as ndi

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../engine/src/main/resources/tex")
PREVIEW = sys.argv[sys.argv.index("--preview") + 1] if "--preview" in sys.argv else None
rng = np.random.default_rng(7)


# ---------------------------------------------------------------- helpers
def norm(a, lo=0.5, hi=99.5):
    p, q = np.percentile(a, [lo, hi])
    return np.clip((a - p) / (q - p), 0, 1)


def spectral(n, beta, lo=1, hi=None, seed=0, aniso=(1, 1)):
    """Tileable noise with a 1/f^beta spectrum between wave numbers lo and hi."""
    r = np.random.default_rng(seed)
    fy = np.fft.fftfreq(n)[:, None] * n * aniso[1]
    fx = np.fft.fftfreq(n)[None, :] * n * aniso[0]
    f = np.hypot(fx, fy)
    amp = np.zeros_like(f)
    m = (f >= lo) & (f <= (hi or n))
    amp[m] = f[m] ** (-beta)
    spec = amp * np.exp(2j * np.pi * r.random((n, n)))
    a = np.real(np.fft.ifft2(spec))
    return norm(a)


def worley(n, count, seed=0):
    """Tileable F1 and F2-F1 cell noise."""
    r = np.random.default_rng(seed)
    p = r.random((count, 2)) * n
    pts = np.concatenate([p + np.array([dx, dy]) * n for dx in (-1, 0, 1) for dy in (-1, 0, 1)])
    from scipy.spatial import cKDTree
    yy, xx = np.mgrid[0:n, 0:n]
    d, _ = cKDTree(pts).query(np.stack([xx.ravel(), yy.ravel()], 1), k=2)
    return norm(d[:, 0].reshape(n, n), 0, 100), norm((d[:, 1] - d[:, 0]).reshape(n, n), 0, 99)


def mips(img, cells=None):
    """Box-filtered mip chain. With cells, alpha is rescaled per cell so cut-out coverage survives minification."""
    levels = [img]
    a = img.astype(np.float32) / 255
    h0, w0 = a.shape[:2]
    cover = [np.mean(a[y:y + h, x:x + w, 3] > 0.5) for x, y, w, h in cells] if cells else None
    while a.shape[0] > 1 or a.shape[1] > 1:
        h, w = a.shape[:2]
        a = a.reshape(max(h // 2, 1), 2 if h > 1 else 1, max(w // 2, 1), 2 if w > 1 else 1, 4)
        if cells:
            wt = a[..., 3:4] + 1e-3
            rgb = (a[..., :3] * wt).sum((1, 3)) / wt.sum((1, 3))
            a = np.concatenate([rgb, a[..., 3:4].mean((1, 3))], -1)
        else:
            a = a.mean((1, 3))
        out = a.copy()
        if cells and min(a.shape[:2]) >= 8:
            k = h0 / a.shape[0]
            for (x, y, w, h), c in zip(cells, cover):
                sl = np.s_[int(y / k):int((y + h) / k), int(x / k):int((x + w) / k), 3]
                v = np.sort(out[sl].ravel())
                t = max(v[int(np.clip((1 - c) * len(v), 0, len(v) - 1))], 0.05)
                out[sl] = np.clip(out[sl] * 0.5 / t, 0, 1)
        levels.append((np.clip(out, 0, 1) * 255 + 0.5).astype(np.uint8))
    return levels


def save(name, img, cells=None):
    img = np.asarray(img, np.uint8)
    lv = mips(img, cells)
    h, w = img.shape[:2]
    data = struct.pack(">iii", w, h, len(lv)) + zlib.compress(b"".join(l.tobytes() for l in lv), 9)
    os.makedirs(OUT, exist_ok=True)
    open(os.path.join(OUT, name + ".bin"), "wb").write(data)
    print(f"{name:8s} {w}x{h}  {len(data) / 1024:.0f} KB")
    if PREVIEW:
        os.makedirs(PREVIEW, exist_ok=True)
        rgb = img[..., :3].astype(float)
        if cells:
            a = img[..., 3:4] / 255.0
            rgb = rgb * a + np.array([120, 150, 190]) * (1 - a)
        Image.fromarray(rgb.astype(np.uint8)).save(f"{PREVIEW}/{name}.png")
        Image.fromarray(img[..., 3]).save(f"{PREVIEW}/{name}_a.png")


def pack(*ch):
    return (np.stack([np.clip(c, 0, 1) for c in ch], -1) * 255 + 0.5).astype(np.uint8)


# ---------------------------------------------------------------- foliage (R value, G hue mix, B accent mask, A cut-out)
SS = 3


class Paint:
    """Supersampled painter's-algorithm canvas for foliage channels."""

    def __init__(self, w, h, wrap=False):
        self.w, self.h, self.wrap = w, h, wrap
        self.im = Image.new("RGBA", (w * SS, h * SS), (0, 0, 0, 0))
        self.d = ImageDraw.Draw(self.im)

    def _c(self, v, hue, acc):
        return tuple(int(np.clip(c, 0, 1) * 255) for c in (v, hue, acc)) + (255,)

    def poly(self, pts, v, hue=0.5, acc=0.0):
        c = self._c(v, hue, acc)
        for ox in ((-self.w, 0, self.w) if self.wrap else (0,)):
            self.d.polygon([((x + ox) * SS, y * SS) for x, y in pts], fill=c)

    def stroke(self, p0, p1, w0, w1, v, hue=0.5, acc=0.0):
        p0 = np.array(p0, float); p1 = np.array(p1, float)
        d = p1 - p0
        n = np.array([-d[1], d[0]]) / (np.hypot(*d) + 1e-6)
        self.poly([p0 + n * w0, p1 + n * w1, p1 - n * w1, p0 - n * w0], v, hue, acc)

    def leaf(self, x, y, ang, L, W, v, hue=0.5, acc=0.0):
        ca, sa = np.cos(ang), np.sin(ang)
        t = np.array([0, .18, .42, .68, 1, .68, .42, .18])
        s = np.array([0, .75, 1, .72, 0, -.72, -1, -.75])
        self.poly([(x + ca * a * L - sa * b * W, y + sa * a * L + ca * b * W) for a, b in zip(t, s)], v, hue, acc)

    def get(self):
        a = np.asarray(self.im.resize((self.w, self.h), Image.BOX)).astype(float) / 255
        # un-premultiply the box filter, then bleed colour outwards so mips have no dark halo
        al = a[..., 3]
        big = np.asarray(self.im).astype(float) / 255
        pm = big[..., :3] * big[..., 3:4]
        pm = pm.reshape(self.h, SS, self.w, SS, 3).mean((1, 3))
        rgb = pm / np.maximum(al[..., None], 1e-3)
        mask = al < 0.05
        idx = ndi.distance_transform_edt(mask, return_distances=False, return_indices=True)
        rgb = rgb[idx[0], idx[1]]
        return np.concatenate([rgb, al[..., None]], -1)


def spruce_skirt(w, h):
    """A tileable curtain of drooping spruce boughs: dense at the top, ragged tips at the bottom."""
    p = Paint(w, h, wrap=True)
    r = np.random.default_rng(3)
    layers = [(26, 0.50, 0.15), (30, 0.68, 0.27), (26, 0.86, 0.42)]
    for li, (n, reach, val) in enumerate(layers):
        order = r.permutation(n)
        for k in order:
            x0 = (k + r.uniform(-.35, .35)) * w / n + li * 31
            L = h * reach * r.uniform(.62, 1.12)
            lean = r.uniform(-.24, .24)
            steps = 34
            px, py = x0, -6.0
            for i in range(steps):
                t = i / steps
                nx = px + lean * L / steps + np.sin(t * 5 + k) * .5
                ny = py + L / steps
                p.stroke((px, py), (nx, ny), 2.0 * (1 - t) + .6, 2.0 * (1 - t) + .5, val * .55, .15)
                # side twigs: long at the shoulder, short at the tip, sagging
                tw = w * .060 * (np.sin(min(1, t * 1.6 + .15) * np.pi * .60) * (1 - t ** 2.2) + .07) * (.75 + .25 * np.sin(i * 1.7 + k))
                for sd in (-1, 1):
                    if r.random() < .12: continue
                    ang = np.pi / 2 - sd * (.74 - .30 * t + r.uniform(-.26, .26))
                    ll = tw * r.uniform(.5, 1.3)
                    ex, ey = nx + np.cos(ang) * ll, ny + np.sin(ang) * ll * 1.15
                    v = val * (.72 + .55 * t) + r.uniform(-.05, .05)
                    m = max(3, int(ll / 2.3))
                    for q in range(m):
                        u = (q + .5) / m
                        bx, by = nx + (ex - nx) * u, ny + (ey - ny) * u + 5 * u * u
                        nl = r.uniform(5, 8.5) * (1.1 - .5 * u)
                        for s2 in (-1, 1):
                            a2 = ang + s2 * r.uniform(.45, .85)
                            vv = v + .20 * u + (.05 if s2 * sd > 0 else -.03)
                            p.stroke((bx, by), (bx + np.cos(a2) * nl, by + np.sin(a2) * nl), 1.05, .4, vv, .25 + .6 * u * (li / 2 * .6 + .4))
                px, py = nx, ny
            p.stroke((px, py), (px + lean * 6, py + 10), 1.2, .3, val * 1.3, .8)
    return p.get()


def leaf_cluster(s, seed, n, L, W, droop=0.0):
    """A loose, roughly round spray of leaves around a few twigs."""
    p = Paint(s, s)
    r = np.random.default_rng(seed)
    c = s / 2
    for k in range(9):
        a = k / 9 * 2 * np.pi + r.uniform(-.25, .25)
        R = s * r.uniform(.28, .42)
        p.stroke((c, c), (c + np.cos(a) * R, c + np.sin(a) * R), 2.6, .8, .20, .0)
    items = []
    for _ in range(n):
        a = r.uniform(0, 2 * np.pi)
        lob = 1 + .16 * np.sin(a * 3 + seed) + .1 * np.sin(a * 5 + 2 * seed)
        rad = s * .43 * np.sqrt(r.uniform(0, 1)) * lob
        items.append((r.uniform(0, 1), a, rad))
    items.sort()
    for z, a, rad in items:
        x = np.clip(c + np.cos(a) * rad, L, s - L); y = np.clip(c + np.sin(a) * rad, L, s - L)
        ang = a + r.uniform(-1.1, 1.1)
        if droop: ang = ang * (1 - droop) + np.pi / 2 * droop
        v = .34 + .50 * z + r.uniform(-.07, .07)
        k = r.uniform(.75, 1.2)
        p.leaf(x, y, ang, L * k, W * k * r.uniform(.6, 1), v, np.clip(z * .8 + r.uniform(-.2, .25), 0, 1))
    return p.get()


def grass(s, seed, blades, hmin, hmax, width, seedheads=0, flowers=0, spread=.34, curve=.24):
    p = Paint(s, s)
    r = np.random.default_rng(seed)
    order = np.sort(r.uniform(0, 1, blades))
    tops = []
    for z in order:
        x = s * (.5 + r.normal(0, spread * .5)); x = np.clip(x, s * .06, s * .94)
        H = s * r.uniform(hmin, hmax) * (1.05 - 1.1 * abs(x / s - .5))
        bend = (x / s - .5) * .7 + r.uniform(-curve, curve)
        w0 = width * r.uniform(.7, 1.2)
        n = 9
        q = [(np.clip(x + bend * H * (i / n) ** 2, 3, s - 3), s - 1 - H * (i / n) * (1 - .12 * abs(bend) * i / n)) for i in range(n + 1)]
        b = .55 + .45 * z
        for i in range(n):
            t = i / n
            p.stroke(q[i], q[i + 1], w0 * (1 - t) ** .7 + .35, w0 * max(1 - (i + 1) / n, 0) ** .7 + .3,
                     b * (.30 + .66 * t), np.clip(.15 + .7 * t + r.uniform(-.1, .1), 0, 1))
        tops.append((q[-1], bend))
    for (x, y), bend in tops[-seedheads:] if seedheads else []:
        for i in range(20):
            t = i / 19
            yy = y + t * 40 - 8; xx = x - bend * t * 14
            for sd in (-1, 1):
                p.leaf(xx, yy, -np.pi / 2 + sd * r.uniform(.25, .7), r.uniform(7, 11), 1.7, .70 + .25 * r.random(), .95)
    for (x, y), _ in tops[-flowers:] if flowers else []:
        y = max(y, 16)
        R = r.uniform(9, 14)
        for k in range(7):
            a = k / 7 * 2 * np.pi
            p.leaf(x, y, a, R, R * .3, .78 + .22 * r.random(), .8, 1)
        p.leaf(x - 3, y, 0, 6, 3, .55, 1, .55)
    return p.get()


def lupin(s, seed):
    """Lupin / fireweed spires over a leafy base."""
    base = grass(s, seed, 46, .20, .42, 3.6, spread=.42)
    p = Paint(s, s)
    r = np.random.default_rng(seed + 1)
    for k in range(9):
        x = s * (.12 + .76 * (k + r.uniform(.2, .8)) / 9); H = s * r.uniform(.55, .93); lean = r.uniform(-.09, .09)
        p.stroke((x, s - 1), (x + lean * H, s - H), 2.1, .9, .42, .5)
        n = 26
        for i in range(n):
            t = i / n
            yy = s - H + t * H * .55; xx = x + lean * (s - yy)
            ww = 3 + 11 * t ** .7 * (1 - .35 * t)
            for sd in (-1, -.4, .4, 1):
                p.leaf(xx, yy, np.pi / 2 - sd * 1.15 + r.uniform(-.2, .2), ww * r.uniform(.8, 1.15), 3.1, .62 + .38 * r.random() * (1 - t * .5), .7, 1)
    f = p.get()
    a = f[..., 3:4]
    al = a + base[..., 3:4] * (1 - a)
    rgb = (f[..., :3] * a + base[..., :3] * base[..., 3:4] * (1 - a)) / np.maximum(al, 1e-3)
    idx = ndi.distance_transform_edt(al[..., 0] < .05, return_distances=False, return_indices=True)
    return np.concatenate([rgb[idx[0], idx[1]], al], -1)


def fern(s, seed):
    p = Paint(s, s)
    r = np.random.default_rng(seed)
    for k in np.argsort(r.random(11)):
        a = np.pi / 2 + (k - 5) * .27 + r.uniform(-.08, .08)
        L = s * r.uniform(.62, .86)
        x, y, n = s / 2 + (k - 5) * 5, s - 2.0, 26
        b = r.uniform(.6, 1)
        for i in range(n):
            t = i / n
            aa = a + (a - np.pi / 2) * 1.3 * t * t
            nx, ny = x + np.cos(aa) * L / n, y - np.sin(aa) * L / n
            p.stroke((x, y), (nx, ny), 1.7, 1.2, .3, .3)
            w = L * .24 * np.sin(np.pi * min(1, t * .86 + .1)) ** .8
            for sd in (-1, 1):
                p.leaf(nx, ny, -aa + sd * 1.15, w, 3.6, b * (.42 + .5 * t), .3 + .6 * t)
            x, y = nx, ny
    return p.get()


def make_foliage():
    W, H = 2048, 1024
    a = np.zeros((H, W, 4))
    a[0:512, 0:1024] = spruce_skirt(1024, 512)
    a[0:512, 1024:1536] = leaf_cluster(512, 5, 1050, 25, 9.5)
    a[0:512, 1536:2048] = leaf_cluster(512, 9, 1300, 18, 7, droop=.35)
    a[512:, 0:512] = grass(512, 11, 120, .45, .95, 3.4)
    a[512:, 512:1024] = grass(512, 12, 74, .5, .97, 2.4, seedheads=20)
    a[512:, 1024:1536] = lupin(512, 13)
    a[512:, 1536:2048] = fern(512, 14)
    cells = [(0, 0, 1024, 512), (1024, 0, 512, 512), (1536, 0, 512, 512)] + [(i * 512, 512, 512, 512) for i in range(4)]
    save("foliage", pack(*np.moveaxis(a, -1, 0)), cells)


# ---------------------------------------------------------------- tiling surfaces
def make_ground():
    n = 512
    # grass: thousands of short overlapping blades seen from above
    p = Image.new("L", (n * 2, n * 2), 70); d = ImageDraw.Draw(p)
    r = np.random.default_rng(20)
    clump = spectral(n * 2, 1.4, 3, 40, 21)
    for z in np.linspace(0, 1, 26000):
        x, y = r.random(2) * n * 2
        a = r.normal(0, 1.0) + np.pi / 2 + clump[int(y) % (2 * n), int(x) % (2 * n)] * 3
        L = r.uniform(12, 30)
        c = int(50 + 130 * z * (0.55 + .6 * clump[int(y) % (2 * n), int(x) % (2 * n)]) + r.uniform(-14, 14))
        for ox in (-2 * n, 0, 2 * n):
            for oy in (-2 * n, 0, 2 * n):
                if -40 < x + ox < 2 * n + 40 and -40 < y + oy < 2 * n + 40:
                    d.line([x + ox, y + oy, x + ox + np.cos(a) * L, y + oy + np.sin(a) * L], fill=max(0, min(255, c)), width=2)
    g = norm(np.asarray(p.resize((n, n), Image.BOX)).astype(float))
    # gravel: cells of several sizes
    f1, e1 = worley(n, 2600, 30); f2, e2 = worley(n, 900, 31)
    tone = spectral(n, .3, 20, 256, 32)
    gravel = norm(.55 * np.minimum(e1 * 1.8, 1) + .35 * np.minimum(e2 * 1.5, 1) + .55 * tone)
    # rock: ridged fbm with strata
    rock = np.zeros((n, n)); amp = 1
    for i, (lo, hi) in enumerate([(2, 6), (5, 14), (12, 36), (30, 90)]):
        rock += amp * (1 - np.abs(spectral(n, .8, lo, hi, 40 + i, aniso=(1, .55)) * 2 - 1)); amp *= .6
    macro = spectral(n, 1.7, 1, 60, 50)
    save("ground", pack(g, gravel, norm(rock), macro))


def make_road():
    n = 512
    f, e = worley(n, 9000, 60)
    tone = spectral(n, 0, 60, 256, 61)
    agg = norm(.55 * np.minimum(e * 2, 1) + .8 * tone + .25 * spectral(n, .2, 90, 256, 62))
    blotch = spectral(n, 1.5, 1, 24, 63)
    # meandering cracks: thin level sets of warped noise, broken up
    a = spectral(n, 2.3, 2, 60, 64); b = spectral(n, 1.6, 2, 20, 65)
    gx, gy = np.gradient(a)
    crack = np.exp(-(np.abs(a - .5) / (np.hypot(gx, gy) + 1e-4) / .8) ** 2) * np.clip((b - .62) * 8, 0, 1)
    puddle = spectral(n, 1.9, 1, 18, 66)
    save("road", pack(agg, blotch, ndi.gaussian_filter(crack, .6, mode="wrap") * 1.3, puddle))


def make_noise():
    n = 256
    base = spectral(n, 1.55, 1, 90, 70)
    det = spectral(n, .9, 5, 128, 71)
    f, _ = worley(n, 60, 72)
    billow = norm(.6 * (1 - f) + .5 * base + .25 * det)
    save("noise", pack(base, det, billow, np.random.default_rng(73).random((n, n))))


def make_water():
    n = 256
    r = np.random.default_rng(80)
    y, x = np.mgrid[0:n, 0:n] / n * 2 * np.pi
    h = np.zeros((n, n))
    for _ in range(70):
        kx, ky = int(r.normal(0, 5)), int(np.sign(r.random() - .5) * r.integers(1, 17))
        k = np.hypot(kx, ky)
        ph = r.uniform(0, 6.28)
        w = np.sin(kx * x + ky * y + ph + .8 * np.sin(x * r.integers(1, 3) + y + ph))
        h += (1 - np.abs(w)) * k ** -1.15
    gy = np.roll(h, -1, 0) - np.roll(h, 1, 0); gx = np.roll(h, -1, 1) - np.roll(h, 1, 1)
    s = 2.2 * np.std(np.concatenate([gx, gy]))
    save("water", pack(gx / s * .25 + .5, gy / s * .25 + .5, norm(h), spectral(n, 1.2, 2, 40, 81)))


# ---------------------------------------------------------------- sprites: 4 x 2 cells of 128 (premultiplied-free, white, alpha shape)
def make_fx():
    n = 128
    y, x = (np.mgrid[0:n, 0:n] + .5) / n * 2 - 1
    r = np.hypot(x, y); th = np.arctan2(y, x)
    cells = []
    glow = np.clip(1 - r, 0, 1) ** 2.2 * .55 + np.exp(-(r / .10) ** 2) * .75
    cells.append(glow * np.clip((1 - r) * 6, 0, 1))
    for sd in (90, 91):                                            # smoke puffs
        nn = np.tile(spectral(n, 1.6, 1, 40, sd), (1, 1))
        d = r + (nn - .5) * .75
        cells.append(np.clip(1 - d / .78, 0, 1) ** 1.2 * (.65 + .5 * nn) * np.clip((1 - r) * 5, 0, 1))
    sp = np.exp(-(np.abs(y) / .05) ** 1.2) * np.clip(1 - np.abs(x), 0, 1) ** 2 + np.exp(-(np.abs(x) / .05) ** 1.2) * np.clip(1 - np.abs(y), 0, 1) ** 2
    cells.append(np.clip(sp + np.exp(-(r / .14) ** 2), 0, 1))      # sparkle
    cells.append(np.exp(-((r - .78) / .05) ** 2))                   # ring
    streak = np.exp(-(x / .16) ** 2) * np.clip(1 - np.abs(y), 0, 1) ** 1.1
    cells.append(streak)                                            # vertical streak
    cells.append(np.clip((1 - r) * n / 3, 0, 1))                    # hard disc
    sh = np.clip(1 - np.maximum(np.abs(x), np.abs(y)) ** 1, 0, 1)
    bx = np.clip((.98 - np.abs(x)) / .42, 0, 1); by = np.clip((.98 - np.abs(y)) / .24, 0, 1)
    cells.append((bx * bx * (3 - 2 * bx)) * (by * by * (3 - 2 * by)))  # soft box (contact shadow)
    img = np.zeros((2 * n, 4 * n))
    for i, c in enumerate(cells):
        img[i // 4 * n:(i // 4 + 1) * n, i % 4 * n:(i % 4 + 1) * n] = np.clip(c, 0, 1)
    w = np.ones_like(img)
    save("fx", pack(w, w, w, img))


# ---------------------------------------------------------------- signs, plates, liveries (sRGB colour)
def font(sz, name="Bold"):
    return ImageFont.truetype(f"/usr/share/fonts/opentype/inter/Inter-{name}.otf", sz)


def make_decals():
    S = 2
    W, H = 1024, 1024
    im = Image.new("RGB", (W * S, H * S), (120, 120, 120)); d = ImageDraw.Draw(im)

    def rr(x, y, w, h, fill, rad=0, outline=None, ow=0):
        d.rounded_rectangle([x * S, y * S, (x + w) * S - 1, (y + h) * S - 1], rad * S, fill=fill, outline=outline, width=ow * S)

    def tx(x, y, t, sz, fill, name="Bold", anchor="lm"):
        d.text((x * S, y * S), t, fill=fill, font=font(sz * S, name), anchor=anchor)

    def arrow(x, y, s, ang, fill):
        c, sn = np.cos(ang), np.sin(ang)
        pts = [(-.12, .5), (.12, .5), (.12, -.05), (.36, .2), (.36, -.1), (0, -.5), (-.36, -.1), (-.36, .2), (-.12, -.05)]
        d.polygon([((x + (c * a - sn * b) * s) * S, (y + (sn * a + c * b) * s) * S) for a, b in pts], fill=fill)

    G, B, WH = (14, 98, 66), (22, 74, 142), (240, 243, 240)
    # gantry panels 512x192 (0,0) (512,0)
    rr(0, 0, 512, 192, G); rr(5, 5, 502, 182, G, 12, WH, 4)
    tx(30, 56, "Aurdal", 50, WH); tx(30, 126, "Lakeside", 50, WH); tx(410, 56, "12", 50, WH, anchor="rm"); tx(410, 126, "38", 50, WH, anchor="rm"); arrow(458, 92, 74, 0, WH)
    rr(512, 0, 512, 192, G); rr(517, 5, 502, 182, G, 12, WH, 4)
    rr(538, 28, 76, 50, (176, 40, 34), 7, WH, 3); tx(576, 54, "E 7", 30, WH, anchor="mm")
    tx(632, 54, "Norvik", 50, WH); tx(542, 126, "Fjellheim", 50, WH); tx(928, 126, "64", 50, WH, anchor="rm"); arrow(968, 92, 74, 0, WH)
    # roadside panels 256x192 (0,192..)
    rr(0, 192, 256, 192, B); rr(4, 196, 248, 184, B, 10, WH, 4); tx(22, 244, "Scenic", 38, WH); tx(22, 290, "Route", 38, WH)
    d.polygon([(v[0] * S, v[1] * S) for v in [(130, 366), (172, 300), (194, 330), (212, 308), (244, 366)]], fill=WH)
    rr(256, 192, 256, 192, B); rr(260, 196, 248, 184, B, 10, WH, 4); tx(384, 270, "P", 96, WH, anchor="mm"); tx(384, 346, "500 m", 34, WH, anchor="mm")
    # speed limit / warning discs 192x192 (512,192) (704,192)
    rr(512, 192, 192, 192, (150, 150, 150))
    d.ellipse([514 * S, 194 * S, 702 * S, 382 * S], fill=(196, 28, 30)); d.ellipse([540 * S, 220 * S, 676 * S, 356 * S], fill=(246, 246, 242)); tx(608, 289, "110", 62, (18, 18, 20), anchor="mm")
    rr(704, 192, 192, 192, (244, 178, 20)); rr(709, 197, 182, 182, (244, 178, 20), 10, (20, 20, 20), 6)
    d.line([(800 * S, 352 * S), (800 * S, 300 * S), (836 * S, 262 * S), (836 * S, 240 * S)], fill=(20, 20, 20), width=16 * S, joint="curve")
    d.polygon([(806 * S, 246 * S), (866 * S, 246 * S), (836 * S, 208 * S)], fill=(20, 20, 20))
    # number plates 128x32 at (896,192..)
    for i, t in enumerate(["DRV 071", "KL 48213", "NF 90377", "VH 26551", "ED 10946", "BT 73408"]):
        y = 192 + i * 32
        rr(896, y, 128, 32, (238, 238, 232), 3, (40, 40, 44), 1); rr(898, y + 2, 12, 28, (28, 66, 150)); tx(967, y + 17, t, 21, (24, 24, 28), "SemiBold", "mm")
    # chevron board 256x128 (0,384); hazard stripes (256,384) 256x128
    rr(0, 384, 256, 128, (20, 20, 22))
    for k in range(3):
        x = 22 + k * 78
        d.polygon([((x + a) * S, (384 + b) * S) for a, b in [(0, 12), (30, 12), (66, 64), (30, 116), (0, 116), (36, 64)]], fill=(250, 190, 30))
    rr(256, 384, 256, 128, (240, 240, 236))
    for k in range(-2, 6):
        d.polygon([(np.clip(256 + k * 64 + a, 256, 512) * S, (384 + b) * S) for a, b in [(0, 128), (32, 128), (96, 64), (64, 64)]], fill=(206, 36, 28))
        d.polygon([(np.clip(256 + k * 64 + a, 256, 512) * S, (384 + b) * S) for a, b in [(0, 0), (32, 0), (96, 64), (64, 64)]], fill=(206, 36, 28))
    # trailer liveries 512x192 at (512,384) and (512,576)
    rr(512, 384, 512, 192, (232, 234, 232)); d.polygon([(x * S, y * S) for x, y in [(512, 534), (760, 490), (1024, 516), (1024, 576), (512, 576)]], fill=(20, 104, 140))
    d.polygon([(x * S, y * S) for x, y in [(512, 520), (760, 476), (1024, 502), (1024, 516), (760, 490), (512, 534)]], fill=(236, 150, 40)); tx(548, 432, "NORDFRAKT", 62, (18, 60, 84), "Black")
    rr(512, 576, 512, 192, (196, 60, 40)); rr(512, 730, 512, 14, (244, 236, 220)); tx(768, 660, "Fjell & Fisk", 74, (248, 240, 224), "ExtraBold", "mm")
    # billboards 512x256 at (0,512), (0,768); 512x256 at (512,768)
    y0 = 512
    for i in range(256):
        t = i / 255; d.rectangle([0, (y0 + i) * S, 512 * S, (y0 + i + 1) * S], fill=(int(250 - 30 * t), int(150 + 50 * t), int(80 + 60 * t)))
    d.ellipse([330 * S, 560 * S, 450 * S, 680 * S], fill=(255, 236, 190))
    d.polygon([(x * S, y * S) for x, y in [(0, 768), (0, 690), (110, 620), (190, 690), (290, 640), (400, 710), (512, 660), (512, 768)]], fill=(60, 50, 84)); tx(28, 566, "Drive slower.", 40, (60, 34, 40), "ExtraBold"); tx(28, 610, "See more.", 40, (60, 34, 40), "ExtraBold")
    rr(0, 768, 512, 256, (24, 60, 70)); tx(36, 850, "KAFFE", 92, (246, 222, 180), "Black"); tx(40, 930, "next exit  ·  open late", 34, (240, 200, 150), "SemiBold"); d.ellipse([400 * S, 800 * S, 480 * S, 880 * S], fill=(230, 120, 60)); d.ellipse([420 * S, 820 * S, 460 * S, 860 * S], fill=(24, 60, 70))
    rr(512, 768, 512, 256, (236, 232, 222)); rr(512, 768, 170, 256, (206, 58, 44)); tx(597, 896, "72", 100, (250, 244, 232), "Black", "mm"); tx(704, 860, "Radio Fjord", 50, (40, 40, 48), "ExtraBold"); tx(704, 920, "music for long roads", 28, (90, 90, 98), "Medium")
    im = im.resize((W, H), Image.LANCZOS)
    a = np.asarray(im)
    save("decals", np.concatenate([a, np.full((H, W, 1), 255, np.uint8)], -1))


if __name__ == "__main__":
    make_foliage(); make_ground(); make_road(); make_noise(); make_water(); make_fx(); make_decals()

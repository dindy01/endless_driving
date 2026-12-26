#!/usr/bin/env python3
"""Grows an 8 km, seamlessly tiling mountain range by simulated erosion (stream-power law + hillslope diffusion).

    python3 tools/make_mountains.py [--preview FILE.png]

Writes engine/src/main/resources/tex/mountain.bin   (1024^2: R,G = normal x,z  B = gully/ridge  A = height)
   and engine/src/main/resources/tex/mountain_h.bin (512^2 big-endian u16 heights, zlib; full range = PEAK metres)
Needs numpy, scipy, numba and Pillow.
"""
import os, struct, sys, zlib
import numpy as np
from numba import njit
from scipy import ndimage as ndi
from PIL import Image

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../engine/src/main/resources/tex")
SIZE = 8192.0


def spectral(n, beta, lo, hi, seed):
    r = np.random.default_rng(seed)
    fy = np.fft.fftfreq(n)[:, None] * n; fx = np.fft.fftfreq(n)[None, :] * n
    f = np.hypot(fx, fy); amp = np.zeros_like(f); m = (f >= lo) & (f <= hi); amp[m] = f[m] ** -beta
    a = np.real(np.fft.ifft2(amp * np.exp(2j * np.pi * r.random((n, n)))))
    return (a - a.mean()) / a.std()


@njit(cache=True)
def erode(h, up, base, cell, dt, k, m, kd, talus, steps):
    n = h.shape[0]; N = n * n
    dx = np.array([-1, 0, 1, -1, 1, -1, 0, 1]); dy = np.array([-1, -1, -1, 0, 0, 1, 1, 1])
    rec = np.empty(N, np.int64); dist = np.empty(N); area = np.empty(N)
    for it in range(steps):
        z = h.ravel()
        # steepest-descent receivers
        for i in range(N):
            y = i // n; x = i % n; best = 0.0; r = i; d = cell
            for q in range(8):
                j = ((y + dy[q]) % n) * n + (x + dx[q]) % n
                l = cell * (1.41421356 if dx[q] != 0 and dy[q] != 0 else 1.0)
                s = (z[i] - z[j]) / l
                if s > best: best = s; r = j; d = l
            rec[i] = r; dist[i] = d
        order = np.argsort(z)
        area[:] = cell * cell
        for a in range(N - 1, -1, -1):
            i = order[a]
            if rec[i] != i: area[rec[i]] += area[i]
        # implicit incision from the outlets upwards (n = 1)
        for a in range(N):
            i = order[a]
            if base.flat[i]:
                continue
            z[i] += up.flat[i] * dt
            r = rec[i]
            if r != i:
                f = k * dt * area[i] ** m / dist[i]
                z[i] = (z[i] + f * z[r]) / (1 + f)
                lim = z[r] + talus * dist[i]
                if z[i] > lim: z[i] = lim + (z[i] - lim) * 0.6
            else:
                z[i] += 0.02           # slowly fills pits
        # soil creep
        g = z.reshape(n, n); o = g.copy()
        for y in range(n):
            for x in range(n):
                g[y, x] += kd * (o[(y + 1) % n, x] + o[y - 1, x] + o[y, (x + 1) % n] + o[y, x - 1] - 4 * o[y, x])
        h = g
    return h


def up2(a):
    n = a.shape[0]
    p = np.pad(a, 4, mode="wrap")
    return ndi.zoom(p, 2, order=3, mode="nearest", grid_mode=True)[8:8 + 2 * n, 8:8 + 2 * n]


def grow():
    n = 256
    broad = spectral(n, 1.7, 2, 9, 11)
    h = 30 + 12 * spectral(n, 1.6, 2, 60, 12)
    talus = 1.35
    for lvl, steps in ((0, 220), (1, 110), (2, 36)):
        cell = SIZE / n
        r = spectral(n, 1.7, 2, 9, 11) if lvl == 0 else up2(broad)
        broad = r
        s = np.clip(r * .5 + .62, 0, 1.7)
        base = s < 0.16
        up = 1.0 * s
        h = erode(h + spectral(n, .9, 10, n / 2, 20 + lvl) * [6, 2.4, 1.3][lvl], up, base, cell, 2.4, 0.011, 0.48, [.03, .03, .035][lvl], talus, steps)
        if lvl < 2: h = up2(h); n *= 2
    return h


h = grow()
h -= h.min(); peak = h.max()
n = h.shape[0]; cell = SIZE / n
# fine rock relief, only where it is steep
gy, gx = [(np.roll(h, -1, a) - np.roll(h, 1, a)) / (2 * cell) for a in (0, 1)]
sl = np.hypot(gx, gy)
ridge = np.abs(spectral(n, 1.1, 24, 300, 31)); fine = spectral(n, .75, 40, 512, 32)
h2 = h + np.clip(sl - .35, 0, 1) * (fine * 5.0 - ridge * 7.0)
gy, gx = [(np.roll(h2, -1, a) - np.roll(h2, 1, a)) / (2 * cell) for a in (0, 1)]
l = 1 / np.sqrt(gx * gx + gy * gy + 1)
curv = ndi.gaussian_filter(h2, 1.2, mode="wrap") - ndi.gaussian_filter(h2, 7, mode="wrap")
curv = np.clip(curv / (curv.std() * 5) + .5, 0, 1)
img = np.stack([-gx * l * .5 + .5, -gy * l * .5 + .5, curv, h / peak], -1)
img = (np.clip(img, 0, 1) * 255 + .5).astype(np.uint8)
print("peak %.0f m, mean %.0f m, mean slope %.2f, 95%% slope %.2f" % (peak, h.mean(), sl.mean(), np.percentile(sl, 95)))
levels, a = [img], img.astype(np.float32)
while a.shape[0] > 1:
    a = a.reshape(a.shape[0] // 2, 2, a.shape[1] // 2, 2, 4).mean((1, 3)); levels.append((a + .5).astype(np.uint8))
with open(f"{OUT}/mountain.bin", "wb") as f:
    f.write(struct.pack(">iii", n, n, len(levels))); f.write(zlib.compress(b"".join(x.tobytes() for x in levels), 9))
half = h.reshape(n // 2, 2, n // 2, 2).mean((1, 3))
# predict from the left neighbour: compresses far better
q = np.round(half / peak * 65535).astype(np.int64)
d = np.diff(q, axis=1, prepend=0).astype(np.int64) & 0xffff
hi, lo = (d >> 8).astype(np.uint8), (d & 255).astype(np.uint8)
with open(f"{OUT}/mountain_h.bin", "wb") as f:
    f.write(struct.pack(">if", n // 2, float(peak))); f.write(zlib.compress(hi.tobytes() + lo.tobytes(), 9))
if "--preview" in sys.argv:
    L = np.clip(-gx * l * .6 - gy * l * .4 + l * .5, 0, 1)
    s = (np.clip(L * .85 + .1, 0, 1) * 255).astype(np.uint8)
    Image.fromarray(np.hstack([s, img[..., 3], img[..., 2]])).resize((1536, 512)).save(sys.argv[sys.argv.index("--preview") + 1])

package com.endlessdrive.engine

import com.endlessdrive.core.Rng
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Plants, drawn instanced from the foliage atlas. Same vertex layout as [Mesh]; here colour means
 * r = occlusion, g = wind sway, b = bark (solid, uses the instance's accent colour).
 * Each tree kind has a full model, a reduced one and a camera-facing impostor baked from the full model.
 */
internal class Flora {
    val mesh = Mesh(24000, 40000)
    val first = IntArray(COUNT)
    val count = IntArray(COUNT)
    private val m get() = mesh
    private val r = Rng(41)

    init {
        def(SPRUCE) { spruce(11.5f, 2.25f, 18, 8, 2, 1.95f) }; def(SPRUCE + LOD1) { spruce(11.5f, 2.3f, 11, 6, 1, 2.0f) }
        def(FIR) { spruce(9.0f, 2.35f, 15, 8, 2, 1.95f) }; def(FIR + LOD1) { spruce(9.0f, 2.4f, 9, 6, 1, 2.0f) }
        def(BIRCH) { broadleaf(9.5f, 150, 1.30f, true, 5) }; def(BIRCH + LOD1) { broadleaf(9.5f, 48, 2.0f, true, 5) }
        def(MAPLE) { broadleaf(7.6f, 170, 1.45f, false, 6) }; def(MAPLE + LOD1) { broadleaf(7.6f, 54, 2.3f, false, 6) }
        for (k in 0 until TREES) def(k + IMPOSTOR) { impostor(k) }
        def(BUSH) { bush() }
        def(GRASS) { tuft(0, 512, 0.95f, 0.62f, 3) }
        def(TALL_GRASS) { tuft(512, 512, 1.0f, 0.95f, 2) }
        def(FLOWERS) { tuft(1024, 512, 1.05f, 0.92f, 2) }
        def(FERN) { tuft(1536, 512, 1.25f, 0.75f, 3) }
    }

    private fun def(id: Int, f: () -> Unit) {
        first[id] = m.ni; m.identity(); m.color(1f, 0f, 0f, 1f); f(); count[id] = m.ni - first[id]
    }

    private fun trunk(h: Float, r0: Float, bendX: Float, bendZ: Float, sides: Int, segs: Int) {
        val base = m.nv
        for (j in 0..segs) {
            val t = j.toFloat() / segs
            val rr = r0 * (1f - 0.93f * t) * (if (j == 0) 1.35f else 1f)
            m.color(0.55f + 0.35f * t, 0.10f * t * t, 1f, 1f)
            for (k in 0..sides) {
                val a = k * 6.2831855f / sides; val c = cos(a); val s = sin(a)
                m.vert(bendX * t * t + c * rr, h * t - (if (j == 0) 0.5f else 0f), bendZ * t * t + s * rr, c, 0f, s, k.toFloat() / sides, t * h * 0.3f)
            }
        }
        val w = sides + 1
        for (j in 0 until segs) for (k in 0 until sides) {
            val a = base + j * w + k
            m.index(a + 1, a, a + w); m.index(a + 1, a + w, a + w + 1)
        }
    }

    /**
     * Whorls of drooping boughs. Every bough is its own bent, ragged-edged fan with its own length, droop and
     * roll, so the outline is irregular and daylight shows between the tiers.
     */
    private fun spruce(h: Float, radius: Float, tiers: Int, sides: Int, rings: Int, wide: Float) {
        trunk(h * 0.985f, h * 0.0150f, 0f, 0f, 6, 3)
        val y0 = h * 0.10f
        for (i in 0 until tiers) {
            val t = i / (tiers - 0.3f)
            val prof = (1f - t) * (0.66f + 0.34f * (1f - t))
            val n = maxOf(4, (sides * (0.62f + 0.38f * (1f - t)) + 0.5f).toInt())
            val phase = r.range(0f, 6.28f)
            val yTop = y0 + (h * 1.005f - y0) * (t + 0.55f / tiers)
            for (k in 0 until n) {
                val a = phase + (k + r.range(-0.22f, 0.22f)) * 6.2831855f / n
                val len = radius * (prof + 0.050f) * r.range(0.78f, 1.16f)
                val half = 3.1415927f / n * wide                               // half opening angle
                val droop = len * r.range(0.42f, 0.72f) + h * 0.018f
                val roll = r.range(-0.20f, 0.20f)
                val yy = yTop + r.range(-0.03f, 0.03f) * h * (1f - t * 0.6f) + len * 0.22f
                val span = 0.24f; val u0 = r.range(0f, 1f - span); val mirror = r.chance(0.5f)
                val lift = r.range(0.90f, 1.05f)
                val base = m.nv
                for (g in 0..rings) {
                    val q = g.toFloat() / rings
                    for (e in -1..1) {
                        val b = a + e * half; val c = cos(b); val s = sin(b)
                        val rad = len * (0.02f + 0.98f * q) * (if (e == 0) 1f else 0.93f)
                        // boughs leave the trunk almost level, then bend down; the edges hang lower than the spine
                        val y = yy - droop * (0.30f * q + 0.70f * q * q) - (if (e == 0) 0f else 0.10f * len * q) + e * roll * rad * half
                        m.color((0.26f + 0.74f * q) * (0.66f + 0.34f * t) * lift, 0.10f * t + 0.10f * q, 0f, 1f)
                        val ny = 0.62f; val nl = 1f / sqrt(1f + ny * ny)
                        val uu = u0 + span * (if (mirror) 0.5f - e * 0.5f else 0.5f + e * 0.5f)
                        m.vert(c * rad, y, s * rad, c * nl, ny * nl, s * nl, (uu * 1022f + 1f) / 2048f, (q * 505f + 4f) / 1024f)
                    }
                }
                for (g in 0 until rings) for (e in 0..1) {
                    val o = base + g * 3 + e
                    m.index(o, o + 4, o + 3); m.index(o, o + 1, o + 4)
                }
            }
        }
    }

    /** Trunk, a few limbs and a crown of leaf-cluster cards spread over overlapping lobes. */
    private fun broadleaf(h: Float, cards: Int, size: Float, tall: Boolean, seed: Int) {
        r.setSeed(seed * 991L)
        val bx = r.range(-0.5f, 0.5f); val bz = r.range(-0.5f, 0.5f)
        trunk(h * 0.86f, h * (if (tall) 0.013f else 0.024f), bx, bz, 6, 4)
        val lobes = if (tall) 9 else 11
        val lx = FloatArray(lobes); val ly = FloatArray(lobes); val lz = FloatArray(lobes); val lr = FloatArray(lobes)
        for (k in 0 until lobes) {
            // an egg-shaped crown: wide just below the middle, closed at the top, clear of the ground
            val a = k * 2.4f + r.range(-0.4f, 0.4f)
            val t = k / (lobes - 1f)
            val spread = (if (tall) 0.95f else 1.75f) * sqrt((1f - (1.75f * t - 0.62f) * (1.75f * t - 0.62f)).coerceAtLeast(0.02f)) * r.range(0.85f, 1.12f)
            lx[k] = bx * 0.7f + cos(a) * spread; lz[k] = bz * 0.7f + sin(a) * spread
            ly[k] = h * (if (tall) 0.40f + 0.47f * t else 0.44f + 0.38f * t)
            lr[k] = (if (tall) 1.30f - 0.50f * t else 1.60f - 0.55f * t) * r.range(0.9f, 1.12f)
            // the limb that carries it
            limb(bx * 0.5f, ly[k] - h * 0.16f, bz * 0.5f, lx[k], ly[k], lz[k], h * 0.0055f)
        }
        val ccy = h * (if (tall) 0.64f else 0.60f)
        for (i in 0 until cards) {
            val k = i % lobes
            // even spread on each lobe's shell
            val u = r.range(-0.75f, 1f); val a = i * 2.3999632f + r.range(-0.3f, 0.3f)
            val s = sqrt(1f - u * u * 0.98f); val rad = lr[k] * r.range(0.72f, 1f)
            val dx = cos(a) * s; val dy = u; val dz = sin(a) * s
            val x = lx[k] + dx * rad; val y = ly[k] + dy * rad * 0.85f; val z = lz[k] + dz * rad
            card(x, y, z, dx + r.range(-0.7f, 0.7f), dy * 0.6f + r.range(-0.5f, 0.6f), dz + r.range(-0.7f, 0.7f), size * r.range(0.8f, 1.15f), if (tall) 1536 else 1024, 0, bx * 0.6f, ccy, bz * 0.6f, h, lx[k], ly[k], lz[k], lr[k])
        }
    }

    private fun limb(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, w: Float) {
        m.color(0.55f, 0.1f, 1f, 1f)
        for (p in 0..1) {
            val ax = if (p == 0) w else 0f; val az = if (p == 0) 0f else w; val b = m.nv
            m.vert(x0 - ax, y0, z0 - az, 0f, 0.5f, 0.8f, 0.1f, 0.1f); m.vert(x0 + ax, y0, z0 + az, 0f, 0.5f, 0.8f, 0.2f, 0.1f)
            m.vert(x1 + ax * 0.3f, y1, z1 + az * 0.3f, 0f, 0.5f, 0.8f, 0.2f, 0.4f); m.vert(x1 - ax * 0.3f, y1, z1 - az * 0.3f, 0f, 0.5f, 0.8f, 0.1f, 0.4f)
            m.index(b, b + 1, b + 2); m.index(b, b + 2, b + 3)
        }
    }

    private fun card(x: Float, y: Float, z: Float, fx: Float, fy: Float, fz: Float, size: Float, px: Int, py: Int, cx: Float, cy: Float, cz: Float, h: Float,
                     lx: Float = cx, ly: Float = cy, lz: Float = cz, lr: Float = 0f) {
        var l = 1f / sqrt(fx * fx + fy * fy + fz * fz + 1e-6f)
        val nx = fx * l; val ny = fy * l; val nz = fz * l
        // tangent frame with a random spin
        var ux = -nz; var uz = nx; l = 1f / sqrt(ux * ux + uz * uz + 1e-6f); ux *= l; uz *= l
        val spin = r.range(0f, 6.28f); val c = cos(spin) * size * 0.5f; val s = sin(spin) * size * 0.5f
        val ax = ux * c + (ny * uz) * s; val ay = (nz * ux - nx * uz) * s; val az = uz * c + (-ny * ux) * s
        val bx = -ux * s + (ny * uz) * c; val by = (nz * ux - nx * uz) * c; val bz = -uz * s + (-ny * ux) * c
        val base = m.nv
        for (q in 0 until 4) {
            val i = if (q == 1 || q == 2) 1f else -1f; val j = if (q >= 2) 1f else -1f
            val qx = x + ax * i + bx * j; val qy = y + ay * i + by * j; val qz = z + az * i + bz * j
            // normals fan out from the crown centre: the whole crown shades as one soft volume
            var ox = qx - cx; var oy = (qy - cy) * 0.9f + 0.7f; var oz = qz - cz
            val ol = sqrt(ox * ox + oy * oy + oz * oz); ox /= ol; oy /= ol; oz /= ol
            val depth = (ol / (h * 0.30f)).coerceIn(0f, 1f)
            var shade = (0.46f + 0.54f * depth) * (0.76f + 0.24f * (qy / h))
            if (lr > 0f) {
                // each lobe is a volume of its own: lit on its crown, dark underneath and where it meets its neighbours
                var ex = qx - lx; var ey = qy - ly + 0.25f; var ez = qz - lz
                val el = sqrt(ex * ex + ey * ey + ez * ez) + 1e-4f; ex /= el; ey /= el; ez /= el
                shade *= (0.74f + 0.34f * ey).coerceIn(0.50f, 1f) * (0.55f + 0.45f * (el / (lr * 1.25f)).coerceIn(0f, 1f)) * 1.12f
                ox = ox * 0.38f + ex * 0.62f; oy = oy * 0.38f + ey * 0.62f; oz = oz * 0.38f + ez * 0.62f
                val nl = 1f / sqrt(ox * ox + oy * oy + oz * oz + 1e-6f); ox *= nl; oy *= nl; oz *= nl
            }
            m.color(shade.coerceAtMost(1f), 0.25f + 0.55f * qy / h * depth, 0f, 1f)
            m.vert(qx, qy, qz, ox, oy, oz, (px + 2 + (i * 0.5f + 0.5f) * 508f) / 2048f, (py + 2 + (0.5f - j * 0.5f) * 508f) / 1024f)
        }
        m.index(base, base + 1, base + 2); m.index(base, base + 2, base + 3)
    }

    private fun bush() {
        r.setSeed(77)
        for (i in 0 until 16) {
            val a = i * 2.4f; val d = r.range(0.1f, 0.75f)
            card(cos(a) * d, r.range(0.25f, 0.85f), sin(a) * d, cos(a), r.range(-0.1f, 0.6f), sin(a), r.range(0.8f, 1.15f), 1024, 0, 0f, 0.2f, 0f, 1.5f)
        }
    }

    /** Crossed upright quads. */
    private fun tuft(px: Int, py: Int, w: Float, h: Float, planes: Int) {
        for (p in 0 until planes) {
            val a = p * 3.1415927f / planes; val c = cos(a) * w * 0.5f; val s = sin(a) * w * 0.5f
            val base = m.nv
            for (q in 0 until 4) {
                val i = if (q == 1 || q == 2) 1f else -1f; val top = q >= 2
                m.color(if (top) 1f else 0.55f, if (top) 1f else 0f, 0f, 1f)
                m.vert(c * i, if (top) h else -0.03f, s * i, 0f, 1f, 0f, (px + 2 + (i * 0.5f + 0.5f) * 508f) / 2048f, (py + (if (top) 3f else 511f)) / 1024f)
            }
            m.index(base, base + 1, base + 2); m.index(base, base + 2, base + 3)
        }
    }

    /** Unit card in the impostor atlas; the vertex shader turns it to face the camera. */
    private fun impostor(k: Int) {
        val base = m.nv
        val w = IMP_W[k] * 0.5f; val h = IMP_H[k]
        for (q in 0 until 4) {
            val i = if (q == 1 || q == 2) 1f else -1f; val top = q >= 2
            m.color(1f, if (top) 0.12f else 0f, 0f, 1f)
            // normal.x carries the horizontal position for rounded shading
            m.vert(w * i, if (top) h else -0.4f, 0f, i, 0f, 1f, (k + 0.5f + i * 0.49f) / TREES, if (top) 0.995f else 0.005f)
        }
        m.index(base, base + 1, base + 2); m.index(base, base + 2, base + 3)
    }

    companion object {
        const val SPRUCE = 0; const val FIR = 1; const val BIRCH = 2; const val MAPLE = 3
        const val TREES = 4
        const val LOD1 = 4
        const val IMPOSTOR = 8
        const val BUSH = 12; const val GRASS = 13; const val TALL_GRASS = 14; const val FLOWERS = 15; const val FERN = 16
        const val COUNT = 17
        /** World size covered by each impostor cell (half a metre below ground is included in the height). */
        val IMP_W = floatArrayOf(6.2f, 6.6f, 6.4f, 8.6f)
        val IMP_H = floatArrayOf(12.6f, 10.2f, 10.8f, 9.4f)
    }
}

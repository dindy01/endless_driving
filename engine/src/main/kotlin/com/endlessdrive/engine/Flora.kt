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
        def(SPRUCE) { spruce(11.5f, 2.35f, 13, 9, 2) }; def(SPRUCE + LOD1) { spruce(11.5f, 2.35f, 7, 6, 1) }
        def(FIR) { spruce(9.0f, 2.5f, 10, 9, 2) }; def(FIR + LOD1) { spruce(9.0f, 2.5f, 6, 6, 1) }
        def(BIRCH) { broadleaf(9.5f, 74, 1.55f, true, 5) }; def(BIRCH + LOD1) { broadleaf(9.5f, 26, 2.5f, true, 5) }
        def(MAPLE) { broadleaf(7.6f, 84, 1.7f, false, 6) }; def(MAPLE + LOD1) { broadleaf(7.6f, 28, 2.8f, false, 6) }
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
            val rr = r0 * (1f - 0.88f * t) * (if (j == 0) 1.35f else 1f)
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

    /** Tiers of drooping boughs: each is a ragged-edged skirt around the trunk, tilted and jittered. */
    private fun spruce(h: Float, radius: Float, tiers: Int, sides: Int, rings: Int) {
        trunk(h * 0.97f, h * 0.0155f, 0f, 0f, 6, 3)
        val y0 = h * 0.07f
        for (i in 0 until tiers) {
            val t = i.toFloat() / tiers
            // convex lower part, slender tip
            val prof = (1f - t) * (0.62f + 0.38f * (1f - t)) / 1f * (1f + 0.10f * sin(i * 2.4f))
            val rr = radius * (prof + 0.045f)
            val drop = rr * 0.62f + h * 0.052f
            val yTop = y0 + (h - y0) * (t * 1.0f + 0.9f / tiers * 0.5f) + drop * 0.62f
            val yy = if (yTop > h) h else yTop
            val phase = r.range(0f, 6.28f); val shift = r.nextInt(sides)
            val tiltA = r.range(0f, 6.28f); val tilt = 0.07f * rr
            val base = m.nv
            val jr = FloatArray(sides + 1) { r.range(0.84f, 1.14f) }; jr[sides] = jr[0]
            val jy = FloatArray(sides + 1) { r.range(-0.16f, 0.12f) * rr }; jy[sides] = jy[0]
            for (g in 0..rings) {
                val q = g.toFloat() / rings
                for (k in 0..sides) {
                    val a = phase + k * 6.2831855f / sides; val c = cos(a); val s = sin(a)
                    val rad = rr * (0.03f + 0.97f * q) * (1f + (jr[k] - 1f) * q)
                    val y = yy - drop * (0.42f * q + 0.58f * q * q) + q * jy[k] + q * tilt * cos(a - tiltA)
                    val shadeIn = 0.30f + 0.70f * q
                    m.color(shadeIn * (0.62f + 0.38f * t), 0.12f * t + 0.10f * q, 0f, 1f)
                    val l = 1f / sqrt(1f + 0.55f * 0.55f)
                    // the skirt texture tiles once around; start on a random side so tiers differ
                    val u = (k + shift).let { if (it > sides) it - sides else it }.toFloat() / sides
                    val uu = if (k < sides && k + shift == sides) 1f else u
                    m.vert(c * rad, y, s * rad, c * l, 0.55f * l, s * l, (uu * 1022f + 1f) / 2048f, (q * 505f + 4f) / 1024f)
                }
            }
            val w = sides + 1
            for (g in 0 until rings) for (k in 0 until sides) {
                val a = base + g * w + k
                val wrap = k + shift == sides   // the column whose left edge is u = 1 must restart at u = 0
                if (wrap) {
                    // duplicate the left edge with u = 0
                    val n0 = dup(a); val n1 = dup(a + w)
                    m.index(n0, a + w + 1, n1); m.index(n0, a + 1, a + w + 1)
                } else { m.index(a, a + w + 1, a + w); m.index(a, a + 1, a + w + 1) }
            }
        }
    }

    private fun dup(k: Int): Int {
        val o = k * Mesh.STRIDE; val v = m.v
        val c = v[o + 8]
        m.color((c and 255) / 255f, (c shr 8 and 255) / 255f, 0f, 1f)
        return m.vert(f(v[o]), f(v[o + 1]), f(v[o + 2]), f(v[o + 3]), f(v[o + 4]), f(v[o + 5]), 1f / 2048f, f(v[o + 7]))
    }
    private fun f(b: Int) = Float.fromBits(b)

    /** Trunk, a few limbs and a crown of leaf-cluster cards spread over overlapping lobes. */
    private fun broadleaf(h: Float, cards: Int, size: Float, tall: Boolean, seed: Int) {
        r.setSeed(seed * 991L)
        val bx = r.range(-0.5f, 0.5f); val bz = r.range(-0.5f, 0.5f)
        trunk(h * 0.86f, h * (if (tall) 0.013f else 0.024f), bx, bz, 6, 4)
        val lobes = 7
        val lx = FloatArray(lobes); val ly = FloatArray(lobes); val lz = FloatArray(lobes); val lr = FloatArray(lobes)
        for (k in 0 until lobes) {
            val a = k * 2.4f + r.range(-0.4f, 0.4f)
            val t = k / (lobes - 1f)
            val spread = (if (tall) 0.95f else 1.75f) * sin(0.5f + 2.3f * t).coerceAtLeast(0.15f)
            lx[k] = bx * 0.7f + cos(a) * spread; lz[k] = bz * 0.7f + sin(a) * spread
            ly[k] = h * (if (tall) 0.38f + 0.50f * t else 0.42f + 0.38f * t)
            lr[k] = (if (tall) 1.45f - 0.45f * t else 1.95f - 0.55f * t)
        }
        val ccy = h * (if (tall) 0.64f else 0.60f)
        for (i in 0 until cards) {
            val k = i % lobes
            // even spread on each lobe's shell
            val u = r.range(-0.75f, 1f); val a = i * 2.3999632f + r.range(-0.3f, 0.3f)
            val s = sqrt(1f - u * u * 0.98f); val rad = lr[k] * r.range(0.72f, 1f)
            val dx = cos(a) * s; val dy = u; val dz = sin(a) * s
            val x = lx[k] + dx * rad; val y = ly[k] + dy * rad * 0.85f; val z = lz[k] + dz * rad
            card(x, y, z, dx + r.range(-0.7f, 0.7f), dy * 0.6f + r.range(-0.5f, 0.6f), dz + r.range(-0.7f, 0.7f), size * r.range(0.8f, 1.15f), if (tall) 1536 else 1024, 0, bx * 0.6f, ccy, bz * 0.6f, h)
        }
    }

    private fun card(x: Float, y: Float, z: Float, fx: Float, fy: Float, fz: Float, size: Float, px: Int, py: Int, cx: Float, cy: Float, cz: Float, h: Float) {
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
            m.color((0.34f + 0.66f * depth) * (0.70f + 0.30f * (qy / h)), 0.25f + 0.55f * qy / h * depth, 0f, 1f)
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

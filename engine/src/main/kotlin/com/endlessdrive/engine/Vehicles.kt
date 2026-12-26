package com.endlessdrive.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural vehicles. Bodies are lofted from cross-sections (so they have real curvature, tumblehome
 * and wheel arches), glasshouses from rounded outlines with pillars, everything smooth-shaded with creases.
 * Model space: +y up, -z forward, origin on the ground at the vehicle's centre.
 */
internal class Vehicles(private val m: Mesh) {

    /** Piecewise-cubic curve through (z, value) pairs. */
    private class Curve(private vararg val p: Float) {
        fun at(z: Float): Float {
            val n = p.size / 2
            if (z <= p[0]) return p[1]
            if (z >= p[(n - 1) * 2]) return p[n * 2 - 1]
            var i = 0
            while (z > p[(i + 1) * 2]) i++
            val z0 = p[i * 2]; val z1 = p[i * 2 + 2]; val a = p[i * 2 + 1]; val b = p[i * 2 + 3]
            val h = z1 - z0; val d = (b - a) / h
            // monotone tangents: no overshoot, so panels never ripple
            val dl = if (i > 0) (a - p[i * 2 - 1]) / (z0 - p[i * 2 - 2]) else d
            val dr = if (i < n - 2) (p[i * 2 + 5] - b) / (p[i * 2 + 4] - z1) else d
            val ta = if (dl * d <= 0f) 0f else 2f * dl * d / (dl + d)
            val tb = if (dr * d <= 0f) 0f else 2f * dr * d / (dr + d)
            val t = (z - z0) / h; val t2 = t * t; val t3 = t2 * t
            return a * (2 * t3 - 3 * t2 + 1) + ta * h * (t3 - 2 * t2 + t) + b * (3 * t2 - 2 * t3) + tb * h * (t3 - t2)
        }
    }

    private class Spec(
        val zF: Float, val zR: Float, val top: Curve, val half: Curve, val bot: Curve,
        val wheelF: Float, val wheelR: Float, val wheelRad: Float, val archGap: Float,
        val bowF: Float, val bowR: Float, val leanR: Float, val leanF: Float = 0.10f, val flare: Float = 0.022f,
        /** x factor and height fraction of the section, sill to shoulder to centreline. */
        val secX: FloatArray = SEC_X, val secT: FloatArray = SEC_T, val crown: Float = 0.035f,
    ) {
        val wMax = 0.95f
    }

    private fun ss(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    private fun warpR(s: Spec, x: Float, y: Float): Float {
        val q = x / s.wMax
        return s.bowR * (1f - q * q) - s.leanR * ss(0.45f, 1.05f, y) - 0.03f * ss(0.42f, 0.24f, y)
    }

    private fun warpF(s: Spec, x: Float, y: Float): Float {
        val q = x / s.wMax
        return -s.bowF * (1f - q * q) + s.leanF * ss(0.4f, 0.85f, y)
    }

    private fun warp(s: Spec, x: Float, y: Float, z: Float): Float =
        z + ss(s.zR - 0.75f, s.zR, z) * warpR(s, x, y) + ss(s.zF + 0.95f, s.zF, z) * warpF(s, x, y)

    private fun paint() { m.color(0xffffff, 1f); m.surface(0.86f, 0.42f) }
    private fun glass() { m.color(0x0b1014); m.surface(0.98f, 0.95f) }
    private fun trim() { m.color(0x1a1c1f); m.surface(0.35f, 0.06f) }
    private fun gloss() { m.color(0x08090b); m.surface(0.95f, 0.5f) }
    private fun chrome() { m.color(0xb9bec4); m.surface(0.85f, 0.75f) }

    private fun body(s: Spec, mat: (Float, Float, Boolean) -> Int) {
        val zs = java.util.TreeSet<Float>()
        val n = 46
        for (k in 0..n) zs.add(s.zF + (s.zR - s.zF) * k / n)
        val ar = s.wheelRad + s.archGap
        for (w in floatArrayOf(s.wheelF, s.wheelR)) for (k in 0..14) zs.add(w - ar * cos(k * PI.toFloat() / 14f) * 0.999f)
        // drop near-duplicates
        val z = ArrayList<Float>()
        for (q in zs) if (z.isEmpty() || q - z.last() > 0.012f) z.add(q)
        z[z.size - 1] = s.zR
        val np = s.secX.size
        val px = Array(z.size) { FloatArray(np) }; val py = Array(z.size) { FloatArray(np) }; val pz = Array(z.size) { FloatArray(np) }
        for (i in z.indices) {
            val c = z[i]
            val yT = s.top.at(c)
            var yB = s.bot.at(c)
            var arch = 0f
            for (w in floatArrayOf(s.wheelF, s.wheelR)) {
                val d = abs(c - w)
                if (d < ar) yB = maxOf(yB, s.wheelRad + sqrt(ar * ar - d * d) - 0.005f)
                arch = maxOf(arch, ss(ar + 0.16f, ar - 0.02f, d))
            }
            val hw = s.half.at(c)
            for (k in 0 until np) {
                val t = s.secT[k]
                val y = if (t <= 1f) yB + (yT - yB) * t else yT + s.crown * (t - 1f)
                val x = hw * s.secX[k] + if (t < 0.75f) s.flare * arch * ss(0.75f, 0.35f, t) else 0f
                px[i][k] = x; py[i][k] = y; pz[i][k] = warp(s, x, y, c)
            }
        }
        for (i in 0 until z.size - 1) for (k in 0 until np - 1) {
            if (py[i][k] >= py[i][k + 1] - 1e-4f && s.secT[k + 1] <= 1f && py[i + 1][k] >= py[i + 1][k + 1] - 1e-4f && k < np - 4) continue
            when (mat((z[i] + z[i + 1]) / 2, (s.secT[k] + s.secT[k + 1]) / 2, s.secX[k] < 0.93f && s.secT[k] >= 1f)) {
                0 -> paint(); 1 -> glass(); 2 -> trim(); else -> gloss()
            }
            // right side: seen from +x, -z is to the right
            m.quad(px[i + 1][k], py[i + 1][k], pz[i + 1][k], px[i][k], py[i][k], pz[i][k], px[i][k + 1], py[i][k + 1], pz[i][k + 1], px[i + 1][k + 1], py[i + 1][k + 1], pz[i + 1][k + 1])
            m.quad(-px[i][k], py[i][k], pz[i][k], -px[i + 1][k], py[i + 1][k], pz[i + 1][k], -px[i + 1][k + 1], py[i + 1][k + 1], pz[i + 1][k + 1], -px[i][k + 1], py[i][k + 1], pz[i][k + 1])
        }
        // end caps
        for (e in 0..1) {
            val i = if (e == 0) 0 else z.size - 1
            for (k in 0 until np - 1) {
                paint()
                val seg = 10
                for (q in 0 until seg) {
                    val f0 = -1f + 2f * q / seg; val f1 = -1f + 2f * (q + 1) / seg
                    fun zz(f: Float, a: Int): Float { val x = px[i][a] * f; return if (e == 0) s.zF + warpF(s, x, py[i][a]) else s.zR + warpR(s, x, py[i][a]) }
                    val x0 = px[i][k] * f0; val x1 = px[i][k] * f1; val x2 = px[i][k + 1] * f1; val x3 = px[i][k + 1] * f0
                    val a = py[i][k]; val b = py[i][k + 1]
                    if (e == 1) m.quad(x0, a, zz(f0, k), x1, a, zz(f1, k), x2, b, zz(f1, k + 1), x3, b, zz(f0, k + 1))
                    else m.quad(x1, a, zz(f1, k), x0, a, zz(f0, k), x3, b, zz(f0, k + 1), x2, b, zz(f1, k + 1))
                }
            }
        }
        // dark core hides the inside behind the arches
        m.color(0x050506); m.surface(0f)
        m.box(0f, (s.wheelRad + ar) * 0.5f + 0.06f, (s.zF + s.zR) / 2, 0.62f, (s.wheelRad + ar) * 0.5f - 0.10f, (s.zR - s.zF) / 2 - 0.12f, true)
    }

    /** A panel lying on the front or rear surface, pushed out by [off]; x0<x1, y0<y1. */
    private fun patch(s: Spec, rear: Boolean, x0: Float, x1: Float, y0: Float, y1: Float, off: Float, skew: Float = 0f, nx: Int = 6, edge: Boolean = true) {
        fun z(x: Float, y: Float, o: Float) = if (rear) s.zR + warpR(s, x, y) + o else s.zF + warpF(s, x, y) - o
        val ny = 2
        for (i in 0 until nx) for (j in 0 until ny) {
            fun y(k: Int) = y0 + (y1 - y0) * k / ny
            fun x(k: Int, l: Int) = x0 + (x1 - x0) * k / nx + skew * l / ny
            val a = x(i, j); val b = x(i + 1, j); val c = x(i + 1, j + 1); val d = x(i, j + 1); val u = y(j); val v = y(j + 1)
            if (rear) m.quad(a, u, z(a, u, off), b, u, z(b, u, off), c, v, z(c, v, off), d, v, z(d, v, off))
            else m.quad(b, u, z(b, u, off), a, u, z(a, u, off), d, v, z(d, v, off), c, v, z(c, v, off))
        }
        if (edge && off > 0.004f) for (i in 0 until nx) {
            val a = x0 + (x1 - x0) * i / nx; val b = x0 + (x1 - x0) * (i + 1) / nx
            if (rear) {
                m.quad(a + skew, y1, z(a + skew, y1, off), b + skew, y1, z(b + skew, y1, off), b + skew, y1, z(b + skew, y1, -0.02f), a + skew, y1, z(a + skew, y1, -0.02f))
                m.quad(b, y0, z(b, y0, off), a, y0, z(a, y0, off), a, y0, z(a, y0, -0.02f), b, y0, z(b, y0, -0.02f))
            }
        }
    }

    /** A moulded volume standing proud of the rear: [prof] = height, depth pairs from bottom to top; it melts into the body at the sides. */
    private fun shell(s: Spec, hw: Float, prof: FloatArray, lift: Float = 0f, nx: Int = 20) {
        fun x(i: Int) = hw * sin((i / (nx * 0.5f) - 1f) * 1.5707964f * 0.999f)
        fun y(x: Float, k: Int): Float { val q = x / hw; return prof[k * 2] + lift * (1f - q * q) }
        fun z(x: Float, k: Int): Float { val q = abs(x / hw); return s.zR + warpR(s, x, prof[k * 2]) + prof[k * 2 + 1] * (if (q < 0.80f) 1f else sqrt(maxOf(0f, 1f - (q - 0.80f) * (q - 0.80f) * 25f))) - 0.003f }
        for (k in 0 until prof.size / 2 - 1) for (i in 0 until nx) {
            val a = x(i); val b = x(i + 1)
            m.quad(a, y(a, k), z(a, k), b, y(b, k), z(b, k), b, y(b, k + 1), z(b, k + 1), a, y(a, k + 1), z(a, k + 1))
        }
    }

    /** The same for the nose; [half] optionally limits it to x0..x1 (one side). */
    private fun nose(s: Spec, x0: Float, x1: Float, prof: FloatArray, ends: Boolean = true, nx: Int = 20) {
        val c = (x0 + x1) / 2; val hw = (x1 - x0) / 2
        fun x(i: Int) = c + hw * sin((i / (nx * 0.5f) - 1f) * 1.5707964f * 0.999f)
        fun z(x: Float, k: Int): Float { val q = abs((x - c) / hw); return s.zF + warpF(s, x, prof[k * 2]) - prof[k * 2 + 1] * (if (!ends || q < 0.86f) 1f else sqrt(maxOf(0f, 1f - (q - 0.86f) * (q - 0.86f) * 51f))) + 0.003f }
        for (k in 0 until prof.size / 2 - 1) for (i in 0 until nx) {
            val a = x(i); val b = x(i + 1)
            m.quad(b, prof[k * 2], z(b, k), a, prof[k * 2], z(a, k), a, prof[k * 2 + 2], z(a, k + 1), b, prof[k * 2 + 2], z(b, k + 1))
        }
    }

    private fun mirrored(f: (Float) -> Unit) { f(-1f); f(1f) }

    private class Cabin(
        val yBase: (Float) -> Float, val roof: Float,
        val f0: Float, val f1: Float, val r0: Float, val r1: Float, val w0: Float, val w1: Float,
        val pillars: FloatArray, val kinds: IntArray, val bow: Float = 0.10f, val rBow: Float = 0.07f, val round: Float = 0.13f, val crown: Float = 0.045f,
        val roofGlass: Boolean = false,
    )

    /** Rounded glasshouse with pillars; [Cabin.kinds] per side segment: 0 paint, 1 glass, 2 black. */
    private fun cabin(c: Cabin) {
        val lv = floatArrayOf(-0.10f, 0f, 0.045f, 0.105f, 0.25f, 0.5f, 0.75f, 0.865f, 0.915f, 0.965f, 1f)
        val fr = floatArrayOf(0f, 0.26f, 0.52f, 0.76f, 0.93f, 1f)          // the last column is the black border of the screens
        val nf = 5; val ns = c.pillars.size - 1
        val half = nf + 1 + ns + 1 + nf + 1   // points from front centre to rear centre
        val X = Array(lv.size) { FloatArray(half) }; val Y = Array(lv.size) { FloatArray(half) }; val Z = Array(lv.size) { FloatArray(half) }
        for (l in lv.indices) {
            val t = lv[l]; val tc = t.coerceIn(0f, 1f)
            val e = tc + 0.10f * sin(tc * PI.toFloat())                          // screens are gently convex
            val zf = c.f0 + (c.f1 - c.f0) * (tc * 0.94f + 0.06f * tc * tc); val zr = c.r0 + (c.r1 - c.r0) * tc
            val w = c.w0 + (c.w1 - c.w0) * (tc * 0.55f + 0.45f * tc * tc)
            val rr = c.round
            for (k in 0 until half) {
                val x: Float; val z: Float
                if (k <= nf) { x = (w - rr * 0.55f) * fr[k]; val q = x / w; z = zf + c.bow * q * q }
                else if (k <= nf + 1 + ns) {
                    val g = c.pillars[k - nf - 1]
                    val a = zf + c.bow + rr * 0.8f; val b = zr - c.rBow - rr * 0.8f
                    z = a + (b - a) * g; x = w * (1f - 0.02f * (2 * g - 1) * (2 * g - 1))
                } else { val j = half - 1 - k; x = (w - rr * 0.55f) * fr[j]; val q = x / w; z = zr - c.rBow * q * q }
                val base = c.yBase(z)
                X[l][k] = x; Z[l][k] = z
                Y[l][k] = if (t < 0f) base - 0.05f else base + (c.roof - base) * minOf(1f, e)
            }
        }
        for (l in 0 until lv.size - 1) for (k in 0 until half - 1) {
            val glassRow = lv[l] >= 0.04f && lv[l + 1] <= 0.93f
            val kind = when {
                k < nf || k >= nf + 1 + ns + 1 -> if (glassRow) (if (k == nf - 1 || k == nf + 1 + ns + 1 || lv[l] < 0.10f || lv[l] > 0.86f) 3 else 1) else if (lv[l] < 0.04f) 2 else 0
                k == nf || k == nf + 1 + ns -> 0
                else -> { val q = c.kinds[k - nf - 1]; if (q == 0) 0 else if (glassRow) q else if (lv[l] < 0.04f) 2 else if (lv[l + 1] <= 0.97f) 3 else 0 }
            }
            when (kind) { 0 -> paint(); 1 -> glass(); 2 -> trim(); else -> gloss() }
            m.quad(X[l][k + 1], Y[l][k + 1], Z[l][k + 1], X[l][k], Y[l][k], Z[l][k], X[l + 1][k], Y[l + 1][k], Z[l + 1][k], X[l + 1][k + 1], Y[l + 1][k + 1], Z[l + 1][k + 1])
            m.quad(-X[l][k], Y[l][k], Z[l][k], -X[l][k + 1], Y[l][k + 1], Z[l][k + 1], -X[l + 1][k + 1], Y[l + 1][k + 1], Z[l + 1][k + 1], -X[l + 1][k], Y[l + 1][k], Z[l + 1][k])
        }
        // roof: shrinking rings
        val top = lv.size - 1
        val zc = (c.f1 + c.r1) / 2
        val rings = floatArrayOf(1f, 0.90f, 0.6f, 0.0f); val lift = floatArrayOf(0f, 0.5f, 0.88f, 1f)
        if (c.roofGlass) glass() else paint()
        for (r in 0 until 3) for (k in 0 until half - 1) {
            fun x(q: Int, s: Int) = X[top][q] * rings[s]
            fun z(q: Int, s: Int) = zc + (Z[top][q] - zc) * (rings[s] * 0.75f + 0.25f * rings[s] * rings[s])
            fun y(s: Int) = c.roof + c.crown * lift[s]
            fun yq(q: Int, s: Int) = if (s == 0) Y[top][q] else y(s)
            m.quad(x(k + 1, r), yq(k + 1, r), z(k + 1, r), x(k, r), yq(k, r), z(k, r), x(k, r + 1), y(r + 1), z(k, r + 1), x(k + 1, r + 1), y(r + 1), z(k + 1, r + 1))
            m.quad(-x(k, r), yq(k, r), z(k, r), -x(k + 1, r), yq(k + 1, r), z(k + 1, r), -x(k + 1, r + 1), y(r + 1), z(k + 1, r + 1), -x(k, r + 1), y(r + 1), z(k, r + 1))
        }
    }

    private fun mirrorsAt(x: Float, y: Float, z: Float, k: Float = 1f) = mirrored { d ->
        paint(); m.bevelBox(d * (x + 0.10f * k), y + 0.02f, z, 0.095f * k, 0.062f * k, 0.055f * k, 0.028f)
        trim(); m.box(d * (x - 0.01f), y - 0.05f, z, 0.05f, 0.018f, 0.03f)
        glass(); m.box(d * (x + 0.10f * k), y + 0.015f, z + 0.053f * k, 0.078f * k, 0.045f * k, 0.004f)
    }

    /** Thin dark line across the body side (door shut lines). */
    private fun shut(s: Spec, z: Float, t0: Float, t1: Float) {
        m.color(0x060708); m.surface(0.1f)
        val yB = s.bot.at(z); val yT = s.top.at(z); val hw = s.half.at(z)
        for (k in 0 until s.secX.size - 1) {
            val a = s.secT[k]; val b = s.secT[k + 1]
            if (b < t0 || a > t1 || b > 1f) continue
            val x0 = hw * s.secX[k] + 0.007f; val x1 = hw * s.secX[k + 1] + 0.007f
            val y0 = yB + (yT - yB) * a; val y1 = yB + (yT - yB) * b
            m.quad(x0, y0, z + 0.005f, x0, y0, z - 0.005f, x1, y1, z - 0.005f, x1, y1, z + 0.005f)
            m.quad(-x0, y0, z - 0.005f, -x0, y0, z + 0.005f, -x1, y1, z + 0.005f, -x1, y1, z - 0.005f)
        }
    }

    private fun handle(s: Spec, z: Float) = mirrored { d ->
        val y = s.bot.at(z) + (s.top.at(z) - s.bot.at(z)) * 0.80f
        chrome(); m.bevelBox(d * (s.half.at(z) * 0.985f + 0.004f), y, z, 0.012f, 0.012f, 0.075f, 0.006f)
    }

    private fun plate(s: Spec, y: Float, n: Int, off: Float = 0.012f) {
        m.color(0xffffff); m.surface(0.3f, 0.02f); m.decal(896, 192 + n * 32, 128, 32)
        val z = s.zR + warpR(s, 0f, y) + off
        m.quad(-0.26f, y - 0.058f, z, 0.26f, y - 0.058f, z, 0.26f, y + 0.058f, z, -0.26f, y + 0.058f, z)
        m.noDecal()
    }

    private fun shade(from: Int, dark: Float = 0.42f) = m.occlude(from) { _, y, _, ny ->
        val a = dark + (1f - dark) * ss(0.12f, 0.62f, y)
        a * (0.86f + 0.14f * ((ny + 1f) * 0.5f))
    }

    // ------------------------------------------------------------------ player: a low, wide fastback coupe

    private val coupe = Spec(
        -2.0f, 1.99f,
        Curve(-2.0f, 0.60f, -1.85f, 0.665f, -1.3f, 0.765f, -0.75f, 0.825f, 0f, 0.865f, 0.8f, 0.90f, 1.35f, 0.925f, 1.8f, 0.915f, 1.99f, 0.90f),
        Curve(-2.0f, 0.78f, -1.8f, 0.865f, -1.35f, 0.915f, -0.7f, 0.885f, 0.3f, 0.875f, 0.85f, 0.905f, 1.3f, 0.935f, 1.7f, 0.915f, 1.99f, 0.86f),
        Curve(-2.0f, 0.19f, -1.2f, 0.165f, 1.2f, 0.175f, 1.7f, 0.21f, 1.99f, 0.27f),
        -1.31f, 1.27f, 0.345f, 0.045f, 0.17f, 0.075f, 0.09f, flare = 0.034f,
    )

    fun player() {
        val v0 = m.nv
        val s = coupe
        body(s) { z, t, _ -> if (t < 0.10f && z > -1.0f && z < 0.95f) 2 else 0 }
        cabin(
            Cabin(
                { z -> s.top.at(z) - 0.02f }, 1.225f, -0.86f, -0.02f, 1.78f, 0.62f, 0.765f, 0.555f,
                floatArrayOf(0f, 0.05f, 0.25f, 0.44f, 0.475f, 0.60f, 0.72f, 0.80f, 1f), intArrayOf(0, 1, 1, 2, 1, 1, 0, 0), bow = 0.13f, rBow = 0.10f, crown = 0.03f,
            ),
        )
        mirrorsAt(0.80f, 0.93f, -0.52f)
        shut(s, -0.62f, 0.12f, 1f); shut(s, 0.60f, 0.12f, 1f); handle(s, 0.42f)
        // twin stripes, laid on hood and roof
        m.color(0xf3f1ea); m.surface(0.86f, 0.42f)
        mirrored { d ->
            for (k in 0 until 14) {
                val a = -1.98f + k * 0.08f; val b = a + 0.08f
                val x = d * 0.17f; val w = 0.085f
                fun y(z: Float) = s.top.at(z) + s.crown * 0.93f + 0.006f
                fun zz(z: Float) = warp(s, x, y(z), z)
                m.quad(x - w, y(b), zz(b), x + w, y(b), zz(b), x + w, y(a), zz(a), x - w, y(a), zz(a))
            }
            val x = d * 0.17f; val w = 0.085f
            m.quad(x - w, 1.2585f, 0.56f, x + w, 1.2585f, 0.56f, x + w, 1.2585f, 0.05f, x - w, 1.2585f, 0.05f)
        }
        // hood vents
        gloss(); mirrored { d -> m.box(d * 0.46f, s.top.at(-1.1f) + 0.028f, -1.1f, 0.13f, 0.006f, 0.10f) }
        // ---- tail: black panel, plate, diffuser, exhausts, ducktail + wing
        // the lamp panel sits deep between a moulded bumper and the ducktail
        gloss(); patch(s, true, -0.80f, 0.80f, 0.635f, 0.835f, 0.004f, nx = 12)
        m.color(0x2a0507); m.surface(0.95f, 0.22f); mirrored { d -> patch(s, true, minOf(d * 0.36f, d * 0.775f), maxOf(d * 0.36f, d * 0.775f), 0.668f, 0.806f, 0.012f, nx = 5) }
        chrome(); val bz = s.zR + warpR(s, 0f, 0.737f); m.latheZ(0f, 0.737f, floatArrayOf(bz + 0.018f, 0.040f, bz, 0.046f), 18); m.latheZ(0f, 0.737f, floatArrayOf(bz + 0.018f, 0.030f, bz + 0.018f, 0.040f), 18)
        m.color(0xd8481a); m.surface(0.9f, 0.4f); m.latheZ(0f, 0.737f, floatArrayOf(bz + 0.014f, 0f, bz + 0.016f, 0.031f), 18)
        paint()
        shell(s, 0.862f, floatArrayOf(0.392f, 0f, 0.400f, 0.036f, 0.430f, 0.056f, 0.500f, 0.064f, 0.575f, 0.060f, 0.606f, 0.046f, 0.622f, 0.022f, 0.628f, 0f))
        shell(s, 0.842f, floatArrayOf(0.832f, 0f, 0.838f, 0.020f, 0.858f, 0.044f, 0.890f, 0.066f, 0.908f, 0.070f, 0.916f, 0.056f, 0.918f, -0.05f, 0.912f, -0.24f), lift = 0.028f)
        // plate in its own recess, with a lamp hood
        gloss(); patch(s, true, -0.30f, 0.30f, 0.432f, 0.582f, 0.069f, nx = 4); plate(s, 0.503f, 0, 0.076f)
        trim(); patch(s, true, -0.31f, 0.31f, 0.578f, 0.592f, 0.084f, nx = 4)
        // diffuser: a dark tunnel with fins, flanked by the exhausts
        m.color(0x08090a); m.surface(0.2f); patch(s, true, -0.79f, 0.79f, 0.255f, 0.396f, 0.012f, nx = 12)
        trim(); shell(s, 0.80f, floatArrayOf(0.232f, 0.02f, 0.236f, 0.070f, 0.252f, 0.076f, 0.262f, 0.050f))
        for (k in -3..3) { m.color(0x16181b); m.surface(0.5f, 0.14f); val fz = s.zR + warpR(s, k * 0.10f, 0.33f); m.quad(k * 0.10f - 0.007f, 0.225f, fz + 0.085f, k * 0.10f + 0.007f, 0.225f, fz + 0.085f, k * 0.10f + 0.007f, 0.392f, fz + 0.030f, k * 0.10f - 0.007f, 0.392f, fz + 0.030f)
            for (e in intArrayOf(-1, 1)) { val x = k * 0.10f + e * 0.007f; if (e > 0) m.quad(x, 0.225f, fz + 0.085f, x, 0.225f, fz - 0.05f, x, 0.392f, fz - 0.05f, x, 0.392f, fz + 0.030f) else m.quad(x, 0.225f, fz - 0.05f, x, 0.225f, fz + 0.085f, x, 0.392f, fz + 0.030f, x, 0.392f, fz - 0.05f) } }
        mirrored { d ->
            chrome(); m.latheZ(d * 0.53f, 0.325f, floatArrayOf(2.150f, 0.066f, 2.142f, 0.070f, 1.98f, 0.070f), 20)
            m.latheZ(d * 0.53f, 0.325f, floatArrayOf(2.146f, 0.054f, 2.150f, 0.066f), 20)
            m.color(0x141414); m.surface(0.5f, 0.2f); m.latheZ(d * 0.53f, 0.325f, floatArrayOf(2.06f, 0.050f, 2.146f, 0.054f), 20)
            m.color(0x020202); m.surface(0f); m.latheZ(d * 0.53f, 0.325f, floatArrayOf(2.06f, 0f, 2.06f, 0.050f), 20)
            // reflectors and corner vents in the bumper
            m.color(0x7a0f0b); m.surface(0.9f, 0.4f); patch(s, true, d * 0.63f - 0.085f, d * 0.63f + 0.085f, 0.436f, 0.458f, 0.066f, nx = 3)
            m.color(0x050607); m.surface(0.2f); patch(s, true, d * 0.735f - 0.030f, d * 0.735f + 0.030f, 0.480f, 0.572f, 0.066f, skew = -d * 0.012f, nx = 2)
        }
        // wing on two swan-neck struts
        m.color(0x121316); m.surface(0.92f, 0.42f)
        val wingY = 1.115f
        for (k in 0 until 12) {
            val x0 = -0.80f + k * 1.6f / 12; val x1 = x0 + 1.6f / 12
            fun yy(x: Float) = wingY + 0.02f * (1 - (x / 0.8f) * (x / 0.8f))
            val f = floatArrayOf(1.62f, 0.004f, 1.66f, 0.022f, 1.76f, 0.022f, 1.90f, 0.012f)
            for (q in 0 until 3) {
                val za = f[q * 2]; val zb = f[q * 2 + 2]; val ta = f[q * 2 + 1]; val tb = f[q * 2 + 3]
                val la = (za - 1.62f) * 0.12f; val lb = (zb - 1.62f) * 0.12f
                m.quad(x0, yy(x0) + tb + lb, zb, x1, yy(x1) + tb + lb, zb, x1, yy(x1) + ta + la, za, x0, yy(x0) + ta + la, za)
                m.quad(x1, yy(x1) - tb * 0.4f + lb, zb, x0, yy(x0) - tb * 0.4f + lb, zb, x0, yy(x0) - ta * 0.4f + la, za, x1, yy(x1) - ta * 0.4f + la, za)
            }
            m.quad(x0, yy(x0) + 0.028f, 1.90f, x1, yy(x1) + 0.028f, 1.90f, x1, yy(x1) + 0.0456f, 1.90f, x0, yy(x0) + 0.0456f, 1.90f)
        }
        mirrored { d ->
            m.box(d * 0.80f, wingY + 0.02f, 1.76f, 0.012f, 0.055f, 0.17f, true)
            for (e in intArrayOf(-1, 1)) { val x = d * 0.46f + e * 0.008f; val a = 1.80f; val b = 1.68f
                if (e > 0) m.quad(x, 0.93f, a + 0.05f, x, 0.93f, b + 0.03f, x, wingY + 0.03f, b, x, wingY + 0.03f, a - 0.05f) else m.quad(x, 0.93f, b + 0.03f, x, 0.93f, a + 0.05f, x, wingY + 0.03f, a - 0.05f, x, wingY + 0.03f, b) }
            m.quad(d * 0.46f - 0.008f, 0.93f, 1.85f, d * 0.46f + 0.008f, 0.93f, 1.85f, d * 0.46f + 0.008f, wingY + 0.03f, 1.75f, d * 0.46f - 0.008f, wingY + 0.03f, 1.75f)
        }
        // ---- nose: a dark mouth with slats between moulded lips, corner ducts, slim lamps, splitter
        m.color(0x060708); m.surface(0.25f); patch(s, false, -0.80f, 0.80f, 0.222f, 0.420f, 0.006f, nx = 14)
        gloss(); for (y in floatArrayOf(0.285f, 0.325f, 0.365f)) nose(s, -0.50f, 0.50f, floatArrayOf(y - 0.005f, 0.008f, y - 0.004f, 0.022f, y + 0.004f, 0.022f, y + 0.005f, 0.008f))
        paint()
        nose(s, -0.83f, 0.83f, floatArrayOf(0.400f, 0f, 0.404f, 0.030f, 0.420f, 0.044f, 0.452f, 0.046f, 0.472f, 0.034f, 0.482f, 0f))
        gloss(); mirrored { d -> nose(s, d * 0.545f - 0.022f, d * 0.545f + 0.022f, floatArrayOf(0.226f, 0.016f, 0.300f, 0.022f, 0.405f, 0.020f), nx = 8) }   // struts beside the mouth
        gloss(); mirrored { d -> for (k in 0..2) { val x = d * (0.635f + k * 0.048f); patch(s, false, x - 0.006f, x + 0.006f, 0.245f, 0.395f, 0.018f, skew = d * 0.010f, nx = 1) } }
        trim(); nose(s, -0.84f, 0.84f, floatArrayOf(0.196f, 0.01f, 0.198f, 0.095f, 0.206f, 0.105f, 0.216f, 0.095f, 0.222f, 0.006f))
        // lamps: smoked housings, two projectors, a light blade on top
        gloss(); mirrored { d -> patch(s, false, minOf(d * 0.375f, d * 0.775f), maxOf(d * 0.375f, d * 0.775f), 0.492f, 0.592f, 0.007f, nx = 8) }
        mirrored { d ->
            for (x in floatArrayOf(0.50f, 0.64f)) {
                val z = s.zF + warpF(s, d * x, 0.53f)
                chrome(); lensRing(d * x, 0.531f, z - 0.013f, 0.024f, 0.031f)
                m.color(0xf4f8ff); m.surface(0.95f, 0.5f, 0.72f); lensRing(d * x, 0.531f, z - 0.016f, 0f, 0.0235f)
            }
            m.color(0xf4f8ff); m.surface(0.9f, 0.3f, 0.80f)
            patch(s, false, minOf(d * 0.395f, d * 0.760f), maxOf(d * 0.395f, d * 0.760f), 0.572f, 0.582f, 0.013f, nx = 7)
            patch(s, false, d * 0.753f - 0.007f, d * 0.753f + 0.007f, 0.512f, 0.572f, 0.013f, nx = 1)
        }
        // badge
        chrome(); val fz = s.zF + warpF(s, 0f, 0.535f); lensRing(0f, 0.535f, fz - 0.012f, 0.027f, 0.036f)
        m.color(0xd8481a); m.surface(0.9f, 0.4f); lensRing(0f, 0.535f, fz - 0.010f, 0f, 0.028f)
        shade(v0)
    }

    /** A flat ring (or disc) facing forward. */
    private fun lensRing(cx: Float, cy: Float, z: Float, r0: Float, r1: Float, n: Int = 18) {
        for (k in 0 until n) {
            val a = k * 6.2831855f / n; val b = (k + 1) * 6.2831855f / n
            m.quad(cx + cos(a) * r0, cy + sin(a) * r0, z, cx + cos(b) * r0, cy + sin(b) * r0, z, cx + cos(b) * r1, cy + sin(b) * r1, z, cx + cos(a) * r1, cy + sin(a) * r1, z)
        }
    }

    fun playerTail() {
        val s = coupe
        // a light signature: a hairline across the car, a bracket round each lamp and slim slats inside it
        m.color(0xff1a10); m.surface(0.7f, 0.1f, 1f)
        patch(s, true, -0.36f, 0.36f, 0.790f, 0.798f, 0.013f, nx = 8, edge = false)
        mirrored { d ->
            fun bar(a: Float, b: Float, y0: Float, y1: Float, nx: Int) = patch(s, true, minOf(d * a, d * b), maxOf(d * a, d * b), y0, y1, 0.017f, nx = nx, edge = false)
            bar(0.36f, 0.765f, 0.784f, 0.800f, 5); bar(0.751f, 0.765f, 0.690f, 0.784f, 1); bar(0.52f, 0.765f, 0.676f, 0.690f, 3)
        }
        m.color(0xc01008); m.surface(0.7f, 0.1f, 0.86f)
        mirrored { d -> for (k in 0 until 6) { val x = d * (0.715f - k * 0.034f); patch(s, true, x - 0.0085f, x + 0.0085f, 0.704f, 0.768f, 0.016f, skew = -d * 0.012f, nx = 1, edge = false) } }
    }

    // ------------------------------------------------------------------ traffic cars

    private fun rearLamps(s: Spec, xo: Float, xi: Float, y0: Float, y1: Float) = mirrored { d ->
        gloss(); val a = minOf(d * xo, d * xi) - 0.012f; val b = maxOf(d * xo, d * xi) + 0.012f
        patch(s, true, a, b, y0 - 0.012f, y1 + 0.012f, 0.008f, nx = 4)
        m.color(0x5c0a08); m.surface(0.9f, 0.35f); patch(s, true, a + 0.012f, b - 0.012f, y0, y1, 0.014f, nx = 4)
        m.color(0xe8e4da); m.surface(0.9f, 0.4f); val q = d * (xi + (xo - xi) * 0.22f)
        patch(s, true, q - 0.035f, q + 0.035f, y0 + 0.012f, y0 + (y1 - y0) * 0.42f, 0.018f, nx = 1)
    }

    private fun lampGlow(s: Spec, xo: Float, xi: Float, y0: Float, y1: Float) = mirrored { d ->
        val a = minOf(d * xo, d * xi); val b = maxOf(d * xo, d * xi); val h = y1 - y0
        m.color(0xff2012); m.surface(0.7f, 0.1f, 1f)
        patch(s, true, a, b, y1 - h * 0.36f, y1 - h * 0.12f, 0.017f, nx = 4, edge = false)
        patch(s, true, minOf(d * xo, d * (xo - 0.055f)), maxOf(d * xo, d * (xo - 0.055f)), y0, y1 - h * 0.36f, 0.017f, nx = 1, edge = false)
    }

    /** A traffic car's face: grille with bars, lamp units with a light blade, a proud bumper with intake, fog lamps and plate. */
    private fun frontEnd(s: Spec, yl: Float) {
        val g0 = yl - 0.17f; val g1 = yl - 0.015f; val b = s.bot.at(s.zF)
        trim(); patch(s, false, -0.44f, 0.44f, g0, g1, 0.006f)
        chrome(); patch(s, false, -0.45f, 0.45f, g1, g1 + 0.014f, 0.014f)
        for (k in 1..3) { val y = g0 + (g1 - g0) * k / 4f; patch(s, false, -0.42f, 0.42f, y - 0.007f, y + 0.007f, 0.011f, nx = 4) }
        // lamps: smoked housing, blade along the brow, one lens
        mirrored { d ->
            val c = d * 0.575f
            gloss(); patch(s, false, c - 0.165f, c + 0.165f, yl - 0.095f, yl + 0.035f, 0.009f, skew = d * 0.02f, nx = 4)
            m.color(0xeef4fa); m.surface(0.9f, 0.5f, 0.75f); patch(s, false, c - 0.15f, c + 0.15f, yl + 0.012f, yl + 0.027f, 0.013f, skew = d * 0.003f, nx = 4)
            m.color(0xdde6ee); m.surface(0.95f, 0.6f, 0.55f); patch(s, false, c - 0.075f - d * 0.01f, c + 0.075f - d * 0.01f, yl - 0.075f, yl - 0.012f, 0.013f, skew = d * 0.012f, nx = 2)
        }
        // bumper, standing proud
        val m0 = b + 0.05f; val m1 = g0 - 0.05f
        paint(); nose(s, -0.80f, 0.80f, floatArrayOf(m0, 0f, m0 + 0.012f, 0.045f, m0 + 0.04f, 0.060f, m1 - 0.03f, 0.055f, m1 - 0.006f, 0.035f, m1, 0f))
        trim(); patch(s, false, -0.52f, 0.52f, m0 + 0.045f, m0 + 0.045f + (m1 - m0) * 0.38f, 0.063f, skew = 0f)
        mirrored { d -> m.color(0xc9d2da); m.surface(0.9f, 0.5f, 0.2f); patch(s, false, d * 0.60f - 0.045f, d * 0.60f + 0.045f, m0 + 0.055f, m0 + 0.10f, 0.063f, nx = 2) }
        val y = m1 - 0.055f; val z = s.zF + warpF(s, 0f, y) - 0.075f
        m.color(0xffffff); m.surface(0.3f, 0.02f); m.decal(896, 192 + 32, 128, 32)
        m.quad(0.24f, y - 0.052f, z, -0.24f, y - 0.052f, z, -0.24f, y + 0.052f, z, 0.24f, y + 0.052f, z); m.noDecal()
    }

    private val sedanS = Spec(
        -2.0f, 2.0f,
        Curve(-2.0f, 0.70f, -1.85f, 0.765f, -1.2f, 0.865f, -0.8f, 0.90f, 0.4f, 0.945f, 1.2f, 0.975f, 1.75f, 0.985f, 2.0f, 0.955f),
        Curve(-2.0f, 0.76f, -1.8f, 0.855f, -1.3f, 0.895f, -0.5f, 0.895f, 0.6f, 0.90f, 1.4f, 0.90f, 1.8f, 0.87f, 2.0f, 0.82f),
        Curve(-2.0f, 0.22f, -1f, 0.19f, 1.2f, 0.19f, 2.0f, 0.27f), -1.32f, 1.30f, 0.335f, 0.05f, 0.14f, 0.07f, 0.05f,
    )

    fun sedan(tail: Boolean) {
        val s = sedanS
        if (tail) { lampGlow(s, 0.77f, 0.44f, 0.72f, 0.865f); return }
        val v0 = m.nv
        body(s) { _, t, _ -> if (t < 0.10f) 2 else 0 }
        cabin(
            Cabin(
                { z -> s.top.at(z) - 0.02f }, 1.40f, -0.98f, -0.28f, 1.55f, 0.93f, 0.80f, 0.60f,
                floatArrayOf(0f, 0.05f, 0.22f, 0.40f, 0.44f, 0.60f, 0.77f, 0.79f, 0.90f, 1f), intArrayOf(0, 1, 1, 2, 1, 1, 2, 1, 0),
            ),
        )
        mirrorsAt(0.82f, 1.01f, -0.62f)
        shut(s, -0.72f, 0.12f, 1f); shut(s, 0.27f, 0.12f, 1f); shut(s, 1.02f, 0.4f, 1f); handle(s, 0.12f); handle(s, 0.95f)
        paint(); shell(s, 0.80f, floatArrayOf(0.395f, 0f, 0.403f, 0.035f, 0.430f, 0.050f, 0.610f, 0.048f, 0.645f, 0.030f, 0.655f, 0f), nx = 14)
        rearLamps(s, 0.77f, 0.44f, 0.72f, 0.865f); gloss(); patch(s, true, -0.29f, 0.29f, 0.70f, 0.84f, 0.005f, nx = 3); plate(s, 0.77f, 1)
        trim(); patch(s, true, -0.74f, 0.74f, 0.29f, 0.40f, 0.012f, nx = 8); chrome(); patch(s, true, -0.36f, 0.36f, 0.855f, 0.868f, 0.010f)
        frontEnd(s, 0.66f)
        shade(v0)
    }

    private val hatchS = Spec(
        -1.93f, 1.90f,
        Curve(-1.93f, 0.74f, -1.75f, 0.83f, -1.2f, 0.93f, -0.8f, 0.965f, 0.4f, 1.0f, 1.3f, 1.02f, 1.90f, 1.0f),
        Curve(-1.93f, 0.74f, -1.7f, 0.855f, -1.2f, 0.89f, 0f, 0.885f, 1.2f, 0.895f, 1.65f, 0.87f, 1.90f, 0.80f),
        Curve(-1.93f, 0.23f, -1f, 0.20f, 1.2f, 0.20f, 1.90f, 0.28f), -1.24f, 1.24f, 0.33f, 0.05f, 0.16f, 0.08f, 0.02f,
    )

    fun hatch(tail: Boolean) {
        val s = hatchS
        if (tail) { lampGlow(s, 0.76f, 0.56f, 0.72f, 0.96f); return }
        val v0 = m.nv
        body(s) { _, t, _ -> if (t < 0.10f) 2 else 0 }
        cabin(
            Cabin(
                { z -> s.top.at(z) - 0.02f }, 1.47f, -1.06f, -0.36f, 1.90f, 1.52f, 0.805f, 0.635f,
                floatArrayOf(0f, 0.045f, 0.20f, 0.37f, 0.41f, 0.55f, 0.70f, 0.78f, 1f), intArrayOf(0, 1, 1, 2, 1, 1, 0, 0), rBow = 0.05f,
            ),
        )
        paint(); m.bevelBox(0f, 1.475f, 1.60f, 0.56f, 0.018f, 0.12f, 0.012f)
        mirrorsAt(0.82f, 1.07f, -0.68f)
        shut(s, -0.76f, 0.12f, 1f); shut(s, 0.30f, 0.12f, 1f); handle(s, 0.14f); handle(s, 0.92f)
        paint(); shell(s, 0.79f, floatArrayOf(0.455f, 0f, 0.463f, 0.036f, 0.490f, 0.052f, 0.655f, 0.049f, 0.690f, 0.031f, 0.700f, 0f), nx = 14)
        rearLamps(s, 0.76f, 0.56f, 0.72f, 0.96f); gloss(); patch(s, true, -0.29f, 0.29f, 0.725f, 0.865f, 0.005f, nx = 3); plate(s, 0.795f, 2)
        trim(); patch(s, true, -0.72f, 0.72f, 0.30f, 0.46f, 0.014f, nx = 8)
        frontEnd(s, 0.72f)
        shade(v0)
    }

    private val suvS = Spec(
        -2.02f, 2.0f,
        Curve(-2.02f, 0.88f, -1.85f, 0.98f, -1.2f, 1.06f, -0.9f, 1.09f, 0.4f, 1.12f, 1.4f, 1.13f, 2.0f, 1.11f),
        Curve(-2.02f, 0.82f, -1.8f, 0.895f, -1.2f, 0.925f, 0f, 0.92f, 1.3f, 0.93f, 1.8f, 0.905f, 2.0f, 0.86f),
        Curve(-2.02f, 0.33f, -1f, 0.29f, 1.2f, 0.29f, 2.0f, 0.36f), -1.30f, 1.30f, 0.385f, 0.05f, 0.12f, 0.06f, 0.03f, flare = 0.03f,
    )

    fun suv(tail: Boolean) {
        val s = suvS
        if (tail) { lampGlow(s, 0.81f, 0.60f, 0.78f, 1.06f); return }
        val v0 = m.nv
        body(s) { _, t, _ -> if (t < 0.18f) 2 else 0 }
        cabin(
            Cabin(
                { z -> s.top.at(z) - 0.02f }, 1.68f, -1.06f, -0.45f, 1.98f, 1.72f, 0.835f, 0.68f,
                floatArrayOf(0f, 0.045f, 0.19f, 0.35f, 0.385f, 0.52f, 0.66f, 0.69f, 0.88f, 1f), intArrayOf(0, 1, 1, 2, 1, 1, 2, 1, 0), rBow = 0.05f,
            ),
        )
        trim(); mirrored { d -> m.bevelBox(d * 0.60f, 1.735f, 0.55f, 0.022f, 0.022f, 0.95f, 0.012f) }
        paint(); m.bevelBox(0f, 1.69f, 1.78f, 0.60f, 0.018f, 0.13f, 0.012f)
        mirrorsAt(0.86f, 1.20f, -0.70f, 1.15f)
        shut(s, -0.80f, 0.12f, 1f); shut(s, 0.24f, 0.12f, 1f); shut(s, 1.0f, 0.4f, 1f); handle(s, 0.08f); handle(s, 0.92f)
        paint(); shell(s, 0.84f, floatArrayOf(0.590f, 0f, 0.598f, 0.038f, 0.625f, 0.055f, 0.710f, 0.052f, 0.745f, 0.033f, 0.755f, 0f), nx = 14)
        rearLamps(s, 0.81f, 0.60f, 0.78f, 1.06f); gloss(); patch(s, true, -0.30f, 0.30f, 0.79f, 0.93f, 0.005f, nx = 3); plate(s, 0.86f, 3)
        trim(); patch(s, true, -0.80f, 0.80f, 0.37f, 0.60f, 0.016f, nx = 8); chrome(); patch(s, true, -0.45f, 0.45f, 0.42f, 0.46f, 0.022f)
        frontEnd(s, 0.86f)
        shade(v0)
    }

    private val vanS = Spec(
        -2.42f, 2.42f,
        Curve(-2.42f, 0.88f, -2.28f, 1.02f, -1.75f, 1.17f, -1.55f, 1.27f, -0.95f, 1.86f, -0.6f, 1.98f, 0.5f, 2.02f, 2.2f, 2.0f, 2.42f, 1.955f),
        Curve(-2.42f, 0.88f, -2.2f, 0.975f, -1.6f, 1.01f, 0f, 1.02f, 2.0f, 1.015f, 2.42f, 0.965f),
        Curve(-2.42f, 0.30f, -1f, 0.27f, 1.6f, 0.27f, 2.42f, 0.33f), -1.58f, 1.52f, 0.36f, 0.05f, 0.14f, 0.02f, 0.05f,
        secX = floatArrayOf(0.955f, 0.985f, 1f, 1f, 0.99f, 0.965f, 0.925f, 0.885f, 0.83f, 0.74f, 0.45f, 0.2f, 0f),
        secT = floatArrayOf(0f, 0.12f, 0.25f, 0.40f, 0.52f, 0.68f, 0.84f, 0.93f, 0.985f, 1f, 1.7f, 1.95f, 2f), crown = 0.05f,
    )

    fun van(tail: Boolean) {
        val s = vanS
        if (tail) { mirrored { d ->
            m.color(0xff2012); m.surface(0.7f, 0.1f, 1f)
            patch(s, true, d * 0.90f - 0.045f, d * 0.90f + 0.045f, 0.98f, 1.22f, 0.017f, nx = 1, edge = false) }; return }
        val v0 = m.nv
        body(s) { z, t, deck -> if (deck && z > -1.62f && z < -0.92f) 1 else if (t < 0.12f) 2 else if (!deck && z > -1.12f && z < -0.42f && t > 0.52f && t < 0.84f) 1 else 0 }
        // rear doors: glass, centre shut line, lamps, plate, step
        glass(); mirrored { d -> patch(s, true, d * 0.44f - 0.36f, d * 0.44f + 0.36f, 1.28f, 1.76f, 0.006f, nx = 4) }
        m.color(0x060708); m.surface(0.1f); patch(s, true, -0.007f, 0.007f, 0.45f, 1.92f, 0.005f, nx = 1, edge = false)
        mirrored { d -> gloss(); patch(s, true, d * 0.90f - 0.058f, d * 0.90f + 0.058f, 0.78f, 1.24f, 0.010f, nx = 1); m.color(0x5c0a08); m.surface(0.9f, 0.35f); patch(s, true, d * 0.90f - 0.045f, d * 0.90f + 0.045f, 0.80f, 1.22f, 0.014f, nx = 1) }
        plate(s, 0.90f, 4); trim(); patch(s, true, -0.93f, 0.93f, 0.36f, 0.56f, 0.05f, nx = 10)
        chrome(); m.box(0.10f, 1.10f, 2.445f, 0.012f, 0.07f, 0.02f)
        mirrorsAt(0.97f, 1.36f, -1.18f, 1.5f); shut(s, -1.25f, 0.05f, 0.95f); shut(s, -0.30f, 0.05f, 0.95f); shut(s, 0.75f, 0.05f, 0.95f)
        frontEnd(s, 0.86f)
        shade(v0)
    }

    // ------------------------------------------------------------------ box truck

    fun truck(tail: Boolean) {
        if (tail) {
            m.color(0xff2012); m.surface(0.7f, 0.1f, 1f)
            mirrored { d -> m.box(d * 0.96f, 0.80f, 4.605f, 0.14f, 0.035f, 0.012f); m.box(d * 1.12f, 3.19f, 4.60f, 0.045f, 0.022f, 0.012f) }
            m.box(0f, 3.21f, 4.60f, 0.10f, 0.02f, 0.012f)
            return
        }
        val v0 = m.nv
        // chassis
        m.color(0x141518); m.surface(0.25f, 0.03f)
        mirrored { d -> m.box(d * 0.42f, 0.80f, 0.6f, 0.06f, 0.11f, 4.0f, true) }
        m.bevelBox(0f, 0.66f, -3.4f, 1.10f, 0.22f, 1.1f, 0.05f)
        // cab: rounded box, raked screen, visor, grille
        paint(); m.bevelBox(0f, 1.15f, -3.55f, 1.17f, 0.42f, 1.0f, 0.10f)
        val y0 = 1.45f; val y1 = 2.75f
        for (k in 0 until 1) {
            m.quad(-1.13f, y0, -2.55f, 1.13f, y0, -2.55f, 1.08f, y1, -2.60f, -1.08f, y1, -2.60f)
            mirrored { d ->
                val a = d * 1.13f; val b = d * 1.08f
                if (d > 0) m.quad(a, y0, -2.55f, a, y0, -4.40f, b, y1, -4.10f, b, y1, -2.60f) else m.quad(a, y0, -4.40f, a, y0, -2.55f, b, y1, -2.60f, b, y1, -4.10f)
            }
            m.quad(1.13f, y0, -4.40f, -1.13f, y0, -4.40f, -1.08f, y1, -4.10f, 1.08f, y1, -4.10f)
            m.quad(-1.08f, y1, -2.60f, 1.08f, y1, -2.60f, 1.08f, y1, -4.10f, -1.08f, y1, -4.10f)
        }
        m.bevelBox(0f, 2.98f, -3.25f, 0.98f, 0.24f, 0.55f, 0.16f)      // roof deflector
        glass()
        m.quad(1.0f, 1.62f, -4.372f, -1.0f, 1.62f, -4.372f, -0.96f, 2.55f, -4.157f, 0.96f, 2.55f, -4.157f)
        m.quad(1.125f, 1.62f, -3.1f, 1.125f, 1.62f, -4.05f, 1.095f, 2.45f, -3.9f, 1.095f, 2.45f, -3.1f)
        m.quad(-1.125f, 1.62f, -4.05f, -1.125f, 1.62f, -3.1f, -1.095f, 2.45f, -3.1f, -1.095f, 2.45f, -3.9f)
        trim(); m.box(0f, 1.05f, -4.56f, 0.85f, 0.26f, 0.02f); m.bevelBox(0f, 0.55f, -4.50f, 1.17f, 0.17f, 0.12f, 0.04f)
        mirrored { d -> m.bevelBox(d * 1.30f, 2.05f, -4.02f, 0.10f, 0.26f, 0.05f, 0.03f); m.box(d * 1.18f, 2.22f, -4.0f, 0.10f, 0.015f, 0.015f) }
        m.color(0xe6ecf2); m.surface(0.9f, 0.5f, 0.42f); mirrored { d -> m.box(d * 0.88f, 0.78f, -4.57f, 0.18f, 0.08f, 0.03f) }
        // cargo box: aluminium frame, livery, ribbed doors
        m.color(0xe9eae8); m.surface(0.45f, 0.10f); m.bevelBox(0f, 2.10f, 1.05f, 1.235f, 1.17f, 3.50f, 0.03f)
        m.color(0xffffff); m.surface(0.5f, 0.12f); m.decal(512, 384, 512, 192)
        m.quad(1.242f, 1.05f, 4.42f, 1.242f, 1.05f, -2.30f, 1.242f, 3.16f, -2.30f, 1.242f, 3.16f, 4.42f)
        m.quad(-1.242f, 1.05f, -2.30f, -1.242f, 1.05f, 4.42f, -1.242f, 3.16f, 4.42f, -1.242f, 3.16f, -2.30f)
        m.noDecal()
        m.color(0xb4b8bb); m.surface(0.6f, 0.35f)
        mirrored { d -> m.box(d * 1.20f, 2.10f, 4.555f, 0.035f, 1.16f, 0.015f) }
        m.box(0f, 3.235f, 4.555f, 1.235f, 0.035f, 0.015f); m.box(0f, 0.975f, 4.555f, 1.235f, 0.045f, 0.02f)
        m.color(0xdfe1df); m.surface(0.45f, 0.10f)
        mirrored { d -> m.bevelBox(d * 0.585f, 2.105f, 4.548f, 0.565f, 1.075f, 0.016f, 0.01f) }
        m.color(0xffffff); m.decal(530, 394, 440, 72); m.quad(-1.10f, 2.42f, 4.568f, -0.10f, 2.42f, 4.568f, -0.10f, 2.584f, 4.568f, -1.10f, 2.584f, 4.568f); m.noDecal()
        chrome()
        for (x in floatArrayOf(-0.86f, -0.30f, 0.30f, 0.86f)) {
            m.box(x, 2.09f, 4.60f, 0.014f, 1.09f, 0.014f)
            for (y in floatArrayOf(1.12f, 2.4f, 3.06f)) m.box(x, y, 4.592f, 0.04f, 0.022f, 0.022f)
            m.box(x + 0.09f, 1.42f, 4.605f, 0.10f, 0.018f, 0.012f)
        }
        m.color(0x17181a); m.surface(0.3f); m.box(0f, 2.105f, 4.566f, 0.010f, 1.075f, 0.004f)
        // underrun bar with red / white tape, lamps, flaps, plate
        m.color(0x2a2c30); m.surface(0.3f, 0.05f); m.bevelBox(0f, 0.80f, 4.50f, 1.20f, 0.085f, 0.09f, 0.02f)
        m.color(0xffffff); m.surface(0.4f, 0.05f); m.decal(256, 384, 256, 60); m.quad(-0.72f, 0.745f, 4.597f, -0.30f, 0.745f, 4.597f, -0.30f, 0.86f, 4.597f, -0.72f, 0.86f, 4.597f)
        m.quad(0.30f, 0.745f, 4.597f, 0.72f, 0.745f, 4.597f, 0.72f, 0.86f, 4.597f, 0.30f, 0.86f, 4.597f)
        m.decal(896, 352, 128, 32); m.quad(-0.27f, 0.745f, 4.598f, 0.27f, 0.745f, 4.598f, 0.27f, 0.86f, 4.598f, -0.27f, 0.86f, 4.598f); m.noDecal()
        m.color(0x101113); m.surface(0.15f); mirrored { d -> m.box(d * 0.92f, 0.50f, 3.92f, 0.26f, 0.27f, 0.012f) }
        // side skirts
        m.color(0xced1cf); m.surface(0.4f, 0.08f); mirrored { d -> m.box(d * 1.20f, 0.72f, -0.55f, 0.02f, 0.19f, 1.55f) }
        shade(v0, 0.38f)
    }

    // ------------------------------------------------------------------ wheel: outer face at +x, centred on the axle, radius 1, half width 0.32

    /** The underside, only ever drawn for a car the shield has thrown: floor pan, exhaust, driveline, tank and arms. */
    fun chassis() {
        fun slab(x: Float, y: Float, z: Float, hx: Float, hy: Float, hz: Float) = m.box(x, y - 0.055f, z, hx, hy, hz, true)
        m.color(0x4b5057); m.surface(0.35f, 0.15f)
        slab(0f, 0.205f, 0f, 0.70f, 0.02f, 0.92f)                                                   // floor pan
        m.color(0x5d636b); mirrored { d -> slab(d * 0.40f, 0.18f, 0f, 0.035f, 0.02f, 0.90f); slab(d * 0.70f, 0.185f, 0f, 0.03f, 0.025f, 0.80f) }
        for (k in -2..2) slab(0f, 0.183f, k * 0.33f, 0.60f, 0.012f, 0.022f)                         // ribs
        m.color(0x34373c); m.surface(0.5f, 0.3f); slab(0f, 0.20f, -1.32f, 0.36f, 0.055f, 0.34f)      // sump and subframe
        m.color(0x3a3e44); m.surface(0.35f, 0.1f); slab(0f, 0.262f, -1.45f, 0.70f, 0.015f, 0.50f); for (k in -3..3) slab(k * 0.17f, 0.24f, -1.80f, 0.02f, 0.012f, 0.13f)
        m.color(0x8b9097); m.surface(0.6f, 0.5f); slab(0.05f, 0.155f, -1.28f, 0.17f, 0.03f, 0.20f)
        m.color(0x23262a); m.surface(0.4f, 0.1f); slab(-0.26f, 0.185f, 0.98f, 0.24f, 0.05f, 0.20f)   // tank
        m.color(0x6d727a); m.surface(0.6f, 0.5f)
        slab(0f, 0.16f, 0f, 0.04f, 0.04f, 1.05f); slab(0f, 0.18f, 1.30f, 0.12f, 0.08f, 0.12f)        // propshaft and differential
        for (z in floatArrayOf(-1.32f, 1.30f)) { slab(0f, 0.215f, z, 0.70f, 0.028f, 0.035f); mirrored { d -> slab(d * 0.52f, 0.19f, z + 0.12f, 0.18f, 0.018f, 0.05f) } }
        m.color(0xa9a39a); m.surface(0.75f, 0.7f)
        slab(0.22f, 0.15f, -0.10f, 0.032f, 0.032f, 1.10f); slab(0.22f, 0.15f, -0.35f, 0.09f, 0.045f, 0.24f)   // exhaust, catalyst, silencer
        slab(0.36f, 0.17f, 1.62f, 0.26f, 0.065f, 0.15f); slab(0.30f, 0.155f, 1.25f, 0.032f, 0.03f, 0.34f); slab(0.52f, 0.19f, 1.83f, 0.035f, 0.03f, 0.10f)
    }

    fun wheel() {
        val v0 = m.nv
        m.color(0x17181a); m.surface(0.18f, 0.02f)
        m.latheX(0f, 0f, floatArrayOf(-0.32f, 0.70f, -0.32f, 0.90f, -0.25f, 0.985f, -0.10f, 1f, 0.10f, 1f, 0.25f, 0.985f, 0.32f, 0.90f, 0.30f, 0.72f), 36)
        m.color(0x9298a0); m.surface(0.8f, 0.6f)
        m.latheX(0f, 0f, floatArrayOf(0.30f, 0.73f, 0.27f, 0.68f), 36)
        m.color(0x33363b); m.surface(0.5f, 0.3f); m.latheXin(0.27f, 0.05f, 0.68f, 36)
        m.color(0x5a5e64); m.surface(0.6f, 0.4f); m.latheX(0f, 0f, floatArrayOf(0.02f, 0.50f, 0.03f, 0.12f), 20)   // brake disc
        m.color(0xa22018); m.surface(0.6f, 0.2f); m.box(0.07f, 0.18f, 0.36f, 0.05f, 0.15f, 0.09f)                    // caliper
        // five twin spokes
        for (k in 0 until 5) for (q in intArrayOf(-1, 1)) {
            val a = k * 1.2566371f + q * 0.17f; val b = k * 1.2566371f + q * 0.24f
            m.color(0x9da3ab); m.surface(0.85f, 0.6f)
            fun p(r: Float, ang: Float, o: Float, x: Float, f: (Float, Float, Float) -> Unit) = f(x, cos(ang) * r - sin(ang) * o, sin(ang) * r + cos(ang) * o)
            val v = FloatArray(24); var n = 0
            fun put(x: Float, y: Float, z: Float) { v[n++] = x; v[n++] = y; v[n++] = z }
            p(0.12f, a, -0.045f, 0.24f, ::put); p(0.12f, a, 0.045f, 0.24f, ::put); p(0.70f, b, 0.035f, 0.27f, ::put); p(0.70f, b, -0.035f, 0.27f, ::put)
            p(0.12f, a, -0.055f, 0.12f, ::put); p(0.12f, a, 0.055f, 0.12f, ::put); p(0.70f, b, 0.045f, 0.16f, ::put); p(0.70f, b, -0.045f, 0.16f, ::put)
            fun f(i: Int, j: Int, l: Int, o: Int) = m.quad(v[i * 3], v[i * 3 + 1], v[i * 3 + 2], v[j * 3], v[j * 3 + 1], v[j * 3 + 2], v[l * 3], v[l * 3 + 1], v[l * 3 + 2], v[o * 3], v[o * 3 + 1], v[o * 3 + 2])
            f(0, 1, 2, 3); f(1, 5, 6, 2); f(4, 0, 3, 7)
        }
        m.color(0x6d7279); m.latheX(0f, 0f, floatArrayOf(0.16f, 0.17f, 0.26f, 0.15f, 0.28f, 0.001f), 14)
        m.occlude(v0) { _, _, _, _ -> 0.8f }
    }

    companion object {
        private val SEC_X = floatArrayOf(0.945f, 0.975f, 0.995f, 1f, 0.998f, 0.988f, 0.965f, 0.925f, 0.875f, 0.80f, 0.55f, 0.28f, 0f)
        private val SEC_T = floatArrayOf(0f, 0.14f, 0.30f, 0.46f, 0.60f, 0.74f, 0.86f, 0.945f, 0.988f, 1f, 1.65f, 1.92f, 2f)
    }
}

/** Surface of revolution around the z axis at (cx, cy); profile = z0,r0, z1,r1 with z decreasing for outward faces. */
internal fun Mesh.latheZ(cx: Float, cy: Float, p: FloatArray, sides: Int) {
    val st = 6.2831855f / sides
    for (k in 0 until sides) {
        val c0 = cos(k * st); val s0 = sin(k * st); val c1 = cos((k + 1) * st); val s1 = sin((k + 1) * st)
        var q = 0
        while (q + 3 < p.size) {
            val z0 = p[q]; val r0 = p[q + 1]; val z1 = p[q + 2]; val r1 = p[q + 3]
            quad(cx + c0 * r0, cy + s0 * r0, z0, cx + c0 * r1, cy + s0 * r1, z1, cx + c1 * r1, cy + s1 * r1, z1, cx + c1 * r0, cy + s1 * r0, z0)
            q += 2
        }
    }
}

/** Inside of a rim barrel: a cylinder of radius r from x1 to x0 whose faces point at the axle. */
internal fun Mesh.latheXin(x1: Float, x0: Float, r: Float, sides: Int) {
    val st = 6.2831855f / sides
    for (k in 0 until sides) {
        val c0 = cos(k * st) * r; val s0 = sin(k * st) * r; val c1 = cos((k + 1) * st) * r; val s1 = sin((k + 1) * st) * r
        quad(x1, c0, s0, x1, c1, s1, x0, c1, s1, x0, c0, s0)
    }
}

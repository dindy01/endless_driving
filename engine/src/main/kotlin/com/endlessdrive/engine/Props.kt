package com.endlessdrive.engine

import com.endlessdrive.core.Rng
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Every solid model, in one vertex / index buffer. Model space: +y up, -z forward, origin on the ground. */
class Models {
    val mesh = Mesh(60000, 90000)
    val firstV = IntArray(COUNT)
    val countV = IntArray(COUNT)
    val first = IntArray(COUNT)
    val count = IntArray(COUNT)
    private val m get() = mesh

    init {
        val v = Vehicles(mesh)
        def(PLAYER) { v.player() }; def(PLAYER_TAIL) { v.playerTail() }
        def(SEDAN) { v.sedan(false) }; def(SEDAN_TAIL) { v.sedan(true) }
        def(HATCH) { v.hatch(false) }; def(HATCH_TAIL) { v.hatch(true) }
        def(SUV) { v.suv(false) }; def(SUV_TAIL) { v.suv(true) }
        def(VAN) { v.van(false) }; def(VAN_TAIL) { v.van(true) }
        def(TRUCK, 30f) { v.truck(false) }; def(TRUCK_TAIL) { v.truck(true) }
        def(WHEEL) { v.wheel() }; def(CHASSIS) { v.chassis() }
        def(CONE) { cone() }; def(BARRIER) { barrier() }; def(SIGN) { arrowBoard() }
        def(COIN) { coin() }; def(SHIELD) { shieldPickup() }; def(BUBBLE, 60f) { bubble() }
        def(LAMP) { lamp() }; def(RAIL_POST) { railPost() }; def(MARKER) { marker() }
        def(SPEED_SIGN) { panel(512, 192, 192, 192, 0.62f, 0.62f, 2.7f, true) }
        def(SCENIC_SIGN) { panel(0, 192, 256, 192, 0.95f, 0.71f, 2.6f, false) }
        def(PARK_SIGN) { panel(256, 192, 256, 192, 0.95f, 0.71f, 2.6f, false) }
        def(CURVE_SIGN) { panel(704, 192, 192, 192, 0.6f, 0.6f, 2.5f, false) }
        def(GANTRY) { gantry() }
        def(BOARD_A) { billboard(0, 512) }; def(BOARD_B) { billboard(0, 768) }; def(BOARD_C) { billboard(512, 768) }
        def(HOUSE_A, 25f) { house(3.6f, 5.2f, 3.0f, 2.6f, 1) }
        def(HOUSE_B, 25f) { house(4.2f, 6.4f, 5.4f, 2.9f, 2) }
        def(BARN, 25f) { barn() }
        def(CHURCH, 25f) { church() }
        def(BOATHOUSE, 25f) { boathouse() }
        def(ROCK_A, 70f) { rock(3) }; def(ROCK_B, 70f) { rock(8) }
        def(BALE) { bale() }; def(FENCE) { fence() }; def(BOAT, 50f) { boat() }
    }

    private fun def(id: Int, crease: Float = 38f, build: () -> Unit) {
        val v0 = m.nv; val i0 = m.ni
        m.identity(); m.noDecal(); m.color(0xffffff); m.surface()
        build()
        m.smooth(v0, i0, crease)
        firstV[id] = v0; countV[id] = m.nv - v0; first[id] = i0; count[id] = m.ni - i0
    }

    private inline fun mirrored(f: (Float) -> Unit) { f(-1f); f(1f) }

    // ------------------------------------------------------------------ roadworks

    private fun cone() {
        m.color(0x1d1e20); m.surface(0.25f); m.bevelBox(0f, 0.025f, 0f, 0.25f, 0.025f, 0.25f, 0.03f)
        m.color(0xf0500e); m.surface(0.35f, 0.03f); m.lathe(0f, 0f, floatArrayOf(0.185f, 0.05f, 0.135f, 0.27f), 16)
        m.color(0xf2f1ec); m.surface(0.55f, 0.08f, 0.2f); m.lathe(0f, 0f, floatArrayOf(0.137f, 0.27f, 0.105f, 0.42f), 16)
        m.color(0xf0500e); m.surface(0.35f, 0.03f); m.lathe(0f, 0f, floatArrayOf(0.105f, 0.42f, 0.085f, 0.51f), 16)
        m.color(0xf2f1ec); m.surface(0.55f, 0.08f, 0.2f); m.lathe(0f, 0f, floatArrayOf(0.087f, 0.51f, 0.066f, 0.61f), 16)
        m.color(0xf0500e); m.surface(0.35f, 0.03f); m.lathe(0f, 0f, floatArrayOf(0.066f, 0.61f, 0.042f, 0.72f, 0.034f, 0.745f, 0.001f, 0.75f), 16)
    }

    private fun barrier() {
        m.color(0x8a8e93); m.surface(0.5f, 0.2f)
        mirrored { d ->
            m.box(d * 1.12f, 0.52f, 0f, 0.028f, 0.50f, 0.028f)
            m.color(0x1c1d1f); m.bevelBox(d * 1.12f, 0.05f, 0f, 0.13f, 0.05f, 0.33f, 0.03f); m.color(0x8a8e93)
        }
        for (k in 0 until 2) {
            val y = 0.86f - k * 0.44f; val h = if (k == 0) 0.145f else 0.105f
            m.color(0xf0efe9); m.surface(0.45f, 0.06f); m.bevelBox(0f, y, 0.02f, 1.45f, h, 0.022f, 0.012f)
            m.color(0xffffff); m.surface(0.5f, 0.08f, 0.14f); m.decal(256, 384, 256, 128)
            for (s in 0 until 4) { val x = -1.43f + s * 0.715f; m.quad(x, y - h + 0.012f, 0.0435f, x + 0.715f, y - h + 0.012f, 0.0435f, x + 0.715f, y + h - 0.012f, 0.0435f, x, y + h - 0.012f, 0.0435f) }
            m.noDecal()
        }
        mirrored { d ->
            m.color(0x1c1d1f); m.surface(0.3f); m.box(d * 1.12f, 1.06f, 0f, 0.05f, 0.04f, 0.05f)
            m.color(0xffa412); m.surface(0.9f, 0.3f, 0.85f); m.latheZ(d * 1.12f, 1.17f, floatArrayOf(0.055f, 0f, 0.05f, 0.07f, -0.05f, 0.075f, -0.055f, 0f), 14)
        }
    }

    /** Trailer-mounted arrow board; chevrons point towards +x (mirrored for the other lane). */
    private fun arrowBoard() {
        m.color(0xd8a21c); m.surface(0.6f, 0.15f); m.bevelBox(0f, 0.52f, -0.05f, 0.82f, 0.13f, 0.36f, 0.04f)
        m.color(0x17181a); m.surface(0.2f)
        mirrored { d -> m.place(d * 0.86f, 0.27f, -0.05f, if (d < 0) 3.1415927f else 0f, 0.27f, 0.27f); m.latheX(0f, 0f, floatArrayOf(-0.3f, 0.6f, -0.3f, 0.95f, 0f, 1f, 0.3f, 0.95f, 0.3f, 0.001f), 18); m.identity() }
        m.color(0x4c5055); m.surface(0.5f, 0.2f); mirrored { d -> m.box(d * 0.42f, 1.15f, -0.05f, 0.03f, 0.56f, 0.03f) }
        m.color(0x101113); m.surface(0.5f, 0.1f); m.bevelBox(0f, 2.10f, -0.03f, 1.0f, 0.62f, 0.05f, 0.04f)
        m.color(0xe0a81c); mirrored { d -> m.box(d * 0.985f, 2.10f, 0.025f, 0.02f, 0.62f, 0.012f) }; m.box(0f, 2.705f, 0.025f, 1.0f, 0.02f, 0.012f); m.box(0f, 1.495f, 0.025f, 1.0f, 0.02f, 0.012f)
        for (c in 0 until 3) for (k in -2..2) {
            m.color(0xffb21a); m.surface(0.8f, 0.2f, 1f)
            m.latheZ(-0.72f + c * 0.5f + (2 - abs(k)) * 0.15f, 2.10f + k * 0.20f, floatArrayOf(0.045f, 0f, 0.035f, 0.062f, 0.02f, 0.066f), 10)
        }
    }

    // ------------------------------------------------------------------ pickups

    private fun coin() {
        // minted: raised rim, recessed field, raised star
        val y = 0.95f
        mirrored { d ->
            fun ring(z0: Float, r0: Float, z1: Float, r1: Float) = if (d > 0) m.latheZ(0f, y, floatArrayOf(z1, r1, z0, r0), 32) else m.latheZ(0f, y, floatArrayOf(-z0, r0, -z1, r1), 32)
            m.color(0xffb224); m.surface(0.72f, 0.45f, 0.40f)
            ring(0f, 0.50f, 0.05f, 0.485f); ring(0.05f, 0.485f, 0.052f, 0.41f); ring(0.052f, 0.41f, 0.026f, 0.39f)
            m.color(0xe88f14); m.surface(0.62f, 0.35f, 0.40f); ring(0.026f, 0.39f, 0.024f, 0.001f)
            m.color(0xffd870); m.surface(0.8f, 0.45f, 0.50f)
            for (k in 0 until 10) {
                val a = k * 0.62831855f + 1.5707964f; val b = a + 0.62831855f
                val r0 = if (k % 2 == 0) 0.27f else 0.115f; val r1 = if (k % 2 == 0) 0.115f else 0.27f
                val ax = cos(a) * r0; val ay = y + sin(a) * r0; val bx = cos(b) * r1; val by = y + sin(b) * r1
                if (d > 0) m.tri(0f, y, 0.062f, ax, ay, 0.03f, bx, by, 0.03f) else m.tri(0f, y, -0.062f, bx, by, -0.03f, ax, ay, -0.03f)
            }
        }
    }

    private fun shieldPickup() {
        // heater shield with a bevelled rim, readable from both sides
        val y = 1.15f
        // right outline from top centre to the tip, mirrored
        val px = FloatArray(16); val py = FloatArray(16)
        for (k in 0..4) { val q = k / 4f; px[k] = 0.52f * q; py[k] = 0.60f - 0.10f * q * q }
        for (k in 5..15) { val q = (k - 4) / 11f; px[k] = 0.52f * sqrt(maxOf(0f, 1f - q * q * q * 0.9f - 0.1f * q)); py[k] = 0.50f - 1.15f * q }
        mirrored { d -> mirrored { e ->
            for (k in 0 until 15) {
                fun face(r0: Float, z0: Float, r1: Float, z1: Float) {
                    val ax = e * px[k] * r0; val ay = y + py[k] * r0; val bx = e * px[k + 1] * r0; val by = y + py[k + 1] * r0
                    val cx = e * px[k + 1] * r1; val cy = y + py[k + 1] * r1; val dx = e * px[k] * r1; val dy = y + py[k] * r1
                    if (d * e > 0) m.quad(bx, by, d * z0, ax, ay, d * z0, dx, dy, d * z1, cx, cy, d * z1) else m.quad(ax, ay, d * z0, bx, by, d * z0, cx, cy, d * z1, dx, dy, d * z1)
                }
                m.color(0xeaf6ff); m.surface(0.95f, 0.6f, 0.62f); face(1f, 0f, 0.97f, 0.07f); face(0.97f, 0.07f, 0.84f, 0.07f)
                m.color(0x1f8bff); m.surface(0.95f, 0.5f, 0.68f); face(0.84f, 0.07f, 0.80f, 0.045f); face(0.80f, 0.045f, 0.001f, 0.10f)
            }
        } }
    }

    private fun bubble() {
        m.color(0x59c2ff); m.surface(1f, 0.6f, 1f)
        val rings = 14; val seg = 26
        for (i in 0 until rings) {
            val t0 = -1.5707964f + i * 3.1415927f / rings; val t1 = t0 + 3.1415927f / rings
            for (j in 0 until seg) {
                val a0 = j * 6.2831855f / seg; val a1 = a0 + 6.2831855f / seg
                val r0 = cos(t0); val r1 = cos(t1)
                m.quad(cos(a1) * r0, sin(t0), sin(a1) * r0, cos(a0) * r0, sin(t0), sin(a0) * r0, cos(a0) * r1, sin(t1), sin(a0) * r1, cos(a1) * r1, sin(t1), sin(a1) * r1)
            }
        }
    }

    // ------------------------------------------------------------------ roadside furniture

    /** Lamp column; the arm reaches along +x. */
    private fun lamp() {
        m.color(0x6a7075); m.surface(0.55f, 0.25f)
        m.lathe(0f, 0f, floatArrayOf(0.14f, 0f, 0.14f, 0.55f, 0.095f, 0.62f, 0.055f, 7.4f), 10)
        // curved arm
        var x = 0f; var y = 7.4f
        for (k in 1..7) { val a = k / 7f; val nx = 2.1f * a; val ny = 7.4f + 0.55f * sin(a * 1.5707964f); tube(x, y, nx, ny, 0.05f - 0.012f * a); x = nx; y = ny }
        m.bevelBox(2.35f, 7.96f, 0f, 0.36f, 0.05f, 0.13f, 0.04f)
        m.color(0xffd9a0); m.surface(0.6f, 0.1f, 0.5f); m.box(2.37f, 7.90f, 0f, 0.28f, 0.012f, 0.10f, true)
    }

    private fun tube(x0: Float, y0: Float, x1: Float, y1: Float, r: Float, z: Float = 0f) {
        val l = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0)); val nx = -(y1 - y0) / l; val ny = (x1 - x0) / l
        for (k in 0 until 6) {
            val a = k * 1.0471976f; val b = a + 1.0471976f
            fun p(c: Float) = cos(c) * r
            fun q(c: Float) = sin(c) * r
            m.quad(x0 + nx * p(a), y0 + ny * p(a), z + q(a), x0 + nx * p(b), y0 + ny * p(b), z + q(b), x1 + nx * p(b), y1 + ny * p(b), z + q(b), x1 + nx * p(a), y1 + ny * p(a), z + q(a))
        }
    }

    /** Rail post: spacer block faces -x (towards the road when placed on the right). */
    private fun railPost() {
        m.color(0x878c90); m.surface(0.45f, 0.2f)
        m.box(0.10f, 0.30f, -0.045f, 0.05f, 0.42f, 0.006f); m.box(0.10f, 0.30f, 0.045f, 0.05f, 0.42f, 0.006f); m.box(0.055f, 0.30f, 0f, 0.006f, 0.42f, 0.045f)
        m.box(0.03f, 0.56f, 0f, 0.035f, 0.13f, 0.04f)
        m.color(0xd8dde0); m.surface(0.8f, 0.5f); m.box(-0.052f, 0.565f, 0f, 0.008f, 0.012f, 0.012f)
    }

    /** White reflector post with the black band seen all over northern Europe. */
    private fun marker() {
        m.color(0xeceae4); m.surface(0.35f, 0.04f); m.bevelBox(0f, 0.55f, 0f, 0.055f, 0.55f, 0.03f, 0.015f)
        m.color(0x131416); m.surface(0.3f); m.box(0f, 0.86f, 0f, 0.058f, 0.10f, 0.033f)
        m.color(0xffb04a); m.surface(0.9f, 0.5f, 0.32f); m.box(0f, 0.86f, 0.034f, 0.026f, 0.06f, 0.004f)
    }

    private fun panel(px: Int, py: Int, pw: Int, ph: Int, hw: Float, hh: Float, y: Float, round: Boolean) {
        m.color(0x80868b); m.surface(0.5f, 0.25f)
        if (hw > 0.8f) mirrored { d -> m.lathe(d * hw * 0.6f, -0.06f, floatArrayOf(0.035f, 0f, 0.035f, y + hh * 0.8f), 8) } else m.lathe(0f, -0.06f, floatArrayOf(0.035f, 0f, 0.035f, y + hh * 0.8f), 8)
        if (round) {
            m.color(0x9a9ea2); m.latheZ(0f, y, floatArrayOf(-0.012f, hw, -0.012f, 0.001f), 28)
            m.color(0xffffff); m.surface(0.5f, 0.08f, 0.10f)
            for (k in 0 until 28) {
                val a = k * 0.2243995f; val b = a + 0.2243995f
                fun u(c: Float) = (px + pw * (0.5f + 0.488f * cos(c))) / 1024f
                fun v(c: Float) = (py + ph * (0.5f - 0.488f * sin(c))) / 1024f
                m.tri(0f, y, 0.012f, cos(a) * hw, y + sin(a) * hw, 0.012f, cos(b) * hw, y + sin(b) * hw, 0.012f, (px + pw * 0.5f) / 1024f, (py + ph * 0.5f) / 1024f, u(a), v(a), u(b), v(b))
            }
        } else {
            m.color(0x9a9ea2); m.box(0f, y, 0f, hw, hh, 0.012f)
            m.color(0xffffff); m.surface(0.5f, 0.08f, 0.10f); m.decal(px, py, pw, ph)
            m.quad(-hw, y - hh, 0.016f, hw, y - hh, 0.016f, hw, y + hh, 0.016f, -hw, y + hh, 0.016f)
        }
    }

    /** Portal over the whole carriageway with two direction panels. */
    private fun gantry() {
        m.color(0x8f969b); m.surface(0.5f, 0.25f)
        mirrored { d -> m.bevelBox(d * 7.0f, 3.3f, 0f, 0.16f, 3.5f, 0.16f, 0.03f); m.color(0x9b9c98); m.surface(0.1f); m.bevelBox(d * 7.0f, 0.15f, 0f, 0.42f, 0.45f, 0.42f, 0.06f); m.color(0x8f969b); m.surface(0.5f, 0.25f) }
        for (y in floatArrayOf(6.05f, 6.75f)) for (z in floatArrayOf(-0.28f, 0.28f)) m.box(0f, y, z, 7.1f, 0.05f, 0.05f, true)
        for (k in 0 until 16) {
            val x = -7f + k * 0.875f
            tube(x, 6.05f, x + 0.875f, 6.75f, 0.022f, 0.28f); tube(x + 0.875f, 6.05f, x, 6.75f, 0.022f, -0.28f)
        }
        mirrored { d ->
            m.color(0x6d7378); m.box(d * 2.15f, 6.45f, 0.36f, 1.95f, 0.735f, 0.03f, true)
            m.color(0xffffff); m.surface(0.4f, 0.06f, 0.14f); if (d < 0) m.decal(0, 0, 512, 192) else m.decal(512, 0, 512, 192)
            m.quad(d * 2.15f - 1.93f, 5.73f, 0.395f, d * 2.15f + 1.93f, 5.73f, 0.395f, d * 2.15f + 1.93f, 7.17f, 0.395f, d * 2.15f - 1.93f, 7.17f, 0.395f)
            m.noDecal(); m.surface(0.5f, 0.25f)
        }
    }

    private fun billboard(px: Int, py: Int) {
        m.color(0x4d433a); m.surface(0.1f)
        for (x in floatArrayOf(-2.6f, 0f, 2.6f)) { m.box(x, 2.0f, -0.1f, 0.10f, 2.6f, 0.10f); }
        m.color(0x3c3835); m.box(0f, 4.6f, 0f, 3.6f, 1.85f, 0.07f, true)
        m.color(0xffffff); m.surface(0.25f, 0.03f, 0.12f); m.decal(px, py, 512, 256); m.quad(-3.5f, 2.85f, 0.08f, 3.5f, 2.85f, 0.08f, 3.5f, 6.35f, 0.08f, -3.5f, 6.35f, 0.08f); m.noDecal()
    }

    // ------------------------------------------------------------------ buildings (long side along x, front faces +z)

    private fun gable(hx: Float, hz: Float, wall: Float, rise: Float, eave: Float, roofCol: Int) {
        // walls with clapboard rows
        m.color(0xffffff, 1f); m.surface(0.12f, 0.01f)
        val rows = (wall / 0.30f).toInt()
        for (k in 0 until rows) {
            val a = wall * k / rows; val b = wall * (k + 1) / rows; val o = 0.022f
            m.quad(-hx, a, hz + o, hx, a, hz + o, hx, b, hz, -hx, b, hz); m.quad(hx, a, -hz - o, -hx, a, -hz - o, -hx, b, -hz, hx, b, -hz)
            m.quad(hx + o, a, hz, hx + o, a, -hz, hx, b, -hz, hx, b, hz); m.quad(-hx - o, a, -hz, -hx - o, a, hz, -hx, b, hz, -hx, b, -hz)
        }
        m.tri(hx, wall, hz, hx, wall, -hz, hx, wall + rise, 0f); m.tri(-hx, wall, -hz, -hx, wall, hz, -hx, wall + rise, 0f)
        // roof slabs with overhang and white barge boards
        val s = rise / hz; val zo = hz + eave; val yo = wall - s * eave; val xo = hx + eave; val th = 0.14f
        m.color(roofCol); m.surface(0.25f, 0.05f)
        val n = 9
        for (k in 0 until n) {   // tile courses
            val a = k.toFloat() / n; val b = (k + 1f) / n
            fun y(t: Float, up: Float) = yo + th + (wall + rise - yo) * t + up
            m.quad(-xo, y(a, 0.05f), zo * (1 - a), xo, y(a, 0.05f), zo * (1 - a), xo, y(b, 0f), zo * (1 - b), -xo, y(b, 0f), zo * (1 - b))
            m.quad(xo, y(a, 0.05f), -zo * (1 - a), -xo, y(a, 0.05f), -zo * (1 - a), -xo, y(b, 0f), -zo * (1 - b), xo, y(b, 0f), -zo * (1 - b))
            if (k > 0) { m.quad(-xo, y(a, 0f), zo * (1 - a), xo, y(a, 0f), zo * (1 - a), xo, y(a, 0.05f), zo * (1 - a), -xo, y(a, 0.05f), zo * (1 - a)) }
        }
        m.color(0xf0eee8); m.surface(0.2f)
        val yr = wall + rise + th
        for (d in intArrayOf(-1, 1)) for (e in intArrayOf(-1, 1)) {
            val x = d * xo
            if (d * e > 0) m.quad(x, yo - 0.02f, e * zo, x, yr - th - 0.02f, 0f, x, yr + 0.05f, 0f, x, yo + th + 0.05f, e * zo) else m.quad(x, yr - th - 0.02f, 0f, x, yo - 0.02f, e * zo, x, yo + th + 0.05f, e * zo, x, yr + 0.05f, 0f)
        }
        m.quad(-xo, yo - 0.02f, zo, xo, yo - 0.02f, zo, xo, yo + th + 0.05f, zo, -xo, yo + th + 0.05f, zo); m.quad(xo, yo - 0.02f, -zo, -xo, yo - 0.02f, -zo, -xo, yo + th + 0.05f, -zo, xo, yo + th + 0.05f, -zo)
        // soffit
        m.color(0xb9b6ae); for (e in intArrayOf(-1, 1)) m.quad(-xo, yo - 0.02f, e * zo, -xo, wall + 0.02f, e * hz, xo, wall + 0.02f, e * hz, xo, yo - 0.02f, e * zo)
        // corner boards
        m.color(0xf0eee8); for (d in intArrayOf(-1, 1)) for (e in intArrayOf(-1, 1)) m.box(d * hx, wall / 2, e * hz, 0.09f, wall / 2, 0.09f)
        // stone plinth
        m.color(0x86837c); m.surface(0.05f); m.box(0f, -0.9f, 0f, hx + 0.06f, 1.15f, hz + 0.06f)
    }

    private fun window(x: Float, y: Float, z: Float, w: Float, h: Float, axis: Int, lit: Boolean) {
        // axis 0: faces +-z (sign of z), 1: faces +-x (sign of x)
        val sg = if (axis == 0) (if (z < 0) -1f else 1f) else (if (x < 0) -1f else 1f)
        fun bx(u: Float, v: Float, hu: Float, hv: Float, o: Float, t: Float) = if (axis == 0) m.box(x + u, y + v, z + sg * o, hu, hv, t, true) else m.box(x + sg * o, y + v, z + u, t, hv, hu, true)
        m.color(0xf3f1ec); m.surface(0.25f, 0.02f)
        bx(0f, h + 0.05f, w + 0.12f, 0.05f, 0.03f, 0.05f); bx(0f, -h - 0.05f, w + 0.14f, 0.05f, 0.04f, 0.07f); bx(-w - 0.05f, 0f, 0.05f, h, 0.03f, 0.045f); bx(w + 0.05f, 0f, 0.05f, h, 0.03f, 0.045f)
        m.color(if (lit) 0x8a5f2c else 0x27323c); m.surface(0.95f, 0.8f, if (lit) 0.40f else 0f); bx(0f, 0f, w, h, 0.0f, 0.03f)
        m.color(0xf3f1ec); m.surface(0.25f, 0.02f); bx(0f, 0f, 0.022f, h, 0.03f, 0.02f); bx(0f, h * 0.3f, w, 0.022f, 0.03f, 0.02f)
    }

    private fun house(hz: Float, hx: Float, wall: Float, rise: Float, floors: Int) {
        gable(hx, hz, wall, rise, 0.5f, 0x34373c)
        var k = 0
        for (f in 0 until floors) {
            val y = 1.55f + f * 2.5f
            val n = if (hx > 5.5f) 5 else 4
            for (c in 0 until n) {
                val x = -hx + (c + 0.5f) * 2f * hx / n
                if (f == 0 && c == n / 2) { // front door with a small porch
                    m.color(0x24505a); m.surface(0.5f, 0.1f); m.box(x, 1.05f, hz + 0.03f, 0.48f, 1.05f, 0.04f)
                    m.color(0xf3f1ec); m.surface(0.2f); m.box(x, 2.17f, hz + 0.05f, 0.62f, 0.07f, 0.06f); for (d in intArrayOf(-1, 1)) m.box(x + d * 0.55f, 1.05f, hz + 0.05f, 0.07f, 1.05f, 0.05f)
                    m.box(x, 2.55f, hz + 0.65f, 1.05f, 0.06f, 0.70f, true); for (d in intArrayOf(-1, 1)) m.box(x + d * 0.92f, 1.2f, hz + 1.2f, 0.06f, 1.35f, 0.06f)
                    m.color(0x8a867d); m.surface(0.05f); m.box(x, -0.4f, hz + 0.7f, 1.0f, 0.5f, 0.7f)
                    m.color(0xffd28a); m.surface(0.5f, 0f, 0.49f); m.box(x + 0.75f, 1.9f, hz + 0.08f, 0.06f, 0.10f, 0.05f)
                } else window(x, y, hz, 0.46f, 0.62f, 0, (k * 7 + 3) % 5 < 3)
                window(x, y, -hz, 0.46f, 0.62f, 0, (k * 5 + 1) % 5 < 2)
                k++
            }
            for (d in intArrayOf(-1, 1)) for (e in intArrayOf(-1, 1)) window(d * hx, y, e * hz * 0.45f, 0.42f, 0.6f, 1, (k++ * 3) % 5 < 3)
        }
        for (d in intArrayOf(-1, 1)) window(d * hx, wall + rise * 0.32f, 0f, 0.40f, 0.5f, 1, d > 0)
        m.color(0x7d4a3c); m.surface(0.08f); m.box(hx * 0.45f, wall + rise + 0.35f, -0.4f, 0.32f, 0.75f, 0.32f); m.color(0x4a4744); m.box(hx * 0.45f, wall + rise + 1.12f, -0.4f, 0.38f, 0.05f, 0.38f)
    }

    private fun barn() {
        gable(7.5f, 4.6f, 4.0f, 3.6f, 0.45f, 0x4b4f55)
        m.color(0xf0eee8); m.surface(0.15f)
        for (e in intArrayOf(-1, 1)) { m.box(e * 1.35f, 1.6f, 4.66f, 0.07f, 1.6f, 0.05f); m.box(e * 0.02f, 1.6f, 4.67f, 0.05f, 1.6f, 0.05f) }
        m.box(0f, 3.25f, 4.66f, 1.45f, 0.08f, 0.06f)
        for (x in floatArrayOf(-5.4f, -3.2f, 3.2f, 5.4f)) window(x, 2.2f, 4.6f, 0.38f, 0.38f, 0, false)
        for (d in intArrayOf(-1, 1)) window(d * 7.5f, 5.2f, 0f, 0.55f, 0.55f, 1, false)
    }

    private fun church() {
        gable(6.5f, 3.6f, 4.2f, 3.8f, 0.35f, 0x3a3d42)
        for (x in floatArrayOf(-4.2f, -1.6f, 1.0f, 3.6f)) { window(x, 2.5f, 3.6f, 0.36f, 1.05f, 0, true); window(x, 2.5f, -3.6f, 0.36f, 1.05f, 0, true) }
        m.color(0xffffff, 1f); m.surface(0.12f); m.box(-7.4f, 4.2f, 0f, 1.6f, 5.2f, 1.6f)
        m.color(0xf0eee8); m.box(-7.4f, 9.45f, 0f, 1.75f, 0.10f, 1.75f, true)
        m.color(0x33363b); m.surface(0.3f, 0.1f); m.lathe(-7.4f, 0f, floatArrayOf(2.2f, 9.5f, 1.15f, 10.9f, 0.42f, 14.0f, 0.001f, 17.4f), 8)
        m.color(0x20262c); m.surface(0.1f); for (e in intArrayOf(-1, 1)) { m.box(-7.4f, 7.9f, e * 1.61f, 0.42f, 0.75f, 0.02f); m.box(-7.4f + e * 1.61f, 7.9f, 0f, 0.02f, 0.75f, 0.42f) }
        m.color(0xd9b25a); m.surface(0.8f, 0.6f); m.box(-7.4f, 17.7f, 0f, 0.04f, 0.55f, 0.04f); m.box(-7.4f, 17.85f, 0f, 0.26f, 0.04f, 0.04f)
    }

    private fun boathouse() {
        gable(3.4f, 2.4f, 2.5f, 1.9f, 0.35f, 0x3b3e43)
        window(-1.8f, 1.4f, 2.4f, 0.38f, 0.4f, 0, true); m.color(0xf0eee8); m.box(1.2f, 1.0f, 2.43f, 0.85f, 1.0f, 0.04f)
        for (d in intArrayOf(-1, 1)) window(d * 3.4f, 1.4f, 0f, 0.42f, 0.42f, 1, d < 0)
    }

    /** Boulder: a subdivided cube pushed onto a noisy sphere with flattened facets. */
    private fun rock(seed: Int) {
        val r = Rng(seed * 77L + 5)
        val cuts = 9
        val cx = FloatArray(cuts); val cy = FloatArray(cuts); val cz = FloatArray(cuts); val cd = FloatArray(cuts)
        for (k in 0 until cuts) { val a = r.range(0f, 6.28f); val e = r.range(-0.4f, 1.3f); cx[k] = cos(a) * cos(e); cy[k] = sin(e); cz[k] = sin(a) * cos(e); cd[k] = r.range(0.62f, 0.9f) }
        val n = 9
        fun p(f: Int, u: Int, v: Int, o: FloatArray) {
            val a = -1f + 2f * u / n; val b = -1f + 2f * v / n
            var x = 0f; var y = 0f; var z = 0f
            when (f) { 0 -> { x = a; y = b; z = 1f } 1 -> { x = -a; y = b; z = -1f } 2 -> { x = 1f; y = b; z = -a } 3 -> { x = -1f; y = b; z = a } else -> { x = a; y = 1f; z = -b } }
            val l = 1f / sqrt(x * x + y * y + z * z); x *= l; y *= l; z *= l
            var s = 1f
            for (k in 0 until cuts) { val d = x * cx[k] + y * cy[k] + z * cz[k]; if (d * s > cd[k]) s = cd[k] / d }
            s *= 1f + 0.035f * sin(x * 9f + seed) * sin(y * 11f) * sin(z * 8f + seed)
            o[0] = x * s * 1.15f; o[1] = y * s * 0.78f + 0.25f; o[2] = z * s
        }
        val a = FloatArray(3); val b = FloatArray(3); val c = FloatArray(3); val d = FloatArray(3)
        m.color(0x85827b, 0f); m.surface(0.12f, 0.02f, 0f, 1f)
        val v0 = m.nv
        for (f in 0..4) for (u in 0 until n) for (v in 0 until n) { p(f, u, v, a); p(f, u + 1, v, b); p(f, u + 1, v + 1, c); p(f, u, v + 1, d); m.quad(a[0], a[1], a[2], b[0], b[1], b[2], c[0], c[1], c[2], d[0], d[1], d[2]) }
        m.occlude(v0) { _, y, _, _ -> 0.45f + 0.55f * ((y + 0.2f) / 0.6f).coerceIn(0f, 1f) }
    }

    private fun bale() {
        m.color(0xc9a650); m.surface(0.05f)
        m.latheX(0.72f, 0f, floatArrayOf(-0.60f, 0.001f, -0.60f, 0.66f, -0.55f, 0.72f, 0.55f, 0.72f, 0.60f, 0.66f, 0.60f, 0.001f), 24)
        m.color(0xa98a3e); for (x in floatArrayOf(-0.3f, 0f, 0.3f)) m.latheX(0.72f, 0f, floatArrayOf(x - 0.02f, 0.727f, x + 0.02f, 0.727f), 24)
    }

    /** Eight metres of weathered post-and-rail fence along z. */
    private fun fence() {
        m.surface(0.05f)
        for (k in 0 until 4) { m.color(if (k % 2 == 0) 0x8b8478 else 0x7d766b); m.box(0f, 0.52f, -3f + k * 2f, 0.055f, 0.62f, 0.055f) }
        for ((q, y) in floatArrayOf(0.45f, 0.75f, 1.02f).withIndex()) { m.color(if (q == 1) 0x958e81 else 0x887f73); m.box(0.065f, y, 0f, 0.018f, 0.055f, 4.0f, true) }
    }

    /** Small sailing boat, bow towards -z. */
    private fun boat() {
        m.surface(0.7f, 0.2f)
        val n = 12
        fun w(t: Float) = 1.15f * sin((0.10f + 0.90f * t).coerceAtMost(1f) * 1.75f).coerceAtLeast(0f)
        for (k in 0 until n) {
            val a = k.toFloat() / n; val b = (k + 1f) / n
            val za = -3.6f + 7.2f * a; val zb = -3.6f + 7.2f * b
            val sa = 0.95f - 0.35f * a; val sb = 0.95f - 0.35f * b
            for (d in intArrayOf(-1, 1)) {
                m.color(0xf2f0ea)
                if (d > 0) { m.quad(d * w(b) * 0.55f, -0.4f, zb, d * w(a) * 0.55f, -0.4f, za, d * w(a), sa, za, d * w(b), sb, zb) } else m.quad(d * w(a) * 0.55f, -0.4f, za, d * w(b) * 0.55f, -0.4f, zb, d * w(b), sb, zb, d * w(a), sa, za)
            }
            m.color(0xa9794a); m.quad(-w(b), sb - 0.05f, zb, w(b), sb - 0.05f, zb, w(a), sa - 0.05f, za, -w(a), sa - 0.05f, za)
        }
        m.color(0xf2f0ea); m.quad(-w(1f) * 0.55f, -0.4f, 3.6f, w(1f) * 0.55f, -0.4f, 3.6f, w(1f), 0.6f, 3.6f, -w(1f), 0.6f, 3.6f); m.bevelBox(0f, 0.95f, 0.5f, 0.62f, 0.28f, 1.2f, 0.12f)
        m.color(0xc8cdd0); m.lathe(0f, -0.6f, floatArrayOf(0.055f, 0.6f, 0.035f, 9.6f), 6)
        // mainsail and jib, slightly bellied, drawn double-sided
        m.color(0xf7f4ec); m.surface(0.1f, 0f, 0f)
        val s = 7
        for (i in 0 until s) for (j in 0 until s) {
            fun q(u: Float, v: Float, f: (Float, Float, Float) -> Unit) { val y = 1.7f + 7.6f * v; val z = -0.5f + 3.6f * (1 - v) * u; f(0.45f * sin(u * 3.1415927f) * (1 - v), y, z) }
            val p = FloatArray(12); var o = 0
            fun put(x: Float, y: Float, z: Float) { p[o++] = x; p[o++] = y; p[o++] = z }
            q(i.toFloat() / s, j.toFloat() / s, ::put); q((i + 1f) / s, j.toFloat() / s, ::put); q((i + 1f) / s, (j + 1f) / s, ::put); q(i.toFloat() / s, (j + 1f) / s, ::put)
            m.quad(p[0], p[1], p[2], p[3], p[4], p[5], p[6], p[7], p[8], p[9], p[10], p[11])
        }
        m.tri(0.05f, 1.1f, -3.5f, 0.30f, 1.5f, -0.75f, 0f, 8.4f, -0.65f)
    }

    companion object {
        const val PLAYER = 0; const val PLAYER_TAIL = 1
        const val SEDAN = 2; const val SEDAN_TAIL = 3
        const val HATCH = 4; const val HATCH_TAIL = 5
        const val SUV = 6; const val SUV_TAIL = 7
        const val VAN = 8; const val VAN_TAIL = 9
        const val TRUCK = 10; const val TRUCK_TAIL = 11
        const val WHEEL = 12
        const val CONE = 13; const val BARRIER = 14; const val SIGN = 15
        const val COIN = 16; const val SHIELD = 17; const val BUBBLE = 18
        const val LAMP = 19; const val RAIL_POST = 20; const val MARKER = 21
        const val SPEED_SIGN = 22; const val SCENIC_SIGN = 23; const val PARK_SIGN = 24; const val CURVE_SIGN = 25; const val GANTRY = 26
        const val BOARD_A = 27; const val BOARD_B = 28; const val BOARD_C = 29
        const val HOUSE_A = 30; const val HOUSE_B = 31; const val BARN = 32; const val CHURCH = 33; const val BOATHOUSE = 34
        const val ROCK_A = 35; const val ROCK_B = 36; const val BALE = 37; const val FENCE = 38; const val BOAT = 39
        const val CHASSIS = 40
        const val COUNT = 41

        /** Wheel positions per vehicle body: axle z front, axle z rear, second rear axle (0 = none), track half width, radius, tyre width scale. */
        fun wheels(body: Int): FloatArray = when (body) {
            PLAYER -> W_PLAYER; SEDAN -> W_SEDAN; HATCH -> W_HATCH; SUV -> W_SUV; VAN -> W_VAN; else -> W_TRUCK
        }
        private val W_PLAYER = floatArrayOf(-1.31f, 1.27f, 0f, 0.815f, 0.345f, 1.0f)
        private val W_SEDAN = floatArrayOf(-1.32f, 1.30f, 0f, 0.785f, 0.335f, 0.9f)
        private val W_HATCH = floatArrayOf(-1.24f, 1.24f, 0f, 0.775f, 0.33f, 0.9f)
        private val W_SUV = floatArrayOf(-1.30f, 1.30f, 0f, 0.80f, 0.385f, 0.9f)
        private val W_VAN = floatArrayOf(-1.58f, 1.52f, 0f, 0.90f, 0.36f, 0.9f)
        private val W_TRUCK = floatArrayOf(-3.45f, 2.15f, 3.25f, 1.02f, 0.50f, 1.05f)

        /** Body paint (sRGB): Scandinavian car park, a few bright ones. Indexed by Obstacle.color. */
        val PAINT = floatArrayOf(
            0.60f, 0.09f, 0.08f, 0.70f, 0.70f, 0.69f, 0.10f, 0.25f, 0.46f, 0.80f, 0.58f, 0.16f,
            0.13f, 0.33f, 0.27f, 0.10f, 0.11f, 0.13f, 0.55f, 0.58f, 0.61f, 0.30f, 0.44f, 0.54f,
        )
    }
}

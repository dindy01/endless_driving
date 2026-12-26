package com.endlessdrive.engine

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Indexed triangle mesh under construction. Vertex = pos(3f) normal(3f) uv(2f) colour(4 ub) surface(4 ub), 40 bytes.
 *
 * colour.rgb is sRGB, colour.a is how much the per-object tint applies.
 * surface = gloss, reflectivity, emission (below 0.5: only at night, above: always), ambient occlusion.
 * uv.x < 0 means "no decal texture".
 *
 * Models are written as triangle soup with [tri]/[quad] and then [smooth]ed, which welds corners and
 * averages normals across edges flatter than an angle. The chunk mesher writes vertices with known normals directly.
 */
class Mesh(verts: Int = 4096, indices: Int = verts * 2) {
    var v = IntArray(verts * STRIDE)
        private set
    var i = IntArray(indices)
        private set
    var nv = 0
        private set
    var ni = 0
        private set

    private var col = -1
    private var srf = 0
    private var tx = 0f; private var ty = 0f; private var tz = 0f
    private var tc = 1f; private var ts = 0f; private var sx = 1f; private var sy = 1f; private var sz = 1f

    fun reset() { nv = 0; ni = 0; identity(); surface() }
    fun identity() { place(0f, 0f, 0f) }

    fun place(x: Float, y: Float, z: Float, yaw: Float = 0f, scaleX: Float = 1f, scaleY: Float = 1f, scaleZ: Float = scaleX) {
        tx = x; ty = y; tz = z; tc = cos(yaw); ts = sin(yaw); sx = scaleX; sy = scaleY; sz = scaleZ
    }

    fun color(rgb: Int, tint: Float = 0f) {
        col = pack((rgb shr 16 and 255) / 255f, (rgb shr 8 and 255) / 255f, (rgb and 255) / 255f, tint)
    }

    fun color(r: Float, g: Float, b: Float, a: Float) { col = pack(r, g, b, a) }

    fun surface(gloss: Float = 0.1f, reflect: Float = 0f, emission: Float = 0f, ao: Float = 1f) {
        srf = pack(gloss, reflect, emission, ao)
    }

    private fun pack(r: Float, g: Float, b: Float, a: Float): Int {
        // little-endian byte order, as the GPU reads it
        return b(r) or (b(g) shl 8) or (b(b) shl 16) or (b(a) shl 24)
    }

    private fun b(f: Float): Int = ((if (f < 0f) 0f else if (f > 1f) 1f else f) * 255f + 0.5f).toInt()

    fun vert(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, u: Float = -1f, w: Float = -1f): Int {
        if ((nv + 1) * STRIDE > v.size) v = v.copyOf(v.size * 2)
        var o = nv * STRIDE
        val d = v
        val px = x * sx; val pz = z * sz
        d[o++] = (tx + px * tc + pz * ts).toRawBits(); d[o++] = (ty + y * sy).toRawBits(); d[o++] = (tz - px * ts + pz * tc).toRawBits()
        d[o++] = (nx * tc + nz * ts).toRawBits(); d[o++] = ny.toRawBits(); d[o++] = (-nx * ts + nz * tc).toRawBits()
        d[o++] = u.toRawBits(); d[o++] = w.toRawBits()
        d[o++] = col; d[o] = srf
        return nv++
    }

    /** Vertex with pre-packed colour words and no placement (terrain). */
    fun raw(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, u: Float, w: Float, c: Int, s: Int) {
        if ((nv + 1) * STRIDE > v.size) v = v.copyOf(v.size * 2)
        var o = nv * STRIDE
        val d = v
        d[o++] = x.toRawBits(); d[o++] = y.toRawBits(); d[o++] = z.toRawBits()
        d[o++] = nx.toRawBits(); d[o++] = ny.toRawBits(); d[o++] = nz.toRawBits()
        d[o++] = u.toRawBits(); d[o++] = w.toRawBits(); d[o++] = c; d[o] = s
        nv++
    }

    fun index(a: Int, b: Int, c: Int) {
        if (ni + 3 > i.size) i = i.copyOf(i.size * 2)
        i[ni++] = a; i[ni++] = b; i[ni++] = c
    }

    // ------------------------------------------------------------------ soup

    // uv mapping for the next quads: corners a b c d take (u0,v1) (u1,v1) (u1,v0) (u0,v0) = bottom-left, bottom-right, top-right, top-left
    private var u0 = -1f; private var v0 = -1f; private var u1 = -1f; private var v1 = -1f
    fun decal(px: Int, py: Int, w: Int, h: Int, size: Float = 1024f) {
        u0 = (px + 0.5f) / size; v0 = (py + 0.5f) / size; u1 = (px + w - 0.5f) / size; v1 = (py + h - 0.5f) / size
    }
    fun noDecal() { u0 = -1f; v0 = -1f; u1 = -1f; v1 = -1f }

    /** Counter-clockwise when seen from outside. */
    fun tri(
        ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cx: Float, cy: Float, cz: Float,
        ua: Float = -1f, va: Float = -1f, ub: Float = -1f, vb: Float = -1f, uc: Float = -1f, vc: Float = -1f,
    ) {
        val px = bx - ax; val py = by - ay; val pz = bz - az
        val qx = cx - ax; val qy = cy - ay; val qz = cz - az
        var nx = py * qz - pz * qy; var ny = pz * qx - px * qz; var nz = px * qy - py * qx
        val l = sqrt(nx * nx + ny * ny + nz * nz)
        if (l < 1e-9f) return
        nx /= l; ny /= l; nz /= l
        index(vert(ax, ay, az, nx, ny, nz, ua, va), vert(bx, by, bz, nx, ny, nz, ub, vb), vert(cx, cy, cz, nx, ny, nz, uc, vc))
    }

    fun quad(
        ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float, dx: Float, dy: Float, dz: Float,
    ) {
        tri(ax, ay, az, bx, by, bz, cx, cy, cz, u0, v1, u1, v1, u1, v0)
        tri(ax, ay, az, cx, cy, cz, dx, dy, dz, u0, v1, u1, v0, u0, v0)
    }

    fun box(cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float, bottom: Boolean = false) {
        val l = cx - hx; val r = cx + hx; val d = cy - hy; val u = cy + hy; val f = cz - hz; val b = cz + hz
        quad(l, d, b, r, d, b, r, u, b, l, u, b)
        quad(r, d, f, l, d, f, l, u, f, r, u, f)
        quad(r, d, b, r, d, f, r, u, f, r, u, b)
        quad(l, d, f, l, d, b, l, u, b, l, u, f)
        quad(l, u, b, r, u, b, r, u, f, l, u, f)
        if (bottom) quad(l, d, f, r, d, f, r, d, b, l, d, b)
    }

    /** Box with chamfered vertical and top edges: catches highlights, reads as a manufactured object. */
    fun bevelBox(cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float, e: Float) {
        val y0 = cy - hy; val y1 = cy + hy
        ring8(cx, cz, hx, hz, e, y0, hx, hz, y1 - e)
        ring8(cx, cz, hx, hz, e, y1 - e, hx - e, hz - e, y1)
        val a = hx - e; val b = hz - e
        // top cap
        val cX = OCT_X; val cZ = OCT_Z
        for (k in 1..6) tri(
            cx + a * cX[0] - sgn(cX[0]) * e * OCT_EX[0], y1, cz + b * cZ[0] - sgn(cZ[0]) * e * OCT_EZ[0],
            cx + a * cX[k] - sgn(cX[k]) * e * OCT_EX[k], y1, cz + b * cZ[k] - sgn(cZ[k]) * e * OCT_EZ[k],
            cx + a * cX[k + 1] - sgn(cX[k + 1]) * e * OCT_EX[k + 1], y1, cz + b * cZ[k + 1] - sgn(cZ[k + 1]) * e * OCT_EZ[k + 1],
        )
    }

    private fun sgn(f: Float) = if (f < 0f) -1f else 1f

    private fun ring8(cx: Float, cz: Float, ax: Float, az: Float, e: Float, y0: Float, bx: Float, bz: Float, y1: Float) {
        for (k in 0 until 8) {
            val m = (k + 1) and 7
            fun x(h: Float, q: Int) = cx + h * OCT_X[q] - sgn(OCT_X[q]) * e * OCT_EX[q]
            fun z(h: Float, q: Int) = cz + h * OCT_Z[q] - sgn(OCT_Z[q]) * e * OCT_EZ[q]
            quad(x(ax, k), y0, z(az, k), x(ax, m), y0, z(az, m), x(bx, m), y1, z(bz, m), x(bx, k), y1, z(bz, k))
        }
    }

    /** Surface of revolution around the vertical axis; profile = r0,y0, r1,y1, ... from bottom to top. */
    fun lathe(cx: Float, cz: Float, profile: FloatArray, sides: Int) {
        val st = 6.2831855f / sides
        for (k in 0 until sides) {
            val c0 = cos(k * st); val s0 = sin(k * st); val c1 = cos((k + 1) * st); val s1 = sin((k + 1) * st)
            var p = 0
            while (p + 3 < profile.size) {
                val r0 = profile[p]; val y0 = profile[p + 1]; val r1 = profile[p + 2]; val y1 = profile[p + 3]
                quad(cx + c1 * r0, y0, cz + s1 * r0, cx + c0 * r0, y0, cz + s0 * r0, cx + c0 * r1, y1, cz + s0 * r1, cx + c1 * r1, y1, cz + s1 * r1)
                p += 2
            }
        }
    }

    /** Surface of revolution around the x axis; profile = x0,r0, x1,r1, ... with x increasing. */
    fun latheX(cy: Float, cz: Float, profile: FloatArray, sides: Int) {
        val st = 6.2831855f / sides
        for (k in 0 until sides) {
            val c0 = cos(k * st); val s0 = sin(k * st); val c1 = cos((k + 1) * st); val s1 = sin((k + 1) * st)
            var p = 0
            while (p + 3 < profile.size) {
                val x0 = profile[p]; val r0 = profile[p + 1]; val x1 = profile[p + 2]; val r1 = profile[p + 3]
                quad(x0, cy + c0 * r0, cz + s0 * r0, x0, cy + c1 * r0, cz + s1 * r0, x1, cy + c1 * r1, cz + s1 * r1, x1, cy + c0 * r1, cz + s0 * r1)
                p += 2
            }
        }
    }

    /** Copies a finished range of [m] with a placement; [tint] replaces the tintable part of its colour. */
    fun append(m: Mesh, firstV: Int, countV: Int, firstI: Int, countI: Int, tr: Float = 1f, tg: Float = 1f, tb: Float = 1f) {
        val base = nv - firstV
        while ((nv + countV) * STRIDE > v.size) v = v.copyOf(v.size * 2)
        while (ni + countI > i.size) i = i.copyOf(i.size * 2)
        val s = m.v; val d = v
        for (k in firstV until firstV + countV) {
            val o = k * STRIDE; var q = nv * STRIDE
            val x = Float.fromBits(s[o]) * sx; val y = Float.fromBits(s[o + 1]) * sy; val z = Float.fromBits(s[o + 2]) * sz
            val nx = Float.fromBits(s[o + 3]); val nz = Float.fromBits(s[o + 5])
            d[q++] = (tx + x * tc + z * ts).toRawBits(); d[q++] = (ty + y).toRawBits(); d[q++] = (tz - x * ts + z * tc).toRawBits()
            d[q++] = (nx * tc + nz * ts).toRawBits(); d[q++] = s[o + 4]; d[q++] = (-nx * ts + nz * tc).toRawBits()
            d[q++] = s[o + 6]; d[q++] = s[o + 7]
            val c = s[o + 8]; val a = (c ushr 24) / 255f
            d[q++] = if (a == 0f) c else pack(
                (c and 255) / 255f * (1f + (tr - 1f) * a), (c shr 8 and 255) / 255f * (1f + (tg - 1f) * a), (c shr 16 and 255) / 255f * (1f + (tb - 1f) * a), 0f,
            )
            d[q] = s[o + 9]
            nv++
        }
        for (k in firstI until firstI + countI) i[ni++] = m.i[k] + base
    }

    /** Overwrites the occlusion byte of all vertices from [from] on with f(x, y, z, normalY) * existing. */
    fun occlude(from: Int, f: (Float, Float, Float, Float) -> Float) {
        for (k in from until nv) {
            val o = k * STRIDE
            val a = (v[o + 9] ushr 24) / 255f * f(Float.fromBits(v[o]), Float.fromBits(v[o + 1]), Float.fromBits(v[o + 2]), Float.fromBits(v[o + 4]))
            v[o + 9] = (v[o + 9] and 0xFFFFFF) or (b(a) shl 24)
        }
    }

    /** Welds corners and averages normals over faces meeting at less than [maxAngleDeg]. Start-up only (allocates). */
    fun smooth(fromV: Int, fromI: Int, maxAngleDeg: Float = 38f) {
        val limit = cos(maxAngleDeg * 0.017453293f)
        val map = HashMap<Long, IntArray>(nv - fromV)   // position -> [count, v...]
        fun key(k: Int): Long {
            val o = k * STRIDE
            val x = Math.round(Float.fromBits(v[o]) * 2000f) + 100000; val y = Math.round(Float.fromBits(v[o + 1]) * 2000f) + 100000; val z = Math.round(Float.fromBits(v[o + 2]) * 2000f) + 100000
            return (x.toLong() shl 42) or (y.toLong() shl 21) or z.toLong()
        }
        for (k in fromV until nv) {
            val h = key(k)
            var a = map[h]
            if (a == null) { a = IntArray(9); map[h] = a }
            if (a[0] + 1 >= a.size) { a = a.copyOf(a.size * 2); map[h] = a }
            a[++a[0]] = k
        }
        val n = nv - fromV
        // area-weighted face normals (soup: three consecutive vertices form a face)
        val w = FloatArray(n)
        for (f in 0 until n / 3) {
            val a = (fromV + f * 3) * STRIDE
            fun c(q: Int, e: Int) = Float.fromBits(v[a + q * STRIDE + e])
            val px = c(1, 0) - c(0, 0); val py = c(1, 1) - c(0, 1); val pz = c(1, 2) - c(0, 2)
            val qx = c(2, 0) - c(0, 0); val qy = c(2, 1) - c(0, 1); val qz = c(2, 2) - c(0, 2)
            val x = py * qz - pz * qy; val y = pz * qx - px * qz; val z = px * qy - py * qx
            val ar = sqrt(x * x + y * y + z * z)
            w[f * 3] = ar; w[f * 3 + 1] = ar; w[f * 3 + 2] = ar
        }
        val nn = FloatArray(n * 3)
        for (k in 0 until n) {
            val o = (fromV + k) * STRIDE
            val x = Float.fromBits(v[o + 3]); val y = Float.fromBits(v[o + 4]); val z = Float.fromBits(v[o + 5])
            var ax = 0f; var ay = 0f; var az = 0f
            val a = map[key(fromV + k)]!!
            for (q in 1..a[0]) {
                val p = a[q] * STRIDE
                val bx = Float.fromBits(v[p + 3]); val by = Float.fromBits(v[p + 4]); val bz = Float.fromBits(v[p + 5])
                if (bx * x + by * y + bz * z >= limit) { val g = w[a[q] - fromV]; ax += bx * g; ay += by * g; az += bz * g }
            }
            val l = 1f / sqrt(ax * ax + ay * ay + az * az + 1e-20f)
            nn[k * 3] = ax * l; nn[k * 3 + 1] = ay * l; nn[k * 3 + 2] = az * l
        }
        for (k in 0 until n) for (e in 0 until 3) v[(fromV + k) * STRIDE + 3 + e] = nn[k * 3 + e].toRawBits()
        // weld identical vertices
        val seen = HashMap<List<Int>, Int>(n)
        val remap = IntArray(n)
        var out = fromV
        for (k in 0 until n) {
            val o = (fromV + k) * STRIDE
            val sig = ArrayList<Int>(STRIDE)
            for (e in 0 until STRIDE) sig.add(if (e in 3..5) Math.round(Float.fromBits(v[o + e]) * 200f) else if (e < 3) Math.round(Float.fromBits(v[o + e]) * 2000f) else v[o + e])
            val at = seen[sig]
            if (at != null) remap[k] = at else {
                seen[sig] = out; remap[k] = out
                if (out != fromV + k) System.arraycopy(v, o, v, out * STRIDE, STRIDE)
                out++
            }
        }
        nv = out
        for (k in fromI until ni) i[k] = remap[i[k] - fromV]
    }

    companion object {
        const val STRIDE = 10
        // octagon corners of a chamfered rectangle, counter-clockwise seen from above (+y), x right, z towards the viewer
        private val OCT_X = floatArrayOf(1f, 1f, 1f, -1f, -1f, -1f, -1f, 1f)
        private val OCT_Z = floatArrayOf(1f, -1f, -1f, -1f, -1f, 1f, 1f, 1f)
        private val OCT_EX = floatArrayOf(0f, 0f, 1f, 1f, 0f, 0f, 1f, 1f)
        private val OCT_EZ = floatArrayOf(1f, 1f, 0f, 0f, 1f, 1f, 0f, 0f)
    }
}

package com.endlessdrive.engine

import com.endlessdrive.core.Road
import com.endlessdrive.core.RoadFrame
import kotlin.math.abs
import kotlin.math.cos
import java.io.DataInputStream
import java.util.zip.InflaterInputStream

/**
 * The land around the road as one continuous function of world position, so the detailed verge mesh, the
 * coarse landscape mesh and everything planted on them agree. One side of the road falls to a lake for
 * long stretches, the other climbs into forest; both end in mountains.
 */
class Terrain {
    private lateinit var road: Road
    private var seed = 0
    /** +1 = the lake lies to the right, -1 = to the left. */
    var lakeSide = -1f
        private set
    private val f = RoadFrame()

    // outputs of [height] / [heightAt]
    var y = 0f; private set
    /** 0..1 weights at the last evaluated point. */
    var forest = 0f; private set
    var fields = 0f; private set
    var town = 0f; private set
    var lake = 0f; private set
    /** 0..1 how much of the eroded range shows here. */
    var mount = 0f; private set
    /** Shift of the range texture for this seed, metres. */
    var offX = 0.0; private set
    var offZ = 0.0; private set
    /** Perpendicular distance to the road (signed, + = right). */
    var lat = 0f; private set

    fun bind(road: Road, seed: Long) {
        this.road = road
        this.seed = (seed xor (seed ushr 32)).toInt() * 31 + 7
        offX = (this.seed and 0x1fff).toDouble(); offZ = ((this.seed ushr 13) and 0x1fff).toDouble()
        lakeSide = if ((this.seed ushr 3) and 1 == 0) -1f else 1f
    }

    // ------------------------------------------------------------------ noise

    private fun hash(x: Int, z: Int): Float {
        var h = x * 374761393 + z * 668265263 + seed * 1274126177
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFFFF) / 16777215f
    }

    /** Value noise with quintic interpolation, 0..1. */
    fun noise(x: Double, z: Double): Float {
        val fx = Math.floor(x); val fz = Math.floor(z)
        val i = fx.toInt(); val j = fz.toInt()
        val u = (x - fx).toFloat(); val v = (z - fz).toFloat()
        val a = u * u * u * (u * (u * 6 - 15) + 10); val b = v * v * v * (v * (v * 6 - 15) + 10)
        val p = hash(i, j); val q = hash(i + 1, j); val r = hash(i, j + 1); val s = hash(i + 1, j + 1)
        return p + (q - p) * a + (r - p) * b + (p - q - r + s) * a * b
    }

    /** Fractal noise, -1..1. */
    private fun fbm(x: Double, z: Double, oct: Int): Float {
        var s = 0f; var amp = 0.5f; var fr = 1.0; var n = 0f
        for (k in 0 until oct) { s += (noise(x * fr + k * 17.3, z * fr - k * 9.1) * 2 - 1) * amp; n += amp; amp *= 0.5f; fr *= 2.03 }
        return s / n
    }

    /** Eroded range (metres), bicubically smooth enough at the 16 m sampling of the height map. */
    private fun range(wx: Double, wz: Double): Float {
        val u = (wx + offX) / CELL; val v = (wz + offZ) / CELL
        val fu = Math.floor(u); val fv = Math.floor(v)
        val i = fu.toInt() and MASK; val j = fv.toInt() and MASK; val i1 = (i + 1) and MASK; val j1 = (j + 1) and MASK
        val a = (u - fu).toFloat(); val b = (v - fv).toFloat()
        val m = MOUNTAIN
        val p = m[j * N + i]; val q = m[j * N + i1]; val r = m[j1 * N + i]; val s = m[j1 * N + i1]
        return (p + (q - p) * a) * (1 - b) + (r + (s - r) * a) * b
    }

    private fun ss(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    // ------------------------------------------------------------------ land use along the road

    private fun kindOf(block: Int): Int {
        if (block <= 0) return FOREST           // every run opens in lakeside forest
        val r = hash(block * 7 + 3, 9173)
        return if (r < 0.42f) FOREST else if (r < 0.72f) FIELDS else TOWN
    }

    private fun landUse(s: Double) {
        val q = s / BLOCK
        val b = Math.floor(q).toInt()
        val t = ss(0.80f, 1f, (q - b).toFloat())
        forest = 0f; fields = 0f; town = 0f
        add(kindOf(b), 1 - t); add(kindOf(b + 1), t)
    }

    private fun add(k: Int, w: Float) { if (k == FOREST) forest += w else if (k == FIELDS) fields += w else town += w }

    private fun lakeAmount(s: Double): Float =
        if (s < 1500.0) 1f - 0f else { val n = noise(s / 620.0, 77.7); ss(0.34f, 0.52f, n + 0.5f * (1f - ss(1500f, 2100f, s.toFloat()))) }

    // ------------------------------------------------------------------ height

    /**
     * Height at world (wx, wz) next to arc length [s] whose road height is [roadY]; [d] is the signed lateral distance.
     * Also sets the land-use weights.
     */
    fun height(wx: Double, wz: Double, s: Double, roadY: Float, d: Float): Float {
        lat = d
        val a = abs(d)
        landUse(s)
        val side = if (d < 0f) -1f else 1f
        val n1 = fbm(wx / 74.0, wz / 74.0, 3)
        val n2 = fbm(wx / 430.0 + 5.5, wz / 430.0, 2)
        val lakeW = if (side == lakeSide) lakeAmount(s) else 0f
        val hillW = (if (side == lakeSide) 0.35f else 0.55f + 0.9f * noise(s / 520.0, 3.3 + side)) * (1f - lakeW) * (1f - 0.55f * town) * (1f - 0.45f * fields)

        // the road bench, then rolling ground, then the climb
        val bench = roadY - 0.22f - (a - 6f).coerceAtLeast(0f) * 0.055f
        val plain = -2.6f + 3.4f * n2 + 1.7f * n1 + 0.10f * roadY
        val rise = (a - 15f).coerceAtLeast(0f)
        var land = plain + hillW * (0.33f * rise * rise / (rise + 26f)) * (1f + 0.30f * n1) * (1f - 0.45f * ss(240f, 700f, a))
        if (land < -4.6f) land = -4.6f + (land + 4.6f) * 0.2f
        // mountains: further back behind the lake
        val foot = (if (side == lakeSide) 900f else 430f) + 170f * n2
        mount = ss(0f, 1f, (a - foot) / 1500f)
        if (mount > 0f) { land = land * (1f - 0.7f * mount) + range(wx, wz) * HEIGHT * mount }
        // lake basin with a wandering shoreline, small islands and a far shore
        if (lakeW > 0f) {
            val shore = 25f + 22f * noise(wz / 70.0, 1.1) + 7f * noise(wz / 19.0, 4.4)
            var basin = ss(shore - 13f, shore + 16f, a) * (1f - ss(foot - 90f, foot + 40f, a))
            val isl = noise(wx / 95.0 + 40.0, wz / 95.0)
            if (a > 110f && isl > 0.80f) basin *= 1f - ss(0.80f, 0.90f, isl) * 0.80f * ss(110f, 160f, a)
            land += (LAKE_Y - 6f - land) * basin * lakeW
            lake = lakeW * basin
        } else lake = 0f
        val t = ss(7.5f, 26f, a)
        y = if (a <= 6.05f) roadY - 0.03f else bench + (land - bench) * t + 0.10f * n1 * ss(6.2f, 8f, a)
        return y
    }

    /** Height at an arbitrary world point; [guess] is an arc length roughly beside it. */
    fun heightAt(wx: Double, wz: Double, guess: Double): Float {
        val s = road.sAtDepth(wz, guess)
        road.frame(s, f)
        return height(wx, wz, s, f.y, ((wx - f.x) * cos(f.heading)).toFloat())
    }

    /** How densely trees grow at the last evaluated point (0..1); [slope] is rise over run there. */
    fun treeDensity(wx: Double, wz: Double, slope: Float): Float {
        val a = abs(lat)
        val patch = noise(wx / 58.0, wz / 58.0) * 0.65f + noise(wx / 21.0, wz / 21.0) * 0.35f
        val cover = forest * 0.95f + fields * 0.16f + town * 0.22f + ss(60f, 170f, a) * (fields + town) * 0.62f
        var d = ss(0.72f - 0.62f * cover, 0.92f - 0.62f * cover, patch)
        d *= ss(LAKE_Y + 0.9f, LAKE_Y + 2.4f, y) * (1f - ss(210f, 330f, y + 60f * (patch - 0.5f))) * (1f - ss(0.75f, 1.15f, slope))
        return d
    }

    companion object {
        const val HEIGHT = 0.66f
        private const val N = 512
        private const val MASK = N - 1
        private const val CELL = 16.0
        private val MOUNTAIN: FloatArray by lazy {
            val raw = checkNotNull(Terrain::class.java.getResourceAsStream("/tex/mountain_h.bin"))
            DataInputStream(raw.buffered(1 shl 16)).use { d ->
                val n = d.readInt(); val peak = d.readFloat()
                check(n == N)
                val b = ByteArray(n * n * 2)
                DataInputStream(InflaterInputStream(d)).readFully(b)
                val out = FloatArray(n * n)
                for (y in 0 until n) { var v = 0; for (x in 0 until n) { val k = y * n + x; v = (v + ((b[k].toInt() and 255) shl 8 or (b[n * n + k].toInt() and 255))) and 0xffff; out[k] = v * peak / 65535f } }
                out
            }
        }
        const val LAKE_Y = -6.2f
        const val BLOCK = 288.0
        const val FOREST = 0
        const val FIELDS = 1
        const val TOWN = 2
    }
}

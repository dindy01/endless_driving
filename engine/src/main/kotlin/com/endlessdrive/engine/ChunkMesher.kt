package com.endlessdrive.engine

import com.endlessdrive.core.Cfg
import com.endlessdrive.core.Rng
import com.endlessdrive.core.Road
import com.endlessdrive.core.RoadFrame
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Growable list of instance records: x y z scale | r g b fade | sin cos yScale accent. */
class Instances(cap: Int) {
    var data = IntArray(cap * STRIDE); private set
    var n = 0
    fun add(x: Float, y: Float, z: Float, scale: Float, r: Float, g: Float, b: Float, fade: Float, sn: Float, cs: Float, ys: Float, accent: Float) {
        if ((n + 1) * STRIDE > data.size) data = data.copyOf(data.size * 2)
        var o = n * STRIDE; val d = data
        d[o++] = x.toRawBits(); d[o++] = y.toRawBits(); d[o++] = z.toRawBits(); d[o++] = scale.toRawBits()
        d[o++] = r.toRawBits(); d[o++] = g.toRawBits(); d[o++] = b.toRawBits(); d[o++] = fade.toRawBits()
        d[o++] = sn.toRawBits(); d[o++] = cs.toRawBits(); d[o++] = ys.toRawBits(); d[o] = accent.toRawBits()
        n++
    }
    fun f(i: Int, k: Int) = Float.fromBits(data[i * STRIDE + k])
    companion object { const val STRIDE = 12 }
}

/** A recycled 32 m piece of road, verge, furniture and plants. */
class Chunk {
    var index = Int.MIN_VALUE
    var generation = -1
    var originX = 0.0; var originZ = 0.0
    /** Bounding circle (chunk-local) and height range, for culling. */
    var cx = 0f; var cz = 0f; var midY = 0f
    val mesh = GpuMesh()
    // index ranges in [mesh]: road, verge, solid props
    var roadN = 0; var landFirst = 0; var landN = 0; var solidFirst = 0; var solidN = 0; var postFirst = 0; var postN = 0
    /** Trees and bushes (level of detail is chosen per frame on the CPU). */
    val trees = Instances(96)
    val treeKind = ByteArray(512)
    /** Grass and flowers: static instance buffer, grouped by kind. */
    val plants = GpuMesh()
    val plantFirst = IntArray(4); val plantN = IntArray(4)
    val lamps = FloatArray(6); var lampCount = 0
}

/** A recycled 256 m slab of landscape out to the mountains, with its far trees. */
class FarChunk {
    var index = Int.MIN_VALUE
    var generation = -1
    var originX = 0.0; var originZ = 0.0
    val mesh = GpuMesh()
    var n = 0
    val trees = GpuMesh()
    val treeFirst = IntArray(Flora.TREES); val treeN = IntArray(Flora.TREES)
    val boats = FloatArray(4 * 4); var boatCount = 0
}

/** GL buffer names, filled in by the renderer. */
class GpuMesh { var vbo = 0; var ibo = 0; var vao = 0; var vao2 = 0 }

/**
 * Builds chunk geometry. Everything is a deterministic function of (road, seed, chunk index), so a chunk
 * can be rebuilt identically at any time (e.g. after the GL context is lost).
 */
class ChunkMesher(private val models: Models) {
    val mesh = Mesh(30000, 60000)
    val plantData = Instances(3000)
    val terrain = Terrain()
    private val byKind = Array(4) { Instances(900) }
    private val farKind = Array(Flora.TREES) { Instances(500) }
    private val f = RoadFrame()
    private val rng = Rng(1)
    private val n = SAMPLES + 1
    private val px = FloatArray(n); private val py = FloatArray(n); private val pz = FloatArray(n)
    private val rx = FloatArray(n); private val rz = FloatArray(n)
    private var ox = 0.0; private var oz = 0.0; private var s0 = 0.0
    private var seed = 0L

    // terrain vertex scratch
    private val gy = FloatArray(96 * 24); private val gx = FloatArray(96 * 24); private val gz = FloatArray(96 * 24)
    private val farY = FloatArray(FAR_CELLS * 2)
    private val gw = IntArray(96 * 24); private val gs = IntArray(96 * 24)

    fun bind(road: Road, seed: Long) { terrain.bind(road, seed); this.seed = seed }

    // ------------------------------------------------------------------ near chunk

    fun build(road: Road, chunk: Chunk, index: Int, q: Quality) {
        val b = mesh
        b.reset()
        s0 = index * LENGTH.toDouble()
        road.frame(s0, f)
        ox = f.x; oz = f.z
        chunk.originX = ox; chunk.originZ = oz; chunk.index = index; chunk.lampCount = 0
        for (j in 0 until n) {
            road.frame(s0 + j * Road.STEP, f)
            px[j] = (f.x - ox).toFloat(); py[j] = f.y; pz[j] = (f.z - oz).toFloat()
            rx[j] = cos(f.heading); rz[j] = sin(f.heading)
        }
        val mid = SAMPLES / 2
        chunk.cx = px[mid]; chunk.cz = pz[mid]; chunk.midY = py[mid]

        // ---- road ribbon: everything painted on it is done in the road shader from (lateral, along)
        val e = Cfg.RAIL_X + 0.18f
        val along = (s0 % 2560.0).toFloat()
        for (j in 0 until n) {
            val sl = slopeAt(j)
            for (k in 0..2) {
                val x = (k - 1) * e
                val l = 1f / sqrt(1f + sl * sl)
                // normal leans back along the slope
                b.vert(px[j] + rx[j] * x, py[j], pz[j] + rz[j] * x, -sl * rz[j] * l, l, sl * rx[j] * l, x, along + j * 2f)
            }
        }
        for (j in 0 until SAMPLES) for (k in 0 until 2) {
            val a = j * 3 + k
            b.index(a, a + 1, a + 4); b.index(a, a + 4, a + 3)
        }
        chunk.roadN = b.ni

        // ---- verge
        chunk.landFirst = b.ni
        verge(road)
        chunk.landN = b.ni - chunk.landFirst

        // ---- rails and furniture
        chunk.solidFirst = b.ni
        rails()
        rng.setSeed(seed * 1000003L + index * 7919L + 17L)
        chunk.trees.n = 0
        for (k in byKind) k.n = 0
        furniture(chunk, index)
        chunk.solidN = b.ni - chunk.solidFirst
        chunk.postFirst = b.ni
        posts()
        chunk.postN = b.ni - chunk.postFirst
        plants(chunk, q)

        plantData.n = 0
        for (k in 0 until 4) {
            chunk.plantFirst[k] = plantData.n; chunk.plantN[k] = byKind[k].n
            val src = byKind[k]
            for (i in 0 until src.n) copy(src, i, plantData)
        }
    }

    private fun copy(a: Instances, i: Int, b: Instances) =
        b.add(a.f(i, 0), a.f(i, 1), a.f(i, 2), a.f(i, 3), a.f(i, 4), a.f(i, 5), a.f(i, 6), a.f(i, 7), a.f(i, 8), a.f(i, 9), a.f(i, 10), a.f(i, 11))

    private fun slopeAt(j: Int): Float {
        val a = if (j == 0) 0 else j - 1; val c = if (j == n - 1) j else j + 1
        return (py[c] - py[a]) / ((c - a) * 2f)
    }

    private fun byte(f: Float) = (f.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

    /** Surface weights for the terrain shader. colour = forest floor, dry grass, gravel, rock; surface = snow, sand, tarmac, occlusion. */
    private fun weights(slot: Int, slope: Float, a: Float, wx: Double, wz: Double) {
        val t = terrain
        val y = t.y
        val n = t.noise(wx / 33.0, wz / 33.0)
        val td = t.treeDensity(wx, wz, slope)
        val rock = ss(0.62f, 0.95f, slope + 0.22f * (n - 0.5f)) * (1f - t.mount)
        val sand = ss(Terrain.LAKE_Y + 1.1f, Terrain.LAKE_Y + 0.2f, y)
        val gravel = 1f - ss(6.6f, 8.0f, a + 0.8f * (n - 0.5f))
        val dry = (t.fields * 0.75f + 0.12f + 0.5f * (n - 0.5f)) * (1f - t.forest * 0.6f)
        gw[slot] = byte(td) or (byte(dry) shl 8) or (byte(gravel) shl 16) or (byte(rock) shl 24)
        gs[slot] = 0 or (byte(sand) shl 8) or (0 shl 16) or (byte(t.mount) shl 24)
    }

    private fun ss(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    private fun verge(road: Road) {
        val rows = SAMPLES / 2 + 1
        val nc = COLS.size
        for (side in SIDES) {
            for (r in 0 until rows) {
                val j = r * 2
                for (c in 0 until nc) {
                    val lat = COLS[c] * side
                    val x = px[j] + rx[j] * lat; val z = pz[j] + rz[j] * lat
                    val k = r * nc + c
                    gx[k] = x; gz[k] = z
                    // close to the road use the exact lateral distance; further out the world-space one, so both meshes agree
                    val near = terrain.height(x + ox, z + oz, s0 + j * 2.0, py[j], lat)
                    gy[k] = if (COLS[c] < 10f) near else {
                        val w = ss(10f, 24f, COLS[c])
                        val g = terrain.heightAt(x + ox, z + oz, s0 + j * 2.0 - lat * 0.0)
                        near + (g - near) * w
                    }
                    if (c == nc - 1) gy[k] -= 5f       // skirt hides the seam with the far landscape
                    val sl = if (c == 0) 0f else abs(gy[k] - gy[k - 1]) / (COLS[c] - COLS[c - 1])
                    weights(k, if (c == nc - 1) 0f else sl, COLS[c], x + ox, z + oz)
                }
            }
            emitGrid(rows, nc, side > 0)
        }
    }

    /** Turns the scratch grid into vertices with smooth normals. */
    private fun emitGrid(rows: Int, nc: Int, flip: Boolean) {
        val b = mesh
        val base = b.nv
        for (r in 0 until rows) for (c in 0 until nc) {
            val k = r * nc + c
            val l = if (c > 0) k - 1 else k; val h = if (c < nc - 1) k + 1 else k
            val u = if (r > 0) k - nc else k; val d = if (r < rows - 1) k + nc else k
            val ax = gx[h] - gx[l]; val ay = gy[h] - gy[l]; val az = gz[h] - gz[l]
            val bx = gx[d] - gx[u]; val by = gy[d] - gy[u]; val bz = gz[d] - gz[u]
            var nx = ay * bz - az * by; var ny = az * bx - ax * bz; var nz = ax * by - ay * bx
            val s = (if (ny < 0) -1f else 1f) / sqrt(nx * nx + ny * ny + nz * nz + 1e-12f)
            nx *= s; ny *= s; nz *= s
            b.raw(gx[k], gy[k], gz[k], nx, ny, nz, 0f, 0f, gw[k], gs[k])
        }
        for (r in 0 until rows - 1) for (c in 0 until nc - 1) {
            val a = base + r * nc + c
            if (flip) { b.index(a, a + 1, a + nc + 1); b.index(a, a + nc + 1, a + nc) } else { b.index(a, a + nc + 1, a + 1); b.index(a, a + nc, a + nc + 1) }
        }
    }

    /** W-beam guard rail, both sides, with posts every 4 m and marker posts every 32 m. */
    private fun rails() {
        val b = mesh
        val x0 = Cfg.RAIL_X + 0.05f
        b.color(0x8b9196); b.surface(0.55f, 0.34f)
        for (side in SIDES) {
            for (face in 0..1) {
                val base = b.nv
                val np = RAIL_Y.size
                for (j in 0 until n) for (k in 0 until np) {
                    val off = RAIL_O[k] - (if (face == 1) -0.006f else 0f)
                    val x = (x0 + off) * side
                    val a = if (k == 0) 0 else k - 1; val c = if (k == np - 1) k else k + 1
                    val dy = RAIL_Y[c] - RAIL_Y[a]; val dox = RAIL_O[c] - RAIL_O[a]
                    val l = 1f / sqrt(dy * dy + dox * dox)
                    val s = if (face == 0) -1f else 1f
                    val nl = s * dy * l * side; val nyy = -s * dox * l * -1f
                    b.surface(0.55f, 0.34f, 0f, if (face == 0) 0.55f + 0.45f * k / (np - 1) else 0.40f)
                    b.vert(px[j] + rx[j] * x, py[j] + RAIL_Y[k], pz[j] + rz[j] * x, rx[j] * nl, nyy, rz[j] * nl)
                }
                for (j in 0 until SAMPLES) for (k in 0 until np - 1) {
                    val a = base + j * np + k
                    b.index(a, a + np, a + np + 1); b.index(a, a + np + 1, a + 1)
                }
            }
        }
    }

    private fun posts() {
        val x0 = Cfg.RAIL_X + 0.05f
        for (side in SIDES) {
            for (j in 0 until SAMPLES step 2) at(Models.RAIL_POST, j, x0 * side, 0f, if (side > 0) 0f else 3.1415927f)
            at(Models.MARKER, 6, (Cfg.RAIL_X + 0.75f) * side, -0.12f, 0f)
        }
    }

    private fun heading(j: Int): Float = kotlin.math.atan2(rz[j], rx[j])

    /** Places a model at lateral [lat]; yaw 0 faces the oncoming driver. */
    private fun at(id: Int, j: Int, lat: Float, dy: Float, yaw: Float, scale: Float = 1f, tr: Float = 1f, tg: Float = 1f, tb: Float = 1f) {
        mesh.place(px[j] + rx[j] * lat, py[j] + dy, pz[j] + rz[j] * lat, yaw - heading(j), scale, scale)
        put(id, tr, tg, tb)
    }

    private fun put(id: Int, tr: Float = 1f, tg: Float = 1f, tb: Float = 1f) {
        mesh.append(models.mesh, models.firstV[id], models.countV[id], models.first[id], models.count[id], tr, tg, tb)
        mesh.identity()
    }

    private var hy = 0f; private var hs = 0f; private var hx = 0f; private var hz = 0f
    /** Ground height and slope at lateral [lat] beside sample [j] (fractional). */
    private fun ground(j: Float, lat: Float) {
        val i = j.toInt().coerceIn(0, SAMPLES - 1); val t = j - i
        val cx = px[i] + (px[i + 1] - px[i]) * t; val cz = pz[i] + (pz[i + 1] - pz[i]) * t
        val ax = rx[i] + (rx[i + 1] - rx[i]) * t; val az = rz[i] + (rz[i + 1] - rz[i]) * t
        hx = cx + ax * lat; hz = cz + az * lat
        val ss = s0 + j * 2.0
        val a = abs(lat)
        val sg = if (lat < 0) -1f else 1f
        if (a < 24f) {
            val ry = py[i] + (py[i + 1] - py[i]) * t
            val near = terrain.height(hx + ox, hz + oz, ss, ry, lat)
            if (a < 10f) { hy = near; hs = 0.06f; return }
            val g = terrain.heightAt(hx + ox, hz + oz, ss)
            hy = near + (g - near) * ss(10f, 24f, a)
        } else hy = terrain.heightAt(hx + ox, hz + oz, ss)
        val y2 = terrain.heightAt(hx + ax * sg * 2.0 + ox, hz + az * sg * 2.0 + oz, ss)
        hs = abs(y2 - hy) / 2f
        terrain.heightAt(hx + ox, hz + oz, ss)
    }

    private fun lakeHere(j: Int): Boolean {
        val s = terrain.lakeSide
        terrain.height(px[j] + rx[j] * 60.0 * s + ox, pz[j] + rz[j] * 60.0 * s + oz, s0 + j * 2.0, py[j], 60f * s)
        return terrain.lake > 0.5f
    }

    private fun furniture(chunk: Chunk, index: Int) {
        terrain.height(ox, oz, s0 + 16.0, py[8], 0f)
        val town = terrain.town; val fields = terrain.fields
        // street lamps: every other chunk in villages, now and then elsewhere
        if (if (town > 0.5f) index % 2 == 0 else index % 9 == 0) {
            val side = if (town > 0.5f) (if ((index / 2) % 2 == 0) 1f else -1f) else 1f
            at(Models.LAMP, 4, (Cfg.RAIL_X + 0.62f) * side, -0.2f, if (side > 0) 3.1415927f else 0f)
            val lx = (Cfg.RAIL_X + 0.62f - 2.35f) * side
            chunk.lamps[0] = px[4] + rx[4] * lx; chunk.lamps[1] = py[4] + 7.68f; chunk.lamps[2] = pz[4] + rz[4] * lx
            chunk.lampCount = 1
        }
        // signs
        signHere = false; lotCount = 0
        if (index > 4 && index % 23 == 11) at(Models.GANTRY, 8, 0f, 0f, 0f)
        else if (rng.chance(0.22f)) {
            val id = when (rng.nextInt(5)) { 0, 1 -> Models.SPEED_SIGN; 2 -> Models.SCENIC_SIGN; 3 -> Models.PARK_SIGN; else -> Models.CURVE_SIGN }
            at(id, 10, Cfg.RAIL_X + 1.35f, -0.25f, -0.06f)
            signHere = true
        }
        val lakeSide = terrain.lakeSide
        val lakeNow = lakeHere(8)
        if (town > 0.5f) {
            for (side in SIDES_F) {
                val water = side == lakeSide && lakeNow
                val rows = if (water) 1 else 2
                for (r in 0 until rows) {
                    if (rng.chance(if (r == 0) 0.16f else 0.35f)) continue
                    val j = 5f + rng.range(0f, 6f)
                    val lat = (if (r == 0) (if (water) 15.5f else rng.range(17.5f, 22f)) else rng.range(35f, 43f)) * side
                    ground(j, lat)
                    if (hy < Terrain.LAKE_Y + 1.3f || hs > 0.5f) continue
                    val k = rng.nextInt(WALLS.size / 3) * 3
                    val id = if (water) (if (rng.chance(0.6f)) Models.BOATHOUSE else Models.HOUSE_A)
                        else if (r == 1 && index % 7 == 3) Models.CHURCH else if (rng.chance(0.55f)) Models.HOUSE_A else Models.HOUSE_B
                    val yaw = -heading(j.toInt()) + (if (side > 0) -1.5707964f else 1.5707964f) + rng.range(-0.18f, 0.18f)
                    mesh.place(hx, hy + (if (hs > 0.15f) 0.45f else 0.15f), hz, yaw + if (rng.chance(0.3f)) 1.5707964f * side else 0f)
                    val white = id == Models.CHURCH
                    reserve(if (white) 9.5f else 7.2f)
                    put(id, if (white) 0.93f else WALLS[k], if (white) 0.92f else WALLS[k + 1], if (white) 0.88f else WALLS[k + 2])
                }
            }
        } else if (fields > 0.5f) {
            val side = -lakeSide
            if (rng.chance(0.16f)) {
                ground(8f, 44f * side)
                if (hs < 0.4f && hy > Terrain.LAKE_Y + 1.5f) { mesh.place(hx, hy + 0.3f, hz, rng.range(-0.5f, 0.5f) - heading(8) + 1.3f); put(Models.BARN, 0.55f, 0.13f, 0.10f); reserve(10f) }
            }
            for (sd in SIDES_F) {
                if (sd == lakeSide && lakeNow) continue
                for (q in 0 until 4) { // fence follows the ground, 8 m per piece
                    val j = q * 4 + 2
                    ground(j.toFloat(), 12.5f * sd); val x = hx; val z = hz; val y = hy
                    mesh.place(x, y, z, -heading(j), 1f, 1f); put(Models.FENCE)
                }
                for (q in 0 until 3) if (rng.chance(0.42f)) {
                    ground(rng.range(0f, 15.9f), rng.range(17f, 48f) * sd)
                    if (hs < 0.35f) { val turn = rng.range(0f, 6.28f); if (!onLot(1f)) { mesh.place(hx, hy - 0.05f, hz, turn); put(Models.BALE) } }
                }
            }
        }
        if (index > 6 && town < 0.3f && rng.chance(0.07f)) {
            val side = if (rng.chance(0.5f)) 1f else -1f
            ground(8f, 13.5f * side)
            if (hs < 0.4f && hy > Terrain.LAKE_Y + 1.5f) { mesh.place(hx, hy - 0.25f, hz, -heading(8) - side * 0.28f); put(Models.BOARD_A + rng.nextInt(3)) }
        }
        // boulders, more by the water
        val rocks = rng.nextInt(4) + (if (lakeNow) 5 else 0)
        for (k in 0 until rocks) {
            val sd = if (lakeNow && k > 2) lakeSide else if (rng.chance(0.5f)) 1f else -1f
            val lat = if (lakeNow && k > 2) rng.range(17f, 42f) else rng.range(8.2f, 40f)
            ground(rng.range(0f, 15.9f), lat * sd)
            if (hy < Terrain.LAKE_Y - 1.2f) continue
            val sc = rng.range(0.25f, 1f).let { it * it } * 1.7f + 0.25f
            val turn = rng.range(0f, 6.28f); val flat = rng.range(0.7f, 1.05f); val id = if (rng.chance(0.5f)) Models.ROCK_A else Models.ROCK_B
            if (onLot(sc)) continue
            mesh.place(hx, hy - sc * 0.22f, hz, turn, sc, sc * flat)
            put(id)
        }
    }

    private var signHere = false

    // ground taken by this chunk's buildings: x, z, radius
    private val lots = FloatArray(3 * 6); private var lotCount = 0
    private fun reserve(radius: Float) {
        if (lotCount == 6) return
        val o = lotCount++ * 3
        lots[o] = hx; lots[o + 1] = hz; lots[o + 2] = radius
    }

    /** True if something [reach] metres wide at (hx, hz) would grow into a building. */
    private fun onLot(reach: Float): Boolean {
        for (i in 0 until lotCount) {
            val o = i * 3; val dx = hx - lots[o]; val dz = hz - lots[o + 1]; val r = lots[o + 2] + reach
            if (dx * dx + dz * dz < r * r) return true
        }
        return false
    }

    private fun plants(chunk: Chunk, q: Quality) {
        // ---- trees on a jittered grid, thinned by the terrain's density field
        val step = 5.6f / sqrt(q.scenery)
        var a = 9.4f
        while (a < 60f) {
            var s = rng.range(0f, step)
            while (s < 32f) {
                for (side in SIDES_F) {
                    val lat = (a + rng.range(-0.45f, 0.45f) * step) * side
                    val j = ((s + rng.range(-0.4f, 0.4f) * step) / 2f).coerceIn(0f, 15.99f)
                    val u = rng.nextFloat(); val v = rng.nextFloat(); val w = rng.nextFloat(); val yaw = rng.range(0f, 6.28f)
                    if (abs(lat) < 9f || chunk.trees.n >= chunk.treeKind.size) continue
                    if (signHere && lat > 0f && lat < 15f && j < 11.5f) continue           // keep the sign readable from the road
                    ground(j, lat)
                    var d = terrain.treeDensity(hx + ox, hz + oz, hs)
                    if (abs(lat) < 15f) d *= 0.55f                              // keep the verge open
                    if (terrain.town > 0.5f && abs(lat) < 46f) d *= 0.35f
                    if (terrain.fields > 0.5f && abs(lat) < 50f) d *= 0.4f
                    if (u > d) { if (u < d + 0.10f && hy > Terrain.LAKE_Y + 0.8f && abs(lat) > 9.5f && !onLot(0.5f)) tree(chunk, Flora.BUSH, v, w, yaw); continue }
                    val conifer = 0.30f + 0.62f * terrain.forest
                    val edge = if (hy < Terrain.LAKE_Y + 5f) 0.25f else 0f
                    val kind = if (v < conifer - edge) (if (w < 0.62f) Flora.SPRUCE else Flora.FIR) else (if (w < 0.62f) Flora.BIRCH else Flora.MAPLE)
                    val size = rng.nextFloat(); val tint = rng.nextFloat()
                    if (!onLot(2.6f)) tree(chunk, kind, size, tint, yaw)
                }
                s += step
            }
            a += step
        }
        // ---- grass: dense at the verge, thinning outwards
        if (q.grass <= 0f) return
        val area = 1700 * q.grass
        for (k in 0 until area.toInt()) {
            val side = if (rng.chance(0.5f)) 1f else -1f
            val t = rng.nextFloat()
            val lat = 6.5f + 21f * t * (0.35f + 0.65f * t)
            val j = rng.range(0f, 15.99f)
            val v = rng.nextFloat(); val w = rng.nextFloat(); val yaw = rng.range(0f, 6.28f)
            groundFast(j, lat * side)
            if (hy < Terrain.LAKE_Y + 0.5f) continue
            val clump = terrain.noise((hx + ox) / 5.0, (hz + oz) / 5.0)
            if (lat < 7.4f && w > 0.25f) continue
            val fl = terrain.noise((hx + ox) / 17.0 + 90, (hz + oz) / 17.0)
            val kind = if (fl > 0.62f && v < 0.42f && lat > 7.6f) 2
                else if (terrain.forest > 0.5f && lat > 12f && v < 0.30f) 3
                else if (v < 0.22f + 0.38f * terrain.fields) 1 else 0
            val sc = (0.55f + 0.75f * clump) * (0.8f + 0.4f * w) * (if (terrain.town > 0.5f && lat > 8f) 0.6f else 1f)
            val dry = terrain.fields * 0.75f + 0.12f
            val shade = 0.85f + 0.3f * w
            // same greens as the ground they grow from; flowers pick a drift colour
            val accent = if (kind == 2) (if (terrain.noise((hx + ox) / 60.0, 5.0) > 0.5f) 4f else if (w < 0.6f) 5f else 6f) else 7f
            byKind[kind].add(hx, hy - 0.04f, hz, sc, (0.315f + 0.215f * dry) * shade, (0.385f + 0.075f * dry) * shade, (0.215f + 0.085f * dry) * shade, 1f, sin(yaw), cos(yaw), 0.85f + 0.5f * v, accent)
        }
    }

    /** Verge height without slope (grass only). */
    private fun groundFast(j: Float, lat: Float) {
        val i = j.toInt().coerceIn(0, SAMPLES - 1); val t = j - i
        val ax = rx[i] + (rx[i + 1] - rx[i]) * t; val az = rz[i] + (rz[i + 1] - rz[i]) * t
        hx = px[i] + (px[i + 1] - px[i]) * t + ax * lat; hz = pz[i] + (pz[i + 1] - pz[i]) * t + az * lat
        // interpolate exactly like the verge mesh does, so blades never float or sink
        val r = (j / 2f).toInt().coerceIn(0, SAMPLES / 2 - 1) * 2; val u = (j - r) / 2f
        val al = abs(lat); val sg = if (lat < 0) -1f else 1f
        var c = 0; while (c < COLS.size - 2 && COLS[c + 1] < al) c++
        val w = (al - COLS[c]) / (COLS[c + 1] - COLS[c])
        val p00 = vergeY(r, COLS[c] * sg); val p01 = vergeY(r, COLS[c + 1] * sg); val p10 = vergeY(r + 2, COLS[c] * sg); val p11 = vergeY(r + 2, COLS[c + 1] * sg)
        hy = (p00 * (1 - w) + p01 * w) * (1 - u) + (p10 * (1 - w) + p11 * w) * u
    }

    // tiny cache of verge vertex heights: grass asks for the same corners over and over
    private val vy = FloatArray(17 * 32); private val vyKey = LongArray(17 * 32) { Long.MIN_VALUE }
    private fun vergeY(j: Int, lat: Float): Float {
        var c = 0; while (COLS[c] != abs(lat)) c++
        val slot = j * 32 + c * 2 + (if (lat > 0) 1 else 0)
        val key = java.lang.Double.doubleToRawLongBits(s0) * 31 + seed
        if (vyKey[slot] != key) {
            val x = px[j] + rx[j] * lat; val z = pz[j] + rz[j] * lat
            val near = terrain.height(x + ox, z + oz, s0 + j * 2.0, py[j], lat)
            vy[slot] = if (abs(lat) < 10f) near else near + (terrain.heightAt(x + ox, z + oz, s0 + j * 2.0) - near) * ss(10f, 24f, abs(lat))
            vyKey[slot] = key
        }
        return vy[slot]
    }

    private fun tree(chunk: Chunk, kind: Int, v: Float, w: Float, yaw: Float) {
        val i = chunk.trees.n
        chunk.treeKind[i] = kind.toByte()
        val sc = if (kind == Flora.BUSH) 0.7f + 0.9f * v * v else 0.62f + 0.62f * v
        add(chunk.trees, kind, hx, hy - 0.1f, hz, sc, 0.88f + 0.28f * w, w, v, yaw)
    }

    private fun add(to: Instances, kind: Int, x: Float, y: Float, z: Float, sc: Float, ys: Float, w: Float, v: Float, yaw: Float) =
        put(to, kind, x, y, z, sc, ys, w, sin(yaw), cos(yaw))

    /** [cx], [cz]: sine and cosine of the yaw, or for distant trees the ground normal (length < 0.95 tells them apart). */
    private fun put(to: Instances, kind: Int, x: Float, y: Float, z: Float, sc: Float, ys: Float, w: Float, cx: Float, cz: Float) {
        val k = kind.coerceAtMost(4) * 6
        val t = w
        to.add(
            x, y, z, sc,
            LEAF[k] + (LEAF[k + 3] - LEAF[k]) * t, LEAF[k + 1] + (LEAF[k + 4] - LEAF[k + 1]) * t, LEAF[k + 2] + (LEAF[k + 5] - LEAF[k + 2]) * t, 1f,
            cx, cz, ys, kind.coerceAtMost(3).toFloat(),
        )
    }

    // ------------------------------------------------------------------ far landscape

    /** Road frame that also works behind the start line: the road is simply continued straight backwards. */
    private fun frame(road: Road, s: Double, f: RoadFrame) {
        if (s >= 0) { road.frame(s, f); return }
        road.frame(0.0, f)
        f.x += sin(f.heading) * s; f.z -= cos(f.heading) * s
    }

    fun buildFar(road: Road, chunk: FarChunk, index: Int, q: Quality) {
        val b = mesh
        b.reset()
        val base = index * FAR_LENGTH.toDouble()
        frame(road, base, f)
        ox = f.x; oz = f.z
        chunk.originX = ox; chunk.originZ = oz; chunk.index = index
        val rows = FAR_ROWS + 1; val nc = FAR_COLS.size
        for (side in SIDES) {
            for (r in 0 until rows) {
                val s = base + r * (FAR_LENGTH / FAR_ROWS).toDouble()
                frame(road, s, f)
                val cx = f.x; val cz = f.z; val ry = f.y; val ch = cos(f.heading)
                for (c in 0 until nc) {
                    val k = r * nc + c
                    val dx = FAR_COLS[c] * side
                    val d = dx * ch
                    val y = terrain.height(cx + dx, cz, s, ry, d)
                    gx[k] = (cx + dx - ox).toFloat(); gz[k] = (cz - oz).toFloat()
                    gy[k] = y
                    val a = abs(d)
                    val sl = if (c == 0) 0f else abs(gy[k] - gy[k - 1]) / (FAR_COLS[c] - FAR_COLS[c - 1])
                    weights(k, sl, a, cx + dx, cz)
                    if (a < 5f) gs[k] = gs[k] or (255 shl 16)
                    if (a < 50f) gy[k] = y - 1.6f          // hidden under the detailed verge
                }
            }
            System.arraycopy(gy, 0, farY, if (side > 0) FAR_CELLS else 0, rows * nc)
            emitGrid(rows, nc, side > 0)
        }
        chunk.n = b.ni

        // ---- trees beyond the verge: impostors, spacing grows with distance
        rng.setSeed(seed * 7368787L + index * 104729L)
        for (k in farKind) k.n = 0
        var a = 60f
        while (a < 1250f) {
            val step = (7.2f + a * 0.013f) / sqrt(q.scenery)
            var s = 0f
            while (s < FAR_LENGTH) {
                for (side in SIDES_F) {
                    val jx = (a + rng.range(-0.45f, 0.45f) * step) * side; val js = s + rng.range(-0.45f, 0.45f) * step
                    val u = rng.nextFloat(); val v = rng.nextFloat(); val w = rng.nextFloat(); val g = rng.nextFloat()
                    val ss = base + js.coerceIn(0f, FAR_LENGTH.toFloat())
                    frame(road, ss, f)
                    val dx = jx / cos(f.heading)
                    if (abs(dx) >= FAR_COLS[FAR_COLS.size - 1]) continue     // a sharp bend throws the far side off the grid
                    val x = f.x + dx
                    val y = terrain.height(x, f.z, ss, f.y, jx)
                    if (y < Terrain.LAKE_Y + 0.8f) continue
                    val rz0 = f.z; val ry0 = f.y
                    val y2 = terrain.height(x + 6.0 * side, rz0, ss, ry0, jx + 6f * side)
                    val sl = abs(y2 - y) / 6f
                    terrain.height(x, rz0, ss, ry0, jx)
                    if (u > terrain.treeDensity(x, rz0, sl)) continue
                    val conifer = 0.42f + 0.40f * terrain.forest + 0.25f * ss(20f, 90f, y)
                    val kind = if (v < conifer) (if (w < 0.6f) Flora.SPRUCE else Flora.FIR) else (if (w < 0.6f) Flora.BIRCH else Flora.MAPLE)
                    // stand on the coarse mesh that is actually drawn, lit like the slope under them
                    val along = js.coerceIn(0f, FAR_LENGTH - 0.01f) / (FAR_LENGTH / FAR_ROWS); val r0 = along.toInt(); val fr = along - r0
                    val out = abs(dx); var c0 = 0; while (FAR_COLS[c0 + 1] < out) c0++
                    val wide = FAR_COLS[c0 + 1] - FAR_COLS[c0]; val fc = (out - FAR_COLS[c0]) / wide
                    val at = (if (side > 0f) FAR_CELLS else 0) + r0 * nc + c0
                    val y00 = farY[at]; val y01 = farY[at + 1]; val y10 = farY[at + nc]; val y11 = farY[at + nc + 1]
                    val gyAt = (y00 * (1 - fc) + y01 * fc) * (1 - fr) + (y10 * (1 - fc) + y11 * fc) * fr
                    val nx = -((y01 - y00) * (1 - fr) + (y11 - y10) * fr) / wide * side
                    val nz = ((y10 - y00) * (1 - fc) + (y11 - y01) * fc) / (FAR_LENGTH / FAR_ROWS)
                    val nl = 0.9f / sqrt(nx * nx + nz * nz + 1f)
                    put(farKind[kind], kind, (x - ox).toFloat(), min(y, gyAt) - 0.4f - a * 0.0015f, (rz0 - oz).toFloat(), (0.50f + 0.95f * g * g + 0.12f * v) * (1f + a * 0.0004f), 0.9f + 0.25f * u, g, nx * nl, nz * nl)
                }
                s += step
            }
            a += step
        }
        plantData.n = 0
        for (k in 0 until Flora.TREES) {
            chunk.treeFirst[k] = plantData.n; chunk.treeN[k] = farKind[k].n
            for (i in 0 until farKind[k].n) copy(farKind[k], i, plantData)
        }
        // ---- a sail or two
        chunk.boatCount = 0
        for (k in 0 until 3) {
            val s = base + rng.range(20f, 236f); val d = rng.range(110f, 420f) * terrain.lakeSide; val yaw = rng.range(0f, 6.28f); val go = rng.chance(0.5f)
            frame(road, s, f)
            val x = f.x + d / cos(f.heading)
            if (go && terrain.height(x, f.z, s, f.y, d) < Terrain.LAKE_Y - 2.5f && chunk.boatCount < 4) {
                val o = chunk.boatCount++ * 4
                chunk.boats[o] = (x - ox).toFloat(); chunk.boats[o + 1] = (f.z - oz).toFloat(); chunk.boats[o + 2] = yaw; chunk.boats[o + 3] = 0.9f + 0.3f * rng.nextFloat()
            }
        }
    }

    companion object {
        const val SAMPLES = 16
        const val LENGTH = SAMPLES * 2f
        const val FAR_LENGTH = 256
        const val FAR_ROWS = 16
        private const val FAR_CELLS = 17 * 64
        private val COLS = floatArrayOf(Cfg.RAIL_X + 0.12f, 6.8f, 7.8f, 9.2f, 11.2f, 14f, 17.5f, 21.5f, 26f, 31.5f, 38f, 46f, 55f, 64f, 64.5f)
        private val FAR_COLS = floatArrayOf(
            0f, 4f, 9f, 26f, 48f, 62f, 74f, 88f, 104f, 124f, 148f, 176f, 210f, 250f, 296f, 350f, 412f, 470f, 530f, 590f, 650f, 710f, 770f, 830f, 890f, 940f, 990f, 1050f, 1120f, 1190f, 1260f, 1330f,
            1400f, 1480f, 1560f, 1640f, 1720f, 1800f, 1880f, 1960f, 2040f, 2120f, 2200f, 2290f, 2380f, 2480f, 2580f, 2700f, 2850f, 3050f, 3300f,
        )
        // rail profile, bottom to top: height and depth towards the verge (0 = closest to the road)
        private val RAIL_Y = floatArrayOf(0.400f, 0.425f, 0.465f, 0.500f, 0.535f, 0.555f, 0.590f, 0.625f, 0.665f, 0.700f, 0.712f)
        private val RAIL_O = floatArrayOf(0.055f, 0.012f, 0.000f, 0.012f, 0.055f, 0.066f, 0.055f, 0.012f, 0.000f, 0.022f, 0.055f)

        /** Falun red, ochre, white, slate blue, forest green, mustard (sRGB). */
        private val WALLS = floatArrayOf(
            0.52f, 0.13f, 0.10f, 0.80f, 0.60f, 0.27f, 0.90f, 0.89f, 0.85f, 0.35f, 0.45f, 0.53f, 0.50f, 0.12f, 0.10f, 0.88f, 0.86f, 0.80f, 0.42f, 0.47f, 0.36f,
        )
        /** Foliage tint ranges per kind (sRGB): spruce, fir, birch, maple, bush. */
        private val SIDES = intArrayOf(-1, 1); private val SIDES_F = floatArrayOf(-1f, 1f)
        private val LEAF = floatArrayOf(
            0.27f, 0.36f, 0.24f, 0.34f, 0.42f, 0.26f,
            0.23f, 0.34f, 0.27f, 0.30f, 0.40f, 0.30f,
            0.315f, 0.375f, 0.215f, 0.40f, 0.425f, 0.235f,
            0.245f, 0.325f, 0.195f, 0.33f, 0.385f, 0.215f,
            0.25f, 0.325f, 0.20f, 0.33f, 0.38f, 0.22f,
        )
    }
}

package com.endlessdrive.desktop

import com.endlessdrive.core.Cfg
import com.endlessdrive.core.Ev
import com.endlessdrive.core.Kind
import com.endlessdrive.core.World
import com.endlessdrive.engine.Quality
import com.endlessdrive.engine.Renderer
import com.endlessdrive.engine.Synth
import org.lwjgl.BufferUtils
import org.lwjgl.opengles.GLES30
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Headless preview: plays the real simulation with a look-ahead driver and renders it with the real renderer.
 *
 *   shots DIR [scene,scene...]         PNG per scene
 *   seq DIR scene N                    N consecutive 60 Hz frames (flicker checks)
 *   film OUT.mp4 part [every]          one part of the gameplay film, 60 fps (needs ffmpeg); every = 10 for a quick preview
 *   filmsound OUT.wav                  the soundtrack of the whole film
 *   sound OUT.wav seconds             the synthesised soundtrack of a full drive through all weathers
 *   perf                               CPU cost, allocations, draw calls, triangles, retry time
 *   look DIR scene name:back,lat,up,ahead,lat,up,fov ...   the same scene through a free camera
 * Options: -Dw= -Dh= -Dq=0|1|2 -Dseed=
 */
private val W = Integer.getInteger("w", 1280)
private val H = Integer.getInteger("h", 592)
private val QUALITY = Quality.of(Integer.getInteger("q", 2))
private val SEED = java.lang.Long.getLong("seed", 21L)
/** The same preset with another number of MSAA samples (-Dmsaa=): averaging moving sub-frames smooths edges by itself. */
private val FILMQ = QUALITY.let { q -> Integer.getInteger("msaa")?.let { Quality(q.name, q.drawDistance, q.shadowRes, it, q.post, q.reflectionRes, q.particles, q.scenery, q.grass, q.grassDistance, q.treeLod, q.rainDrops, q.maxHeight) } ?: q }
private const val DT = 1f / 60f

/** Drives like a decent human: looks ahead, changes lanes smoothly, holds a line slightly off centre. */
class Driver {
    private var lane = 1
    fun steer(w: World): Float {
        val look = w.speed * 1.7f + 25f
        var n0 = 1e9f; var n1 = 1e9f
        for (i in 0 until w.traffic.count) {
            val o = w.traffic.get(i)
            if (!o.alive || o.lane < 0) continue
            val ds = (o.s - w.s).toFloat() + o.halfL + Cfg.PLAYER_HALF_L
            if (ds < 0f || ds > look) continue
            if (o.lane == 0) n0 = minOf(n0, ds) else n1 = minOf(n1, ds)
        }
        if (n0 != n1) lane = if (n0 > n1) 0 else 1
        val target = if (lane == 0) -1.45f else 1.45f
        val drift = -Cfg.DRIFT_K * w.road.curvature(w.s) * w.speed * w.speed
        return ((target - w.x) * 0.8f - drift / 7f).coerceIn(-1f, 1f)
    }
}

/** Writes 16-bit stereo WAV. */
class Wav(private val file: File) {
    private val data = java.io.ByteArrayOutputStream()
    private val block = ShortArray(4096)
    private var owed = 0.0
    /** Renders the sound of one simulated step. */
    fun step(synth: Synth) {
        owed += Synth.RATE * DT.toDouble(); val n = owed.toInt(); owed -= n
        synth.render(block, n)
        for (i in 0 until n * 2) { data.write(block[i].toInt() and 255); data.write(block[i].toInt() shr 8) }
    }
    fun close() {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data.size()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(Synth.RATE).putInt(Synth.RATE * 4).putShort(4).putShort(16)
            .put("data".toByteArray()).putInt(data.size())
        file.outputStream().use { it.write(b.array()); data.writeTo(it) }
    }
}

private fun soundtrack(out: String, seconds: Float) {
    val w = World(); val d = Driver(); val synth = Synth(); val wav = Wav(File(out))
    w.enterAttract(SEED)
    val t0 = System.nanoTime()
    for (i in 0 until (seconds * 60).toInt()) {
        val t = i / 60f
        if (i == 240) w.startRun(SEED)
        synth.driving = w.state != World.ATTRACT
        w.update(DT, if (w.state == World.RUNNING) d.steer(w) else 0f, t in 20f..21.2f, t in 14f..14.1f || t in 30f..30.1f)
        if (t in 36f..36.02f) w.forceEnvTime(3 * Cfg.ENV_PHASE_S + 30f)
        if (w.state == World.OVER) w.revive()
        synth.follow(w, w.events); wav.step(synth)
    }
    wav.close()
    println("audio: %.1f%% of one desktop core".format((System.nanoTime() - t0) / 1e7 / seconds))
}

class Stage(w: Int, h: Int, quality: Quality) {
    val renderer = Renderer(quality).apply { adaptive = false }
    val world = World()
    private val driver = Driver()

    init {
        EsGl.context(w, h)
        println("GL: " + GLES30.glGetString(GLES30.GL_RENDERER) + " / " + GLES30.glGetString(GLES30.GL_VERSION))
        renderer.init(EsGl())
        renderer.resize(w, h)
    }

    /** Advances the simulation without drawing. */
    fun skip(seconds: Float, nitro: Boolean = false) = repeat((seconds * 60).toInt()) { step(nitro) }

    fun step(nitro: Boolean = false, brake: Boolean = false) {
        world.update(DT, if (world.state == World.RUNNING) driver.steer(world) else 0f, brake, nitro)
        if (world.state == World.OVER) world.revive()
    }

    fun draw(n: Int = 1, nitro: Boolean = false, brake: Boolean = false) = repeat(n) { step(nitro, brake); renderer.draw(world, DT) }

    /** Sets up a named situation, leaving the next frames ready to be drawn. */
    fun scene(name: String) {
        val p = Cfg.ENV_PHASE_S
        fun run(seconds: Float, env: Float?) { world.startRun(SEED); if (env != null) world.forceEnvTime(env); skip(seconds); if (env != null) world.forceEnvTime(env) }
        when (name) {
            "menu" -> { world.enterAttract(SEED); skip(3f); draw(1) }
            "start" -> run(2.5f, null)
            "day" -> run(17f, null)
            "day2" -> run(33f, 30f)
            "field" -> run(52f, 30f)
            "town" -> run(78f, 30f)
            "nitro" -> { run(26f, null); skip(0.6f, true); warm(40) }
            "brake" -> { run(20f, null); repeat(14) { step(brake = true) }; warm(20) }
            "dusk" -> run(24f, p + 25f)
            "dusk2" -> run(61f, p + 40f)
            "night" -> run(30f, 2 * p + 25f)
            "night2" -> run(78f, 2 * p + 40f)
            "rain" -> run(36f, 3 * p + 25f)
            "rain2" -> run(64f, 3 * p + 40f)
            "works" -> {
                run(9f, null); world.traffic.clearAll(); world.traffic.spawningEnabled = false; world.x = Cfg.LANE_RIGHT_X
                world.traffic.placeForTest(Kind.SIGN, 0, world.s + 22.0); for (k in 0..3) world.traffic.placeForTest(Kind.CONE, 0, world.s + 27.0 + k * 3)
                world.traffic.placeForTest(Kind.BARRIER, 0, world.s + 41.0); world.traffic.placeForTest(Kind.TRUCK, 1, world.s + 52.0, 12f); world.traffic.placeForTest(Kind.VAN, 0, world.s + 62.0, 0f).hazard = true
            }
            "cars" -> {
                run(9f, null); world.traffic.clearAll(); world.traffic.spawningEnabled = false; world.x = 1.6f
                for (k in 0..4) { val o = world.traffic.placeForTest(Kind.CAR, 0, world.s + 5.0 + k * 7.5, world.speed); o.id = k; o.color = (k * 3 + 1) % 8 }
                world.traffic.placeForTest(Kind.TRUCK, 1, world.s + 20.0, world.speed); world.traffic.placeForTest(Kind.VAN, 1, world.s + 34.0, world.speed)
            }
            "crash" -> {
                run(12f, null); world.traffic.placeForTest(Kind.CAR, if (world.x < 0) 0 else 1, world.s + 10.0, 6f)
                var n = 0
                while (world.state == World.RUNNING && n++ < 300) { world.update(DT, 0f, false, false) }
                repeat(12) { world.update(DT, 0f, false, false) }; warm(1)
            }
            else -> error("unknown scene $name")
        }
    }

    /** Lets smoothed renderer state (camera, boost blend) settle: one real draw per few simulated ones. */
    private fun warm(frames: Int) = repeat(2) { renderer.draw(world, DT * frames / 2) }

    private val buf = BufferUtils.createByteBuffer(w * h * 4)
    private val iw = w; private val ih = h
    fun pixels(into: ByteArray) {
        GLES30.glReadPixels(0, 0, iw, ih, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        buf.get(into).rewind()
    }

    fun save(f: File) {
        GLES30.glReadPixels(0, 0, iw, ih, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        val img = BufferedImage(iw, ih, BufferedImage.TYPE_INT_RGB)
        val px = IntArray(iw)
        for (y in 0 until ih) {
            for (x in 0 until iw) { val i = (y * iw + x) * 4; px[x] = (buf.get(i).toInt() and 255 shl 16) or (buf.get(i + 1).toInt() and 255 shl 8) or (buf.get(i + 2).toInt() and 255) }
            img.setRGB(0, ih - 1 - y, iw, 1, px, 0, iw)
        }
        f.parentFile?.mkdirs()
        ImageIO.write(img, "png", f)
    }
}

val SCENES = listOf("menu", "start", "day", "day2", "field", "town", "nitro", "brake", "dusk", "dusk2", "night", "night2", "rain", "rain2", "works", "cars", "crash")

fun main(args: Array<String>) {
    if (args.getOrNull(0) == "sound") { soundtrack(args[1], args[2].toFloat()); return }
    if (args.getOrNull(0) == "filmsound") { reelSound(args[1]); return }
    if (args.getOrNull(0) == "trailersound") { trailerSound(args[1], args.getOrElse(2) { "all" }.split(",")); return }
    if (args.getOrNull(0) == "dry") { dry(args.getOrNull(1)?.split(",")); return }
    val st = Stage(W, H, FILMQ)
    when (args.getOrElse(0) { "shots" }) {
        "shots" -> for (s in args.getOrNull(2)?.split(",") ?: SCENES) {
            val t = System.nanoTime()
            st.scene(s); st.draw(3); st.save(File(args[1], "$s.png"))
            println("$s  %.1fs  draws=${st.renderer.drawCalls} tris=${st.renderer.triangles} ${st.renderer.passTriangles.joinToString("/")}".format((System.nanoTime() - t) / 1e9))
        }
        "look" -> { st.scene(args[2]); for (a in args.drop(3)) { st.renderer.freeCamera = a.substringAfter(':').split(',').map { it.toFloat() }.toFloatArray(); repeat(2) { st.renderer.draw(st.world, 0f) }; st.save(File(args[1], a.substringBefore(':') + ".png")) } }
        "seq" -> { st.scene(args[2]); for (i in 0 until args[3].toInt()) { st.draw(1); st.save(File(args[1], "%s_%03d.png".format(args[2], i))) } }
        "film" -> film(st, args[1], args[2].toInt(), args.getOrElse(3) { "1" }.toInt())
        "perf" -> perf(st)
        "scout" -> scout(st, args[1], args[2].split(",").map { it.toFloat() }, args[3].toFloat())
        "trailer" -> trailer(st, args[1], args[2].split(","), args.getOrElse(3) { "1" }.toInt(), args.getOrElse(4) { "1" }.toInt(), args.getOrElse(5) { "1" }.toInt())
    }
}

/** The stunts without pictures: what happens when in every shot. */
private fun dry(names: List<String>?) {
    val tr = Trailer(World())
    for (s in TRAILER + UPRIGHT) {
        if (names != null && s.name !in names) continue
        tr.begin(s); val log = StringBuilder()
        for (i in 0 until s.frames * 8) {
            tr.advance(Trailer.DT / 8); val e = tr.world.events; val at = " %.2f".format(tr.t)
            if (e and Ev.NEAR_MISS != 0) log.append("$at near"); if (e and Ev.CRASH != 0) log.append("$at CRASH"); if (e and Ev.COIN != 0) log.append("$at coin")
            if (e and Ev.SHIELD_BREAK != 0) log.append("$at smash"); if (e and Ev.NITRO != 0) log.append("$at nitro")
        }
        println("%-7s %3.0f km/h  x=%.2f  sim=%.2f %s".format(s.name, tr.world.speed * 3.6f, tr.world.x, tr.sim, "$log | score ${tr.world.score} near ${tr.world.nearMisses} best x${tr.world.combo.best}"))
    }
}

/** The game's own engine and effects for every shot (no music), one file each, plus the times of what happens in them. */
private fun trailerSound(dir: String, names: List<String>) {
    val tr = Trailer(World()); val log = StringBuilder()
    for (s in (TRAILER + UPRIGHT + ICON).filter { q -> names.any { it == q.name || it == "all" } }) {
        val synth = Synth(); synth.music = false; synth.driving = true
        tr.begin(s)
        val warm = Wav(File("/dev/null")); repeat(180) { synth.follow(tr.world, 0); warm.step(synth) }
        val wav = Wav(File(dir, s.name + ".wav"))
        for (i in 0 until s.frames) {
            var e = 0
            repeat(8) { tr.advance(Trailer.DT / 8); e = e or tr.world.events }
            if (e != 0) log.append("${s.name} $i $e\n")
            synth.follow(tr.world, e); wav.step(synth)
        }
        wav.close()
    }
    File(dir, "events.txt").writeText(log.toString())
}

/** Location scouting for the trailer: the game's view after each number of seconds. */
private fun scout(st: Stage, dir: String, at: List<Float>, env: Float) {
    val tr = Trailer(st.world)
    for (a in at) { tr.begin(Trailer.Shot("scout", 1, SEED, a, env)); repeat(3) { st.renderer.draw(st.world, 0.5f) }; st.save(File(dir, "s%d_%03d.png".format(SEED, a.toInt()))) }
}

/**
 * Shots of the trailer, one lossless-looking file each. The film's motion blur is real: every frame averages (in linear light)
 * the first [open] of [sub] simulated and rendered steps. [every] > 1 skips frames for a quick preview.
 */
private fun trailer(st: Stage, dir: String, names: List<String>, every: Int, sub: Int, open: Int) {
    val toLin = IntArray(256) { (Math.pow(it / 255.0, 2.2) * 65535 + 0.5).toInt() }
    val toByte = ByteArray(65536) { (Math.pow(it / 65535.0, 1 / 2.2) * 255 + 0.5).toInt().toByte() }
    val frame = ByteArray(W * H * 4); val sum = IntArray(W * H * 3); val rgb = ByteArray(W * H * 3)
    val tr = Trailer(st.world); val r = st.renderer
    for (s in (TRAILER + UPRIGHT + ICON).filter { q -> names.any { it == q.name || it == "all" } }) {
        tr.begin(s)
        val free = s.cam != null
        r.freeCamera = if (free) tr.cam else null; r.speedBlur = if (free) 0f else 0.6f; r.keepBehind = if (free) 400f else 40f; r.freeRoll = tr.roll; r.ghosting = false
        repeat(4) { r.draw(st.world, 0.4f) }
        val ff = ProcessBuilder("ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", "${W}x$H", "-r", "${60 / every}", "-i", "-",
            "-vf", "vflip", "-c:v", "libx264", "-preset", "veryfast", "-crf", "10", "-pix_fmt", "yuv444p", "$dir/${s.name}.mp4").redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val t0 = System.nanoTime()
        ff.outputStream.use { o ->
            for (i in 0 until s.frames) {
                val show = i % every == 0
                if (show) sum.fill(0)
                for (k in 0 until sub) {
                    // the picture belongs to the start of the step: draw, then move on
                    if (show && k < open) {
                        r.freeRoll = tr.roll; r.ghosting = false
                        if (open > 1) { r.jitterX = ((k + 0.5f) * 0.7548777f) % 1f - 0.5f; r.jitterY = ((k + 0.5f) * 0.5698403f) % 1f - 0.5f }
                        r.draw(st.world, Trailer.DT * s.rate(tr.t) / sub * (if (k == 0) 1f + (sub - open) + (every - 1) * sub else 1f)); st.pixels(frame)
                        for (p in 0 until W * H) { sum[p * 3] += toLin[frame[p * 4].toInt() and 255]; sum[p * 3 + 1] += toLin[frame[p * 4 + 1].toInt() and 255]; sum[p * 3 + 2] += toLin[frame[p * 4 + 2].toInt() and 255] }
                    }
                    tr.advance(Trailer.DT / sub)
                }
                if (show) { for (p in rgb.indices) rgb[p] = toByte[sum[p] / open]; o.write(rgb) }
            }
        }
        ff.waitFor()
        println("%s: %d frames, %.0f ms each".format(s.name, s.frames / every, (System.nanoTime() - t0) / 1e6 / (s.frames / every)))
    }
}

private fun perf(st: Stage) {
    val bean = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    @Suppress("DEPRECATION") val id = Thread.currentThread().id
    st.world.startRun(5); st.skip(6f); st.draw(60)
    val a0 = bean.getThreadAllocatedBytes(id); val t0 = System.nanoTime()
    var tris = 0L; var draws = 0L; val n = Integer.getInteger("n", 240)
    repeat(n) { st.draw(1); tris += st.renderer.triangles; draws += st.renderer.drawCalls }
    GLES30.glFinish()
    println("frame: %.1f ms on software GL, %.1f B allocated, %d draws, %d triangles (averages over %d frames)".format(
        (System.nanoTime() - t0) / 1e6 / n, (bean.getThreadAllocatedBytes(id) - a0).toDouble() / n, draws / n, tris / n, n))
    repeat(3) {
        val r0 = System.nanoTime()
        st.world.startRun(77L + it); st.world.update(DT, 0f, false, false); st.renderer.draw(st.world, DT); GLES30.glFinish()
        println("retry: %.0f ms with the first frame on software GL, of which %.0f ms building the world".format((System.nanoTime() - r0) / 1e6, st.renderer.streamNanos / 1e6))
    }
}

/** One part of the [Reel] as lossless-looking video; [every] > 1 draws a preview with fewer frames. */
private fun film(st: Stage, out: String, index: Int, every: Int) {
    val ff = ProcessBuilder("ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgba", "-s", "${W}x$H", "-r", "${60 / every}", "-i", "-",
        "-vf", "vflip", "-c:v", "libx264", "-preset", "veryfast", "-crf", "12", "-pix_fmt", "yuv444p", out).redirectError(ProcessBuilder.Redirect.INHERIT).start()
    val frame = ByteArray(W * H * 4)
    val reel = Reel(st.world); reel.begin(index)
    repeat(3) { st.renderer.draw(st.world, 0.5f) }
    val t = System.nanoTime(); val n = Reel.frames(index)
    ff.outputStream.use { o -> for (i in 0 until n) { reel.advance(); if (i % every == 0) { st.renderer.draw(st.world, DT * every); st.pixels(frame); o.write(frame) } } }
    ff.waitFor()
    println("%s: %d frames, %.0f ms each".format(Reel.PARTS[index].name, n / every, (System.nanoTime() - t) / 1e6 / (n / every)))
}

private fun reelSound(out: String) {
    val reel = Reel(World()); val synth = Synth(); val wav = Wav(File(out))
    for (i in Reel.PARTS.indices) {
        reel.begin(i)
        repeat(Reel.frames(i)) { reel.advance(); synth.driving = reel.world.state != World.ATTRACT; synth.follow(reel.world, reel.world.events); wav.step(synth) }
    }
    wav.close()
}

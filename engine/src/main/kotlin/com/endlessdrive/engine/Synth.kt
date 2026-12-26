package com.endlessdrive.engine

import com.endlessdrive.core.Ev
import com.endlessdrive.core.World
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * The whole soundtrack, synthesised: a geared engine, wind, tyres, rain, nitro, one-shot effects and a slow
 * generative synthwave score that thickens while driving. Platform independent (the desktop harness renders the
 * very same samples to a file); [render] allocates nothing.
 */
class Synth {
    // ---- targets, written by the game thread once per frame
    @Volatile var sound = true
    @Volatile var music = true
    @Volatile var driving = false
    @Volatile private var speed = 0f
    @Volatile private var boost = false
    @Volatile private var brake = false
    @Volatile private var shoulder = false
    @Volatile private var rain = 0f
    @Volatile private var night = 0f
    @Volatile private var crashed = false

    private val clips = arrayOf(coin(), shield(), shatter(), crash(), nitro(), whoosh(), click())
    private val vClip = IntArray(VOICES) { -1 }
    private val vPos = FloatArray(VOICES); private val vRate = FloatArray(VOICES); private val vL = FloatArray(VOICES); private val vR = FloatArray(VOICES)
    private val lock = Any()
    private var coinStep = 0; private var lastCoin = 0L; private var clock = 0L

    /** Follows the world: continuous sounds from its state, one-shots from this frame's [events]. */
    fun follow(world: World, events: Int) {
        speed = world.speed / 60f; boost = world.boosting; brake = world.braking; shoulder = world.onShoulder && world.state == World.RUNNING
        rain = world.env.rain; night = world.env.night
        crashed = world.state == World.CRASHING || world.state == World.OVER
        if (events == 0) return
        if (events and Ev.COIN != 0) {
            // a run of coins climbs a pentatonic scale
            coinStep = if (clock - lastCoin < RATE) minOf(coinStep + 1, SCALE.size - 1) else 0
            lastCoin = clock
            play(COIN, 0.50f, 0f, SCALE[coinStep])
        }
        if (events and Ev.SHIELD != 0) play(SHIELD, 0.7f)
        if (events and Ev.SHIELD_BREAK != 0) play(SHATTER, 0.9f)
        if (events and Ev.NEAR_MISS != 0) play(WHOOSH, 0.9f, if (world.x < 0f) 0.6f else -0.6f, 1f + 0.06f * world.combo.multiplier)
        if (events and Ev.NITRO != 0) play(NITRO, 0.9f)
        if (events and Ev.CRASH != 0) play(CRASH, 1f)
    }

    fun play(clip: Int, volume: Float = 1f, pan: Float = 0f, rate: Float = 1f) {
        if (!sound) return
        synchronized(lock) {
            var slot = 0; var oldest = -1f
            for (i in 0 until VOICES) {
                if (vClip[i] < 0) { slot = i; break }
                if (vPos[i] > oldest) { oldest = vPos[i]; slot = i }
            }
            vClip[slot] = clip; vPos[slot] = 0f; vRate[slot] = rate
            vL[slot] = volume * (if (pan > 0) 1f - pan else 1f); vR[slot] = volume * (if (pan < 0) 1f + pan else 1f)
        }
    }

    fun silence() = synchronized(lock) { for (i in 0 until VOICES) vClip[i] = -1 }

    // ------------------------------------------------------------------ state

    private var n1 = 22222; private var n2 = 5551
    private fun noise(): Float { n1 = n1 * 1103515245 + 12345; return ((n1 ushr 15) and 0xffff) / 32768f - 1f }
    private fun noiseB(): Float { n2 = n2 * 69069 + 1; return ((n2 ushr 15) and 0xffff) / 32768f - 1f }

    // engine
    private val cycle = combustion()
    private var crank = 0f; private var rpm = 0.2f; private var gear = 0; private var shiftDip = 0f; private var load = 0f
    private var eng = 0f; private var elp = 0f; private var ehp = 0f; private var intake = 0f; private var lastSpeed = 0f
    // beds
    private var wind = 0f; private var wl = 0f; private var wr = 0f; private var road = 0f; private var hiss = 0f; private var hissL = 0f; private var jet = 0f; private var jl = 0f; private var jl2 = 0f
    private var rumbleP = 0f; private var rumble = 0f; private var screech = 0f; private var scP = 0f; private var drop = 0f; private var dropE = 0f; private var dropF = 0f; private var dropP = 0f
    private var smSpeed = 0f; private var smRain = 0f

    // music
    private var tick = 0; private var step = 0; private var level = 0f; private var drums = 0f; private var cutoff = 0.05f
    private val padP = FloatArray(8); private val padF = FloatArray(4); private var pl1 = 0f; private var pl2 = 0f; private var pr1 = 0f; private var pr2 = 0f; private var padE = 0f
    private var bassP = 0f; private var bassF = 0f; private var bassE = 0f; private var bl1 = 0f; private var bl2 = 0f
    private var kickP = 0f; private var kickE = 0f; private var kickF = 0f; private var hatE = 0f; private var hatHp = 0f; private var snareE = 0f; private var snareLp = 0f; private var duck = 0f
    private var arpP = 0f; private var arpF = 0f; private var arpE = 0f; private var arpPan = 0f; private var al = 0f
    private val delay = FloatArray(DELAY * 2); private var dp = 0; private var dampL = 0f; private var dampR = 0f
    private val rev = arrayOf(FloatArray(1617), FloatArray(1557), FloatArray(1931), FloatArray(1787)); private val rp = IntArray(4); private val rl = FloatArray(4)

    private fun hz(semi: Int): Float = 440f * 2f.pow((semi - 69) / 12f)

    /** Interleaved stereo, [frames] samples per channel, added at full scale into [out]. */
    fun render(out: ShortArray, frames: Int) {
        // ---- per-block targets
        val on = sound && driving && !crashed
        val sp = smSpeed
        val top = floatArrayOf0(gear + 1); val low = floatArrayOf0(gear)
        if (sp > top * 0.985f && gear < GEARS - 1) { gear++; shiftDip = 1f } else if (sp < low * 0.90f && gear > 0) { gear--; shiftDip = 0.5f }
        val ratio = sp / floatArrayOf0(gear + 1)
        val targetRpm = (0.20f + 0.80f * ratio).coerceIn(0.18f, 1.04f) * (if (boost) 1.07f else 1f)
        val accel = (speed - lastSpeed); lastSpeed = speed
        val targetLoad = (if (brake) 0.12f else 0.62f + (accel * 30f).coerceIn(-0.2f, 0.25f) + if (boost) 0.35f else 0f).coerceIn(0.1f, 1f)
        val windT = if (on) sp * sp * 0.20f else 0f
        val hissT = if (sound) smRain * (0.045f + (if (driving) 0.05f * sp else 0f)) else 0f
        val jetT = if (on && boost) 0.30f else 0f
        val rumbleT = if (on && shoulder) 0.22f * sp.coerceAtMost(1f) else 0f
        val scT = if (on && brake && sp > 0.45f) 0.030f else 0f
        val engT = if (on) 0.24f + 0.13f * targetLoad else 0f
        val lvlT = if (music) (if (driving) 0.40f else 0.52f) * (if (crashed) 0.55f else 1f) else 0f
        val drT = if (driving && !crashed) 1f else 0f
        val cutT = if (crashed) 0.018f else (0.055f + 0.07f * (if (driving) sp else 0.2f) + (if (boost) 0.16f else 0f)) * (1f - 0.35f * night)
        val lpK = 0.10f + 0.34f * rpm * (0.45f + 0.55f * load)

        synchronized(lock) {
            for (i in 0 until frames) {
                clock++
                smSpeed += (speed - smSpeed) * 0.00012f * RATIO; smRain += (rain - smRain) * 0.00006f * RATIO
                var l = 0f; var r = 0f

                // ---- engine: a combustion cycle read at crank speed, filtered by load
                shiftDip -= shiftDip * 0.00022f * RATIO
                rpm += (targetRpm - rpm) * 0.00030f * RATIO; load += (targetLoad - load) * 0.0004f * RATIO
                eng += (engT * (1f - 0.55f * shiftDip) - eng) * 0.0008f * RATIO
                crank += (11f + 52f * rpm) / RATE; if (crank >= 1f) crank -= 1f
                if (eng > 0.0005f) {
                    val q = crank * CYCLE; val k = q.toInt(); val fr = q - k
                    val s0 = cycle[k] + (cycle[(k + 1) and (CYCLE - 1)] - cycle[k]) * fr
                    val nz = noise()
                    intake += (nz - intake) * (0.05f + 0.2f * rpm)
                    val raw = tanh(s0 * (1.0f + 1.5f * load)) + intake * (0.22f + 0.5f * load) * (0.5f + 0.5f * s0)
                    elp += (raw - elp) * lpK; ehp += (elp - ehp) * 0.010f
                    val e = (elp - ehp) * eng
                    l += e; r += e
                }
                // ---- air, tyres, rain
                wind += (windT - wind) * 0.0004f; road += ((if (on) 0.055f + 0.05f * sp else 0f) - road) * 0.0004f
                val a = noise(); val b = noiseB()
                wl += (a - wl) * (0.03f + 0.10f * sp); wr += (b - wr) * (0.03f + 0.10f * sp)
                l += wl * wind; r += wr * wind
                jl2 += ((a + b) * 0.5f - jl2) * 0.022f
                l += jl2 * road * 2.6f; r += jl2 * road * 2.6f
                hiss += (hissT - hiss) * 0.0002f
                if (hiss > 0.0004f) {
                    hissL += (a - hissL) * 0.5f
                    l += (a - hissL) * hiss; r += (b - hissL * 0.4f) * hiss * 0.8f
                    // drops ticking on the bodywork
                    if (abs(b) > 0.99965f) { dropE = 0.16f * smRain * (0.4f + 0.6f * abs(a)); dropF = 1400f + 1700f * abs(a); dropP = 0f }
                    dropE *= 0.9972f; dropP += dropF / RATE; if (dropP >= 1f) dropP -= 1f
                    val d = SIN[(dropP * TAB).toInt()] * dropE; l += d * (0.5f + 0.5f * wl); r += d * 0.6f
                }
                // ---- nitro jet, rumble strip, tyre chirp
                jet += (jetT - jet) * 0.0006f
                if (jet > 0.0005f) { jl += (a - jl) * 0.28f; val j = tanh((jl - jl2) * 1.8f) * jet; l += j; r += j * 0.92f }
                rumble += (rumbleT - rumble) * 0.003f
                if (rumble > 0.0005f) { rumbleP += (26f + 70f * sp) / RATE; if (rumbleP >= 1f) rumbleP -= 1f; val q = (if (rumbleP < 0.35f) 1f else -0.54f) * rumble * 0.55f; elp += q * 0.4f; l += q * 0.6f; r += q * 0.6f }
                screech += (scT - screech) * 0.0012f
                if (screech > 0.0003f) { scP += (910f + 60f * wl * 8f) / RATE; if (scP >= 1f) scP -= 1f; val q = (SIN[(scP * TAB).toInt()] + 0.6f * (a - jl)) * screech; l += q; r += q }

                // ---- score
                level += (lvlT - level) * 0.00005f * RATIO
                drums += (drT - drums) * 0.00002f * RATIO
                cutoff += (cutT - cutoff) * 0.00005f * RATIO
                if (tick == 0) { sequence(); tick = STEP }
                tick--
                if (level > 0.001f) {
                    var pl = 0f; var pr = 0f
                    for (v in 0 until 4) {
                        val f = padF[v]
                        padP[v * 2] += f * 1.0032f / RATE; if (padP[v * 2] >= 1f) padP[v * 2] -= 1f
                        padP[v * 2 + 1] += f * 0.9969f / RATE; if (padP[v * 2 + 1] >= 1f) padP[v * 2 + 1] -= 1f
                        pl += blep(padP[v * 2], f / RATE); pr += blep(padP[v * 2 + 1], f / RATE)
                    }
                    pl1 += (pl - pl1) * cutoff; pl2 += (pl1 - pl2) * cutoff; pr1 += (pr - pr1) * cutoff; pr2 += (pr1 - pr2) * cutoff
                    duck += (0f - duck) * 0.00016f * RATIO
                    val dk = 1f - 0.55f * duck * drums
                    var ml = pl2 * 0.13f * dk; var mr = pr2 * 0.13f * dk
                    // bass
                    bassE *= 0.99994f; bassP += bassF / RATE; if (bassP >= 1f) bassP -= 1f
                    val bk = 0.02f + 0.10f * bassE
                    bl1 += (blep(bassP, bassF / RATE) + 0.6f * SIN[(bassP * TAB).toInt()] - bl1) * bk; bl2 += (bl1 - bl2) * bk
                    val bs = bl2 * bassE * 0.42f * dk * (0.35f + 0.65f * drums); ml += bs; mr += bs
                    // drums
                    kickE *= 0.99982f; kickF += (46f - kickF) * 0.0028f; kickP += kickF / RATE; if (kickP >= 1f) kickP -= 1f
                    hatE *= 0.99915f; hatHp += (b - hatHp) * 0.55f; snareE *= 0.99965f; snareLp += (a - snareLp) * 0.35f
                    val k0 = SIN[(kickP * TAB).toInt()] * kickE * 0.50f; val h0 = (b - hatHp) * hatE * 0.12f; val sn = (snareLp - jl2) * snareE * 0.34f
                    ml += (k0 + h0 * 0.7f + sn) * drums; mr += (k0 + h0 + sn * 0.9f) * drums
                    // arpeggio into a dotted ping-pong delay
                    arpE *= 0.99986f; arpP += arpF / RATE; if (arpP >= 1f) arpP -= 1f
                    val tri = 4f * abs(arpP - 0.5f) - 1f
                    al += (tri + 0.35f * (if (arpP < 0.5f) 1f else -1f) - al) * (0.10f + cutoff)
                    val ar = al * arpE * 0.13f
                    val d0 = delay[dp * 2]; val d1 = delay[dp * 2 + 1]
                    dampL += (d1 - dampL) * 0.35f; dampR += (d0 - dampR) * 0.35f
                    delay[dp * 2] = ar * (0.9f - arpPan) + dampL * 0.46f; delay[dp * 2 + 1] = ar * arpPan * 0.6f + dampR * 0.46f
                    if (++dp >= DELAY) dp = 0
                    ml += ar * (0.8f - 0.3f * arpPan) + d0 * 0.75f; mr += ar * (0.5f + 0.3f * arpPan) + d1 * 0.75f
                    // small hall: four damped feedback delays with a Hadamard mix
                    val send = (ml + mr) * 0.16f
                    val o0 = rev[0][rp[0]]; val o1 = rev[1][rp[1]]; val o2 = rev[2][rp[2]]; val o3 = rev[3][rp[3]]
                    val s01 = o0 + o1; val d01 = o0 - o1; val s23 = o2 + o3; val d23 = o2 - o3
                    put(0, send + (s01 + s23) * 0.41f); put(1, send + (d01 + d23) * 0.41f); put(2, send + (s01 - s23) * 0.41f); put(3, send + (d01 - d23) * 0.41f)
                    l += (ml + (o0 + o2) * 0.55f) * level; r += (mr + (o1 + o3) * 0.55f) * level
                }

                // ---- one-shots
                for (v in 0 until VOICES) {
                    val c = vClip[v]; if (c < 0) continue
                    val d = clips[c]; val p = vPos[v]; val k = p.toInt()
                    if (k + 1 >= d.size) { vClip[v] = -1; continue }
                    val s = (d[k] + (d[k + 1] - d[k]) * (p - k)) * (if (sound) 1f else 0f)
                    l += s * vL[v]; r += s * vR[v]; vPos[v] = p + vRate[v]
                }
                // soft limiter
                out[i * 2] = (soft(l) * 32000f).toInt().toShort(); out[i * 2 + 1] = (soft(r) * 32000f).toInt().toShort()
            }
        }
    }

    private fun soft(x: Float): Float { val a = abs(x); return if (a < 0.6f) x else { val y = 0.6f + 0.4f * tanh((a - 0.6f) / 0.4f); if (x < 0) -y else y } }
    private fun put(k: Int, x: Float) { val b = rev[k]; rl[k] += (x - rl[k]) * 0.42f; b[rp[k]] = rl[k]; if (++rp[k] >= b.size) rp[k] = 0 }

    /** Band-limited saw. */
    private fun blep(p: Float, dt: Float): Float {
        var s = 2f * p - 1f
        if (p < dt) { val t = p / dt; s -= t + t - t * t - 1f } else if (p > 1f - dt) { val t = (p - 1f) / dt; s -= t * t + t + t + 1f }
        return s
    }

    /** Top speed of gear [g] as a fraction of full speed. */
    private fun floatArrayOf0(g: Int): Float = GEAR[g.coerceIn(0, GEARS)]

    /** One sixteenth note. */
    private fun sequence() {
        val s = step and 15; val bar = (step shr 4) and 7; val ch = bar * 4
        if (s == 0) { for (v in 0 until 4) padF[v] = hz(CHORD[ch + v] + 48); padE = 1f }
        val root = CHORD[ch]
        if (BASS shr s and 1 == 1) { bassF = hz(root + 24 + (if (s == 14) 12 else 0)); bassE = 1f }
        if (s % 4 == 0 && (s % 8 == 0 || bar % 2 == 1)) { kickE = 1f; kickF = 150f; kickP = 0f; duck = 1f }
        if (s % 8 == 4) snareE = 1f
        if (s % 4 == 2) hatE = 1f else if (s % 2 == 0) hatE = maxOf(hatE, 0.35f)
        if (ARP shr s and 1 == 1) {
            val n = (step * 5 + bar) % 7
            arpF = hz(CHORD[ch + n % 4] + (if (n > 3) 72 else 60)); arpE = if (s == 0) 1f else 0.72f; arpPan = if (step % 2 == 0) 0.2f else 0.8f
        }
        step++
    }

    companion object {
        const val COIN = 0; const val SHIELD = 1; const val SHATTER = 2; const val CRASH = 3; const val NITRO = 4; const val WHOOSH = 5; const val CLICK = 6
        const val RATE = 32000
        private const val RATIO = 44100f / RATE
        private const val VOICES = 8
        private const val STEP = RATE * 60 / 96 / 4         // 96 bpm
        private const val DELAY = STEP * 3
        private const val CYCLE = 2048
        private const val GEARS = 5
        private val GEAR = floatArrayOf(0f, 0.30f, 0.46f, 0.64f, 0.84f, 1.10f)
        private const val TAB = 1024
        private val SIN = FloatArray(TAB + 1) { sin(2.0 * PI * it / TAB).toFloat() }
        private val SCALE = FloatArray(10) { val s = intArrayOf(0, 2, 4, 7, 9, 12, 14, 16, 19, 21)[it]; 2f.pow(s / 12f) }
        // eight bars: Am9 Fmaj7 C G6 | Dm9 F Am G  (semitones above C)
        private val CHORD = intArrayOf(9, 12, 16, 23, 5, 9, 12, 16, 0, 7, 14, 16, 7, 11, 14, 16, 2, 9, 12, 17, 5, 12, 16, 19, 9, 12, 16, 19, 7, 11, 14, 21)
        private const val BASS = 0b0100_0101_0100_0101
        private const val ARP = 0b1011_0110_1101_1011

        /** Two crank turns of a cross-plane V8 with slightly uneven cylinders. */
        private fun combustion(): FloatArray {
            val out = FloatArray(CYCLE)
            val amp = floatArrayOf(1f, 0.78f, 0.92f, 0.70f, 0.97f, 0.74f, 0.86f, 0.80f); val off = floatArrayOf(0f, 0.014f, -0.006f, 0.010f, 0.002f, -0.012f, 0.008f, -0.004f)
            for (c in 0 until 8) {
                val at = ((c / 8f + off[c]) * CYCLE).toInt() + CYCLE
                for (i in 0 until CYCLE) {
                    val t = i / CYCLE.toFloat()
                    val s = exp(-t * 26f) * cos(2 * PI * t * 11.0).toFloat() + 0.55f * exp(-t * 40f) * sin(2 * PI * t * 31.0).toFloat()
                    out[(at + i) and (CYCLE - 1)] += s * amp[c]
                }
            }
            val mean = out.average().toFloat(); var pk = 0f
            for (i in out.indices) { out[i] -= mean; pk = maxOf(pk, abs(out[i])) }
            for (i in out.indices) out[i] /= pk
            return out
        }

        private inline fun clip(seconds: Float, f: (t: Float) -> Float): FloatArray {
            val n = (RATE * seconds).toInt(); val o = FloatArray(n)
            for (i in 0 until n) o[i] = f(i / RATE.toFloat()) * minOf(1f, i / 40f) * minOf(1f, (n - i) / 400f)
            return o
        }

        private fun tone(f: Float, t: Float) = sin(2.0 * PI * f * t).toFloat()
        private class Noise(var s: Int) { fun next(): Float { s = s * 1103515245 + 12345; return ((s ushr 15) and 0xffff) / 32768f - 1f } }

        private fun coin() = clip(0.55f) { t ->
            // struck glass: inharmonic partials, second note a fourth up
            val u = t - 0.055f
            0.30f * (tone(1046.5f, t) + 0.4f * tone(2093f * 1.003f, t) + 0.18f * tone(3140f * 1.31f, t) * exp(-t * 18f)) * exp(-t * 14f) +
                (if (u > 0) 0.34f * (tone(1396.9f, u) + 0.35f * tone(2793.8f, u) + 0.15f * tone(5594f, u) * exp(-u * 20f)) * exp(-u * 8f) else 0f)
        }

        private fun shield() = clip(1.0f) { t ->
            var s = 0f
            for (k in 0..3) { val u = t - k * 0.06f; if (u > 0) s += tone(floatArrayOf(523.3f, 659.3f, 784f, 1046.5f)[k] * (1f + 0.002f * sin(u * 34f)), u) * exp(-u * 4.2f) * minOf(1f, u * 60f) }
            s * 0.20f
        }

        private fun shatter(): FloatArray {
            val n = Noise(7); var hp = 0f
            val f = FloatArray(14) { 1700f + 5200f * abs(n.next()) }; val d = FloatArray(14) { 0.12f * abs(n.next()) }
            return clip(0.9f) { t ->
                val x = n.next(); hp += (x - hp) * 0.4f
                var s = (x - hp) * exp(-t * 14f) * 0.9f + 0.5f * tone(120f - 60f * t, t) * exp(-t * 12f)
                for (k in f.indices) { val u = t - d[k]; if (u > 0) s += tone(f[k], u) * exp(-u * 15f) * 0.09f }
                s * 0.75f
            }
        }

        private fun crash(): FloatArray {
            val n = Noise(99); var lp = 0f; var lp2 = 0f
            val f = FloatArray(10) { 260f + 1500f * abs(n.next()) }
            return clip(1.9f) { t ->
                val x = n.next(); lp += (x - lp) * (0.08f + 0.5f * exp(-t * 6f)); lp2 += (x - lp2) * 0.02f
                var s = 1.1f * lp * exp(-t * 7f) + 1.0f * tone(62f + 60f * exp(-t * 20f), t) * exp(-t * 6f)
                val u = t - 0.16f; if (u > 0) s += 0.55f * lp * exp(-u * 9f) + 0.4f * tone(85f, u) * exp(-u * 11f)
                for (k in f.indices) s += tone(f[k], t) * exp(-t * (7f + k)) * 0.07f          // sheet metal
                s += (x - lp) * exp(-((t - 0.35f) * 5f).let { it * it }) * 0.10f * abs(tone(17f, t))  // glass settling
                s += lp2 * exp(-t * 2.2f) * 1.6f
                tanh(s * 1.3f) * 0.85f
            }
        }

        private fun nitro(): FloatArray {
            val n = Noise(5); var lp = 0f; var bp = 0f
            return clip(1.1f) { t ->
                lp += (n.next() - lp) * (0.05f + 0.5f * minOf(1f, t * 2.5f)); bp += (lp - bp) * 0.03f
                val e = minOf(1f, t * 14f) * exp(-t * 3f)
                tanh(((lp - bp) * 1.5f + 0.3f * tone(90f + 260f * t, t)) * e) * 0.8f
            }
        }

        private fun whoosh(): FloatArray {
            val n = Noise(31); var a = 0f; var b = 0f
            return clip(0.55f) { t ->
                val p = t / 0.55f; val e = exp(-((p - 0.36f) * 4.6f).let { it * it })
                val k = 0.04f + 0.30f * e
                a += (n.next() - a) * k; b += (a - b) * k * 0.4f
                (a - b) * e * 1.7f + 0.10f * e * tone(210f - 90f * p, t)
            }
        }

        private fun click() = clip(0.09f) { t -> 0.20f * (tone(880f, t) + 0.5f * tone(1760f, t)) * exp(-t * 55f) }
    }
}

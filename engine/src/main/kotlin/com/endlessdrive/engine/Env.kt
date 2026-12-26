package com.endlessdrive.engine

import com.endlessdrive.core.World
import kotlin.math.abs
import kotlin.math.sqrt

/** Time of day and weather: blends the four looks and packs the shader constants (uF). */
internal class Env {
    val f = FloatArray(24 * 4)
    val sun = FloatArray(3)
    /** Direction to the visible sun or moon. */
    val orb = FloatArray(3)
    var night = 0f; var dusk = 0f; var rain = 0f
    /** 0..1: how much vehicle and street lights matter. */
    var lights = 0f
    val lift = FloatArray(3); val gain = FloatArray(3)
    var sat = 1f; var contrast = 0f; var shafts = 0f; var bloom = 1f

    private fun mix(t: FloatArray, c: Int, w: FloatArray): Float =
        t[c] * w[0] + t[3 + c] * w[1] + t[6 + c] * w[2] + t[9 + c] * w[3]

    private fun mix1(t: FloatArray, w: FloatArray): Float = t[0] * w[0] + t[1] * w[1] + t[2] * w[2] + t[3] * w[3]

    fun update(world: World, w: FloatArray, lakeSide: Float, clock: Float) {
        dusk = w[1]; night = w[2]; rain = w[3]
        lights = minOf(1f, night + 0.70f * dusk + 0.55f * rain)
        // the sun phases blend among themselves; the moon takes over at the darkest moment
        val sw = w[0] + w[1] + w[3]
        val moon = w[2] > 0.5f
        for (c in 0 until 3) {
            orb[c] = if (moon) MOON_DIR[c] else (DIR[c] * w[0] + DIR[3 + c] * w[1] + DIR[9 + c] * w[3]) / sw
        }
        orb[0] *= if (moon) lakeSide else 1f
        if (!moon) orb[0] = (DIR[0] * -lakeSide * w[0] + DIR[3] * lakeSide * w[1] + DIR[9] * w[3]) / sw
        norm(orb)
        for (c in 0 until 3) sun[c] = orb[c]
        val handover = abs(1f - 2f * w[2]).let { it * it * (3 - 2 * it) }

        put(0, sun[0], sun[1], sun[2], night)
        put(1, mix(SUN, 0, w) * handover, mix(SUN, 1, w) * handover, mix(SUN, 2, w) * handover, rain)
        put(2, mix(SKY, 0, w), mix(SKY, 1, w), mix(SKY, 2, w), clock)
        put(3, mix(GND, 0, w), mix(GND, 1, w), mix(GND, 2, w), 0f)
        put(4, mix(FOG, 0, w), mix(FOG, 1, w), mix(FOG, 2, w), mix1(DENS, w))
        put(5, mix(FOGSUN, 0, w), mix(FOGSUN, 1, w), mix(FOGSUN, 2, w), mix1(FOGH, w))
        put(6, mix(ZEN, 0, w), mix(ZEN, 1, w), mix(ZEN, 2, w), mix1(CLOUD, w))
        f[8 * 4 + 3] = mix1(EXPO, w)
        put(11, orb[0], orb[1], orb[2], if (moon) 1f else 0f)
        put(12, mix(CLIT, 0, w), mix(CLIT, 1, w), mix(CLIT, 2, w), 0f)
        put(13, mix(CDARK, 0, w), mix(CDARK, 1, w), mix(CDARK, 2, w), 0f)
        put(14, mix(DISC, 0, w) * handover, mix(DISC, 1, w) * handover, mix(DISC, 2, w) * handover, 0f)
        for (c in 0 until 3) { lift[c] = mix(LIFT, c, w); gain[c] = mix(GAIN, c, w) }
        sat = mix1(SAT, w); contrast = mix1(CONTRAST, w); shafts = mix1(SHAFT, w) * handover; bloom = mix1(BLOOM, w)
    }

    fun put(i: Int, x: Float, y: Float, z: Float, w: Float) { val o = i * 4; f[o] = x; f[o + 1] = y; f[o + 2] = z; f[o + 3] = w }

    private fun norm(v: FloatArray) { val l = 1f / sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); v[0] *= l; v[1] *= l; v[2] *= l }

    /** Tables are per phase: clear, dusk, night, rain. Linear light. */
    private companion object {
        // x is mirrored so that the day sun stands over the forest (long shadows across the road) and the evening sun over the lake
        val DIR = floatArrayOf(0.66f, 0.62f, -0.34f, 0.40f, 0.135f, -0.90f, 0f, 1f, 0f, 0.25f, 0.85f, -0.3f)
        val MOON_DIR = floatArrayOf(0.34f, 0.36f, -0.87f)
        val SUN = floatArrayOf(3.30f, 2.98f, 2.45f, 3.10f, 1.42f, 0.54f, 0.115f, 0.150f, 0.235f, 0.30f, 0.32f, 0.34f)
        val SKY = floatArrayOf(0.56f, 0.76f, 1.06f, 0.46f, 0.44f, 0.66f, 0.026f, 0.038f, 0.078f, 0.62f, 0.69f, 0.78f)
        val GND = floatArrayOf(0.34f, 0.33f, 0.24f, 0.30f, 0.20f, 0.17f, 0.010f, 0.013f, 0.022f, 0.24f, 0.26f, 0.26f)
        val FOG = floatArrayOf(0.50f, 0.66f, 0.84f, 0.42f, 0.33f, 0.44f, 0.013f, 0.021f, 0.043f, 0.40f, 0.45f, 0.50f)
        val FOGSUN = floatArrayOf(0.86f, 0.88f, 0.86f, 1.45f, 0.70f, 0.27f, 0.030f, 0.043f, 0.074f, 0.46f, 0.50f, 0.54f)
        val ZEN = floatArrayOf(0.050f, 0.165f, 0.46f, 0.070f, 0.115f, 0.31f, 0.0035f, 0.0065f, 0.019f, 0.27f, 0.31f, 0.36f)
        val CLIT = floatArrayOf(1.35f, 1.33f, 1.28f, 1.55f, 0.72f, 0.42f, 0.050f, 0.062f, 0.098f, 0.60f, 0.64f, 0.68f)
        val CDARK = floatArrayOf(0.42f, 0.50f, 0.64f, 0.26f, 0.20f, 0.33f, 0.009f, 0.013f, 0.027f, 0.27f, 0.30f, 0.34f)
        val DISC = floatArrayOf(2.6f, 2.35f, 1.95f, 3.2f, 1.45f, 0.52f, 0.34f, 0.40f, 0.52f, 0.3f, 0.3f, 0.3f)
        val DENS = floatArrayOf(1f / 3000f, 1f / 2100f, 1f / 1700f, 1f / 560f)
        val FOGH = floatArrayOf(0.0032f, 0.0030f, 0.0026f, 0.0010f)
        val CLOUD = floatArrayOf(0.36f, 0.46f, 0.30f, 1.0f)
        val EXPO = floatArrayOf(0.92f, 0.95f, 1.75f, 1.0f)
        val LIFT = floatArrayOf(0.006f, 0.010f, 0.014f, 0.030f, 0.012f, 0.030f, 0.004f, 0.012f, 0.030f, 0.012f, 0.016f, 0.020f)
        val GAIN = floatArrayOf(1.015f, 1.0f, 0.975f, 1.03f, 0.985f, 0.96f, 0.97f, 1.0f, 1.06f, 0.985f, 1.0f, 1.015f)
        val SAT = floatArrayOf(1.10f, 1.12f, 1.05f, 0.92f)
        val CONTRAST = floatArrayOf(0.26f, 0.26f, 0.12f, 0.22f)
        val SHAFT = floatArrayOf(0.25f, 1f, 0.15f, 0f)
        val BLOOM = floatArrayOf(0.70f, 0.95f, 1.15f, 0.70f)
    }
}

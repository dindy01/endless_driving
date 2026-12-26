package com.endlessdrive.desktop

import com.endlessdrive.core.Cfg
import com.endlessdrive.core.Kind
import com.endlessdrive.core.Pickup
import com.endlessdrive.core.World
import kotlin.math.sin

private const val P = Cfg.ENV_PHASE_S
private const val DAY = 30f
private const val DUSK = P + 32f
private const val NIGHT = 2 * P + 34f
private const val RAIN = 3 * P + 32f
private const val R = Cfg.LANE_RIGHT_X
private const val L = Cfg.LANE_LEFT_X

private fun ramp(a: Float, b: Float, x: Float): Float { val q = ((x - a) / (b - a)).coerceIn(0f, 1f); return q * q * (3 - 2 * q) }
/** Real time, except for a dip to [low] between b and c with ramps from a and to d. */
private fun slow(a: Float, b: Float, c: Float, d: Float, low: Float): (Float) -> Float = { t -> 1f - (1f - low) * ramp(a, b, t) * (1f - ramp(c, d, t)) }

/** The 30 s landscape trailer, in order. */
val TRAILER = listOf(
    // flat out behind a truck, out at the last moment; time all but stops as the mirrors pass
    Trailer.Shot("hook", 192, 21, 52f, DUSK, lane = floatArrayOf(0f, 0.95f, 0.22f, 1.6f, 0.54f, -0.74f, 1.30f, -1.2f), rate = slow(1.12f, 1.42f, 2.72f, 3.10f, 0.085f),
        setup = { ignite(); meet(1.18f, 1, Kind.TRUCK, 3, 0.62f); meet(2.60f, 0, Kind.CAR, 6, 0.45f) },
        cam = { t -> val k = ss(1.05f, 2.95f, t); val e = ss(0f, 0.8f, t)
            orbit(mix(mix(24f, 9f, e), 158f, k), mix(mix(5.2f, 5.4f, e), 5.2f, k), mix(mix(1.5f, 0.6f, e), 0.72f, k), mix(1.05f, 0.62f, k), mix(62f, 50f, k), ahead = mix(9f, 0.4f, ss(1.0f, 1.7f, t)), lat = mix(mix(0.9f, 0.2f, e), 0.25f, k))
            roll = 0.07f * ss(0.58f, 0.90f, t) * (1f - ss(0.95f, 1.45f, t)) }),
    // the game as you play it
    Trailer.Shot("dodge", 192, 9, 20f, DAY, hud = true, lane = floatArrayOf(0f, -0.72f, 0.30f, 0.74f, 1.26f, -0.74f, 2.34f, 0.74f),
        setup = { meet(-0.06f, 1, Kind.VAN, 5, 0.33f); meet(0.96f, 0, Kind.CAR, 9, 0.33f); meet(1.88f, 1, Kind.TRUCK, 4, 0.33f); meet(3.0f, 0, Kind.CAR, 1, 0.33f); meet(4.2f, 1, Kind.VAN, 7, 0.33f); coins(1.80f, 4, -0.8f, 6f) }),
    Trailer.Shot("grab", 48, 33, 52f, DAY, hud = true, lane = floatArrayOf(0f, 0f), rate = { 0.42f },
        setup = { coins(0.03f, 12, 0f, 2.6f); meet(1.6f, 1, Kind.CAR, 7) },
        cam = { t -> val k = ss(0f, 0.8f, t); rig(mix(-10.5f, -8.0f, k), mix(2.1f, 1.7f, k), mix(1.0f, 0.7f, k), -1.5f, 0.35f, 1.0f, 46f) }),
    Trailer.Shot("smash", 96, 57, 60f, DUSK, lane = floatArrayOf(0f, R), rate = slow(0.40f, 0.50f, 0.95f, 1.25f, 0.27f),
        setup = { shielded(); meet(0.35f, 1, Kind.CAR, 2, 0.4f); meet(2.2f, 0, Kind.VAN, 1) },
        cam = { t -> val k = ss(0.1f, 1.3f, t); rig(mix(-6.2f, -11.0f, ss(0.1f, 0.8f, t)), mix(1.6f, 1.3f, k), mix(0.45f, 0.5f, k), 1.2f, mix(-0.5f, -1.1f, k), mix(0.9f, 2.5f, k), 58f) }),
    Trailer.Shot("ignite", 48, 21, 68f, NIGHT, lane = floatArrayOf(0f, L), nitro = 0.12f,
        cam = { t -> val k = ss(0.1f, 0.75f, t); rig(mix(3.5f, 5.4f, k), mix(0.75f, 0.5f, k), mix(0.42f, 0.62f, k), mix(0f, 6f, k), mix(0f, 0f, k), 0.62f, mix(44f, 74f, k), shake = 0.012f + 0.03f * k) }),
    Trailer.Shot("nitro", 96, 21, 69f, NIGHT, hud = true, lane = floatArrayOf(0f, L, 0.10f, -0.75f, 0.62f, 0.75f, 1.22f, -0.8f),
        setup = { ignite(); meet(0.45f, 1, Kind.CAR, 9, 0.45f); meet(0.98f, 0, Kind.VAN, 5, 0.45f); meet(1.62f, 1, Kind.TRUCK, 3, 0.45f) }),
    // one drive through a whole day and into the storm
    Trailer.Shot("clock", 288, 57, 84f, 40f, hud = true, lane = floatArrayOf(0f, L, 1.1f, -0.8f, 2.25f, 0.8f, 3.4f, -0.8f),
        setup = { meet(1.35f, 1, Kind.CAR, 4, 0.4f); meet(2.85f, 0, Kind.CAR, 9, 0.4f); meet(4.0f, 1, Kind.VAN, 5, 0.4f); meet(6.0f, 0, Kind.CAR, 7, 0.4f) },
        cam = { t -> val k = ss(0f, 4.8f, t); rig(mix(5.8f, 8.0f, k), mix(0.7f, -0.2f, k), mix(1.55f, 2.9f, k), mix(16f, 22f, k), 0f, mix(2.0f, 1.9f, k), mix(58f, 56f, k), follow = 0.8f) },
        each = { t -> // a phase per 1.2 s, each change taking half a second
            world.forceEnvTime(if (t < 1.8f) P + 8f * ((t - 0.95f) / 0.5f).coerceIn(0.001f, 1f) else if (t < 3.0f) 2 * P + 8f * ((t - 2.15f) / 0.5f).coerceIn(0.001f, 1f) else 3 * P + 8f * ((t - 3.35f) / 0.5f).coerceIn(0.001f, 1f)) }),
    Trailer.Shot("storm", 48, 57, 44f, RAIN, lane = floatArrayOf(0f, -0.72f, 0.10f, 0.75f), setup = { meet(-0.22f, 1, Kind.CAR, 9, 0.4f); meet(0.55f, 0, Kind.TRUCK, 1, 0.45f) }),
    Trailer.Shot("wheel", 48, 21, 28f, DUSK, lane = floatArrayOf(0f, L, 0.1f, -0.8f), setup = { ignite(); meet(0.45f, 1, Kind.CAR, 1, 0.45f) },
        cam = { t -> rig(3.3f - 1.6f * t, -1.75f, 0.42f, 7f, -0.35f, 0.6f, 62f, shake = 0.02f) }),
    Trailer.Shot("face", 48, 33, 28f, NIGHT, lane = floatArrayOf(0f, 0.75f, 0.45f, 0f), setup = { ignite(); meet(0.0f, 0, Kind.TRUCK, 6, 0.4f) },
        cam = { t -> rig(-7.2f + 3.0f * t, 0.7f, 0.42f, 0f, -0.2f, 0.75f, 40f, shake = 0.02f) }),
    Trailer.Shot("gap", 48, 4, 45.5f, DAY, lane = floatArrayOf(0f, -0.72f, 0.02f, 0.72f, 0.62f, -0.7f), setup = { ignite(); meet(-0.18f, 1, Kind.VAN, 5, 0.4f); meet(0.46f, 0, Kind.TRUCK, 2, 0.4f); meet(1.1f, 1, Kind.CAR, 1, 0.4f) },
        cam = { t -> rig(9f, 0f, 10.5f - 2f * t, 7f, 0f, 0f, 48f, follow = 0.3f) }),
    Trailer.Shot("cut1", 24, 9, 12f, DUSK, lane = floatArrayOf(0f, L), setup = { ignite(); meet(0.16f, 1, Kind.CAR, 0, 0.4f) },
        cam = { t -> rig(-15f + 62f * t, -2.6f - world.x + L, 0.55f, 0f, 0f, 0.7f, 52f, shake = 0.02f) }),
    Trailer.Shot("cut2", 24, 57, 44f, RAIN, lane = floatArrayOf(0f, 0.2f), setup = { ignite(); meet(0.05f, 0, Kind.VAN, 4, 0.4f) },
        cam = { t -> rig(-5.6f + 2f * t, 2.2f, 0.45f, 0f, 0f, 0.7f, 44f, shake = 0.03f) }),
    Trailer.Shot("cut3", 36, 33, 28f, NIGHT, lane = floatArrayOf(0f, L, 0f, -0.3f), setup = { ignite(); meet(0.22f, 1, Kind.CAR, 9, 0.4f) },
        cam = { t -> rig(5.2f, 0.6f, 0.7f, 9f, 0f, 0.8f, 74f, shake = 0.03f) }),
    // attention slips
    Trailer.Shot("crash", 108, 21, 79f, NIGHT, lane = floatArrayOf(0f, R), setup = { weave(6); ignite(); meet(0.24f, 1, Kind.TRUCK, 3, 0.3f) },
        rate = { t -> if (t < 0.26f) 1f else 0.30f + 0.45f * ramp(0.40f, 1.1f, t) },
        cam = { t -> val h = 0.25f; val k = ss(h, h + 1.2f, t); val kick = (1f - ss(h, h + 0.6f, t)) * ss(h - 0.02f, h, t)
            rig(mix(1.6f, -0.6f, k), mix(-4.6f, -5.2f, k), mix(0.55f, 0.85f, k), mix(1.6f, 1.2f, k), 0f, 0.95f, 60f, shake = 0.02f + 0.30f * kick); roll = 0.05f * kick * sin(t * 40f) }),
    // ... and again
    Trailer.Shot("again", 120, 9, 14f, DAY, hud = true, lane = floatArrayOf(0f, R, 0.02f, -0.74f, 0.96f, 0.74f), setup = { meet(0.52f, 1, Kind.CAR, 1, 0.33f); meet(1.50f, 0, Kind.VAN, 5, 0.33f); meet(2.6f, 1, Kind.TRUCK, 4, 0.33f); coins(0.55f, 3, -0.8f, 6f) }),
    Trailer.Shot("card", 264, 21, 53f, DUSK, lane = floatArrayOf(0f, R),
        cam = { t -> orbit(17f - 2.4f * t, 6.9f, 0.70f, 1.45f, 44f, ahead = 5f, lat = -2.7f, narrow = 1f) }),
)

/** The 15 s upright cut: its own framings, since a crop of the wide picture would lose the traffic. */
val UPRIGHT = listOf(
    Trailer.Shot("v_hook", 144, 21, 52f, DUSK, lane = floatArrayOf(0f, 0.95f, 0.16f, 1.6f, 0.44f, -0.74f, 1.16f, -1.2f), rate = slow(0.96f, 1.22f, 1.98f, 2.34f, 0.085f),
        setup = { ignite(); meet(1.04f, 1, Kind.TRUCK, 3, 0.62f); meet(2.60f, 0, Kind.CAR, 6, 0.45f) },
        cam = { t -> val k = ss(0.88f, 2.24f, t); val e = ss(0f, 0.8f, t)
            orbit(mix(7f, 150f, k), mix(mix(5.4f, 6.2f, e), 5.0f, k), mix(mix(1.7f, 0.8f, e), 0.95f, k), mix(1.5f, 1.15f, k), mix(82f, 82f, k), ahead = mix(8f, 0.4f, ss(0.85f, 1.5f, t)), lat = mix(0.1f, 0.2f, k))
            roll = 0.07f * ss(0.46f, 0.78f, t) * (1f - ss(0.82f, 1.25f, t)) }),
    Trailer.Shot("v_dodge", 96, 9, 20f, DAY, hud = true, lane = floatArrayOf(0f, -0.72f, 0.26f, 0.74f, 1.16f, -0.74f), cam = { tall() },
        setup = { meet(-0.08f, 1, Kind.VAN, 5, 0.33f); meet(0.86f, 0, Kind.CAR, 9, 0.33f); meet(1.74f, 1, Kind.TRUCK, 4, 0.33f); meet(3.0f, 0, Kind.CAR, 1, 0.33f) }),
    Trailer.Shot("v_grab", 48, 33, 52f, DAY, lane = floatArrayOf(0f, 0f), rate = { 0.42f },
        setup = { coins(0.03f, 12, 0f, 2.6f); meet(1.6f, 1, Kind.CAR, 7) },
        cam = { t -> val k = ss(0f, 0.8f, t); rig(mix(-9.5f, -7.4f, k), mix(1.7f, 1.4f, k), mix(1.1f, 0.8f, k), -1.5f, 0.30f, 1.5f, 66f) }),
    Trailer.Shot("v_smash", 72, 57, 60f, DUSK, lane = floatArrayOf(0f, R), rate = slow(0.40f, 0.50f, 0.80f, 1.15f, 0.22f),
        setup = { shielded(); meet(0.35f, 1, Kind.CAR, 2, 0.4f); meet(2.2f, 0, Kind.VAN, 1) },
        cam = { t -> val k = ss(0.1f, 1.3f, t); rig(mix(-7.2f, -12.0f, ss(0.1f, 0.7f, t)), mix(1.4f, 1.0f, k), 0.55f, 1.2f, mix(-0.4f, -0.9f, k), mix(1.7f, 3.0f, k), 74f) }),
    Trailer.Shot("v_nitro", 72, 21, 69f, NIGHT, hud = true, lane = floatArrayOf(0f, L, 0.06f, -0.75f, 0.60f, 0.75f), nitro = 0.02f, cam = { t -> tall(ss(0f, 0.5f, t)) },
        setup = { meet(0.46f, 1, Kind.CAR, 9, 0.4f); meet(1.02f, 0, Kind.VAN, 5, 0.4f); meet(2.0f, 1, Kind.TRUCK, 3, 0.4f) }),
    Trailer.Shot("v_clock", 138, 57, 86f, P + 8.1f, lane = floatArrayOf(0f, R, 0.5f, 0.8f, 1.5f, -0.8f), cam = { t -> tall(0f, 0.9f * ss(0f, 2.4f, t)) },
        setup = { meet(0.95f, 0, Kind.CAR, 9, 0.4f); meet(2.05f, 1, Kind.VAN, 5, 0.4f); meet(3.4f, 0, Kind.CAR, 7, 0.4f) },
        each = { t -> world.forceEnvTime(if (t < 0.2f) P + 20f else if (t < 1.2f) 2 * P + 8f * ((t - 0.62f) / 0.36f).coerceIn(0.001f, 1f) else 3 * P + 8f * ((t - 1.42f) / 0.36f).coerceIn(0.001f, 1f)) }),
    Trailer.Shot("v_crash", 54, 21, 79f, NIGHT, lane = floatArrayOf(0f, R), setup = { weave(6); ignite(); meet(0.12f, 1, Kind.TRUCK, 3, 0.3f) },
        rate = { t -> if (t < 0.14f) 1f else 0.30f + 0.45f * ramp(0.40f, 1.1f, t) },
        cam = { t -> val h = 0.13f; val k = ss(h, h + 1.2f, t); val kick = (1f - ss(h, h + 0.6f, t)) * ss(h - 0.02f, h, t)
            rig(mix(2.6f, 1.0f, k), mix(-6.4f, -6.8f, k), mix(0.7f, 1.0f, k), mix(1.1f, 0.8f, k), 0f, 1.5f, 80f, shake = 0.02f + 0.30f * kick); roll = 0.05f * kick * sin(t * 40f) }),
    Trailer.Shot("v_again", 48, 9, 14f, DAY, hud = true, lane = floatArrayOf(0f, R, 0f, -0.74f), cam = { tall() }, setup = { meet(0.54f, 1, Kind.CAR, 1, 0.33f); meet(1.5f, 0, Kind.VAN, 5, 0.33f); coins(0.40f, 3, -0.8f, 6f) }),
    Trailer.Shot("v_card", 180, 21, 53f, DUSK, lane = floatArrayOf(0f, R), cam = { t -> orbit(-15f + 5f * t, 8.2f, 1.0f, 2.7f, 66f, ahead = 5f, lat = -0.2f, narrow = 1f) }),
)

/** The launcher icon: a square still (`trailer DIR icon 1` at 1296x1296); its middle two thirds are what a launcher shows. */
val ICON = listOf(
    Trailer.Shot("icon", 1, 21, 53f, DUSK, lane = floatArrayOf(0f, R), setup = { ignite() }, cam = { orbit(20f, 10.2f, 1.45f, 0.74f, 35f, ahead = -0.6f, lat = 0.28f, narrow = 1f) }),
)

/** The chase camera for a tall frame: further back, a wider vertical field, the horizon at two fifths. */
private fun Trailer.tall(boost: Float = 0f, rise: Float = 0f) {
    val x = world.x
    tallX += (x - tallX) * 0.02f
    rig(8.6f + 0.6f * boost + rise, tallX * 0.8f - x, 2.7f + rise, 17f, tallX * 0.65f - x, 1.2f, 72f + 12f * boost, shake = 0.012f + 0.03f * boost)
}

/** The shield is already up when the shot begins. */
private fun Trailer.shielded() { pickup(Pickup.SHIELD, 1f, world.x); repeat(40) { world.update(Trailer.DT, 0f, false, false) } }

/** A stretch of real driving before the shot: [n] near misses in a row, so that the run has a combo to lose. */
private fun Trailer.weave(n: Int) {
    val v = world.cruise * 0.4f
    for (k in 0 until n) world.traffic.placeForTest(Kind.CAR, k % 2, world.s + 22.0 + k * 36.0 * 0.62, v)
    repeat((n * 0.95f * 60).toInt()) { i ->
        var next: com.endlessdrive.core.Obstacle? = null
        for (q in 0 until world.traffic.count) { val o = world.traffic.get(q); if (o.s + 3.6 > world.s) { next = o; break } }
        drive(if (next == null) Cfg.LANE_RIGHT_X else if (next.lane == 0) 0.76f else -0.76f)
    }
    world.traffic.clearAll(); repeat(50) { drive(Cfg.LANE_RIGHT_X) }
}

private fun Trailer.ignite() { repeat(20) { world.update(Trailer.DT, 0f, false, it == 0) } }

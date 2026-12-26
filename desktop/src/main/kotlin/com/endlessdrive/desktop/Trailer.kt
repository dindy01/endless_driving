package com.endlessdrive.desktop

import com.endlessdrive.core.Cfg
import com.endlessdrive.core.Kind
import com.endlessdrive.core.Pickup
import com.endlessdrive.core.World
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * The advertising trailer as a deterministic script. Everything on screen is the game's own simulation and renderer:
 * a shot picks a place on a seeded road, stages traffic, steers the car along [Shot.lane] and either keeps the game's
 * camera or flies one of its own. Lengths are in 60 Hz frames; the music runs at 150 bpm, so a beat is 24 frames.
 */
class Trailer(val world: World) {
    class Shot(
        val name: String, val frames: Int,
        /** Where: road seed, seconds driven before the shot starts, time of day (seconds of the environment cycle). */
        val seed: Long, val skip: Float, val env: Float,
        /** What the car does: pairs of (simulated second, lateral target). */
        val lane: FloatArray = floatArrayOf(0f, Cfg.LANE_RIGHT_X),
        val nitro: Float = -1f, val brake: Float = -1f, val hud: Boolean = false,
        /** Speed of time at a given second of the shot. */
        val rate: (Float) -> Float = { 1f },
        val setup: Trailer.() -> Unit = {},
        /** Camera of the shot at time t, or null for the game's own. */
        val cam: (Trailer.(Float) -> Unit)? = null,
        val each: Trailer.(Float) -> Unit = {},
    )

    lateinit var shot: Shot; private set
    /** Seconds since the shot began, on the viewer's clock and in the simulation. */
    var t = 0f; private set
    var sim = 0f; private set
    var steer = 0f; private set
    var brake = false; private set
    /** back, lateral, up, look ahead, lateral, up, field of view: see Renderer.freeCamera. */
    val cam = FloatArray(7)
    var roll = 0f
    /** Lagging lateral position of the upright chase camera. */
    var tallX = 0f

    fun begin(s: Shot) {
        shot = s; t = 0f; sim = 0f; steer = 0f; brake = false; roll = 0f
        world.traffic.keepBehind = Cfg.DESPAWN_BEHIND
        world.startRun(s.seed)
        val d = Driver()
        repeat((s.skip * 60).toInt()) { world.update(DT, d.steer(world), false, false); if (world.state == World.OVER || world.state == World.CRASHING) world.revive() }
        world.forceEnvTime(s.env)
        world.traffic.clearAll(); world.traffic.spawningEnabled = false; world.traffic.keepBehind = 400f
        for (p in world.pickups) p.active = false
        // settle on the first lane target, with nitro full and no combo left over
        repeat(600) { steerTo(s.lane[1], DT); world.update(DT, steer, false, false) }
        world.forceEnvTime(s.env)
        s.setup(this)
        tallX = world.x
        s.cam?.invoke(this, 0f)
    }

    private fun steerTo(x: Float, dt: Float) {
        val drift = -Cfg.DRIFT_K * world.road.curvature(world.s) * world.speed * world.speed
        val want = ((x - world.x) * 1.15f - drift.coerceIn(-Cfg.DRIFT_MAX, Cfg.DRIFT_MAX) / 7f).coerceIn(-1f, 1f)
        steer += (want - steer) * (1f - exp(-dt * 14f))
    }

    /** One frame towards [x] before the cameras roll. */
    fun drive(x: Float) { steerTo(x, DT); world.update(DT, steer, false, false) }

    fun advance(dt: Float) {
        val s = shot; val d = dt * s.rate(t)
        var x = s.lane[1]
        for (i in s.lane.indices step 2) if (sim >= s.lane[i]) x = s.lane[i + 1]
        if (world.state == World.RUNNING) steerTo(x, d) else steer = 0f
        brake = s.brake >= 0f && sim >= s.brake
        world.update(d, steer, brake, s.nitro >= 0f && sim >= s.nitro && sim < s.nitro + 0.1f)
        t += dt; sim += d
        s.each(this, t)
        s.cam?.invoke(this, t)
    }

    // ------------------------------------------------------------------ staging

    /** Distance the car covers in [time] simulated seconds from the start of the shot. */
    private fun reach(time: Float): Float {
        var v = world.speed; var d = 0f; var at = 0f; val n = shot.nitro; val h = 1f / 240f
        val on = world.boosting
        while (at < time) {
            val b = on || (n in 0f..at && at < n + Cfg.NITRO_DURATION); val top = world.cruise * (if (b) Cfg.NITRO_MULT else 1f)
            v = if (v < top) minOf(top, v + (if (b) Cfg.ACCEL_NITRO else Cfg.ACCEL) * h) else maxOf(top, v - Cfg.DECEL_COAST * h)
            d += v * h; at += h
        }
        return d
    }

    /** Puts a vehicle where the car's nose draws level with its tail after [at] seconds. */
    fun meet(at: Float, lane: Int, kind: Int, look: Int, pace: Float = 0.5f, dx: Float = 0f) {
        val v = world.cruise * pace
        val o = world.traffic.placeForTest(kind, lane, world.s + reach(at) - v * at + Kind.HALF_L[kind] + Cfg.PLAYER_HALF_L, v)
        o.color = look % 8; o.id = look; o.x += dx
    }

    /** A line of coins the car reaches from [at] on. */
    fun coins(at: Float, n: Int, x: Float, gap: Float = 7f) = repeat(n) { k -> pickup(Pickup.COIN, reach(at) + k * gap, x) }
    fun pickup(kind: Int, ahead: Float, x: Float) { val p = world.pickups.first { !it.active }; p.kind = kind; p.s = world.s + ahead; p.x = x; p.active = true }

    // ------------------------------------------------------------------ cameras

    fun ss(a: Float, b: Float, x: Float): Float { val q = ((x - a) / (b - a)).coerceIn(0f, 1f); return q * q * (3 - 2 * q) }
    fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k
    /** Operator's hands: slow, smooth wander. */
    fun sway(t: Float, f: Float, seed: Float) = 0.6f * sin(t * f + seed) + 0.4f * sin(t * f * 2.3f + seed * 2.1f)

    /** Camera [back] behind and [side] to the right of the car, [up] high, looking at a point [ahead]/[lat]/[h] from it. */
    fun rig(back: Float, side: Float, up: Float, ahead: Float, lat: Float, h: Float, fov: Float, follow: Float = 1f, shake: Float = 0.012f) {
        val x = world.x * follow
        cam[0] = back; cam[1] = x + side + shake * sway(t, 9f, 1f); cam[2] = up + shake * sway(t, 11f, 4f)
        cam[3] = ahead; cam[4] = x + lat + shake * sway(t, 7f, 2f); cam[5] = h + shake * sway(t, 8f, 5f); cam[6] = fov
    }

    /** Circles the car: 0 = behind, 90 = on its left, 180 = in front. */
    fun orbit(deg: Float, r: Float, up: Float, h: Float, fov: Float, ahead: Float = 0f, lat: Float = 0f, narrow: Float = 0.8f) {
        val a = deg * PI.toFloat() / 180f
        rig(r * cos(a), -r * sin(a) * narrow, up, ahead, lat, h, fov)
    }

    companion object { const val DT = 1f / 60f }
}

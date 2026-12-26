package com.endlessdrive.desktop

import com.endlessdrive.core.Cfg
import com.endlessdrive.core.Kind
import com.endlessdrive.core.World

/**
 * The gameplay film as a deterministic script: every call sequence gives the same frames, so the picture (Shots),
 * the HUD (the app's FilmHudTest) and the sound are rendered separately and still line up exactly.
 */
class Reel(val world: World) {
    class Part(val name: String, val seconds: Float, val seed: Long, val skip: Float, val env: Float?, val nitroAt: Float = -1f, val brakeAt: Float = -1f, val crash: Boolean = false)

    private var driver = Driver()
    private lateinit var part: Part
    private var t = 0f
    var steer = 0f; private set
    var brake = false; private set
    var nitro = false; private set

    fun begin(index: Int) {
        part = PARTS[index]; driver = Driver(); live = false; t = 0f; steer = 0f; brake = false; nitro = false
        if (part.name == "menu") { world.enterAttract(part.seed); repeat((part.skip * 60).toInt()) { world.update(DT, 0f, false, false) }; return }
        world.startRun(part.seed)
        part.env?.let { world.forceEnvTime(it) }
        repeat((part.skip * 60).toInt()) { advance(); if (world.state == World.OVER) world.revive() }
        part.env?.let { world.forceEnvTime(it) }
        t = 0f; live = true
    }
    private var live = false

    fun advance() {
        val run = world.state == World.RUNNING
        steer = if (run) driver.steer(world) else 0f
        nitro = part.nitroAt >= 0f && t >= part.nitroAt && t < part.nitroAt + 0.12f
        brake = part.brakeAt >= 0f && t >= part.brakeAt && t < part.brakeAt + 0.7f
        if (live && part.crash && t > part.seconds - 2.6f) steer = 0f          // attention slips
        world.update(DT, steer, brake, nitro)
        t += DT
        if (live && part.crash && t > part.seconds - 2.62f && t < part.seconds - 2.60f) world.traffic.placeForTest(Kind.CAR, if (world.x < 0) 0 else 1, world.s + 24.0, 9f)
        if (!part.crash && world.state == World.OVER) world.revive()
    }

    companion object {
        const val DT = 1f / 60f
        private val P = Cfg.ENV_PHASE_S
        val PARTS = listOf(
            Part("menu", 4f, 21, 3f, null),
            Part("day", 9f, 21, 17f, 30f, nitroAt = 4.2f),
            Part("dusk", 8f, 21, 58f, P + 32f, nitroAt = 5f),
            Part("night", 7f, 21, 74f, 2 * P + 34f),
            Part("rain", 7f, 21, 34f, 3 * P + 25f, brakeAt = 4.5f),
            Part("crash", 5f, 21, 106f, 30f, crash = true),
        )
        fun frames(i: Int) = (PARTS[i].seconds * 60 + 0.5f).toInt()
    }
}

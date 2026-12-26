package com.endlessdrive.engine

import com.endlessdrive.core.Cfg
import com.endlessdrive.core.World
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** Runs the complete renderer against a driver that accepts everything: finds scenery that breaks the code, on any road. */
class RendererSoakTest {
    private var next = 1
    private val gl = Proxy.newProxyInstance(Gl::class.java.classLoader, arrayOf(Gl::class.java)) { _, m, _ ->
        when (m.returnType) {
            Int::class.javaPrimitiveType -> next++
            Boolean::class.javaPrimitiveType -> true
            Float::class.javaPrimitiveType -> 1f
            String::class.java -> ""
            else -> null
        }
    } as Gl

    private fun drive(quality: Quality, seeds: LongRange, seconds: Int) {
        val r = Renderer(quality); r.init(gl); r.resize(1280, 592)
        val w = World(); var km = 0.0
        for (seed in seeds) {
            w.startRun(seed)
            val start = w.s
            for (i in 0 until seconds * 20) {
                val lane = if (((w.s / 160).toInt() and 1) == 0) Cfg.LANE_RIGHT_X else -Cfg.LANE_RIGHT_X
                w.update(0.05f, (lane - w.x) * 0.4f, false, i % 200 == 0)
                if (w.state == World.OVER) w.revive()
                try { r.draw(w, 0.05f) } catch (e: Throwable) { throw AssertionError("seed $seed at ${w.s} m, quality ${quality}", e) }
            }
            km += (w.s - start) / 1000
        }
        println("%.0f km rendered".format(km)); assertTrue(km > 1)
    }

    @Test fun low() = drive(Quality.LOW, 1L..60L, 60)
    @Test fun medium() = drive(Quality.MEDIUM, 61L..100L, 60)
    @Test fun high() = drive(Quality.HIGH, 101L..130L, 60)
}

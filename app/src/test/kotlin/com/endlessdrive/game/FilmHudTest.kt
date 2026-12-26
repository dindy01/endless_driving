package com.endlessdrive.game

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import com.endlessdrive.core.World
import com.endlessdrive.desktop.Reel
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer

/**
 * Renders the real HUD over the same scripted run the desktop harness films (needs ffmpeg). Skipped unless asked for:
 *   FILM_HUD=out-dir ./gradlew :app:testDebugUnitTest --tests '*FilmHudTest*'
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, qualifiers = "w720dp-h405dp-land-xhdpi")
class FilmHudTest {
    @Test
    fun hudLayer() {
        val dir = System.getenv("FILM_HUD")
        assumeTrue(dir != null)
        val w = 1920; val h = 1080
        val controller = GameController()
        val hud = HudView(RuntimeEnvironment.getApplication(), null)
        hud.controller = controller; hud.active = true; hud.fixedStep = Reel.DT
        hud.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        hud.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val canvas = Canvas(bmp)
        val bytes = ByteArray(w * h * 4); val buf = ByteBuffer.wrap(bytes)
        val reel = Reel(controller.world)
        val d = hud.resources.displayMetrics.density
        for (part in Reel.PARTS.indices) {
            reel.begin(part)
            val ff = ProcessBuilder("ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "${w}x$h", "-r", "60", "-i", "-",
                "-c:v", "qtrle", "$dir/hud$part.mov").redirectError(ProcessBuilder.Redirect.INHERIT).start()
            var down = false; var knob = 0f; var over = false
            ff.outputStream.use { o ->
                for (i in 0 until Reel.frames(part)) {
                    reel.advance()
                    val running = controller.world.state == World.RUNNING
                    // a thumb on the pad, moved with the lag of a real one
                    knob += ((reel.steer * 58f) - knob) * 0.22f
                    if (running && !over) {
                        val x = 120f * d + knob * d; val y = h - 64f * d
                        val e = MotionEvent.obtain(0L, i * 16L, if (down) MotionEvent.ACTION_MOVE else MotionEvent.ACTION_DOWN, if (down) x else 120f * d, y, 0)
                        hud.onTouchEvent(e); e.recycle(); down = true
                    } else if (down) { val e = MotionEvent.obtain(0L, i * 16L, MotionEvent.ACTION_CANCEL, 0f, 0f, 0); hud.onTouchEvent(e); e.recycle(); down = false; over = true }
                    controller.brake = reel.brake
                    bmp.eraseColor(0)
                    if (part > 0 && !over) hud.draw(canvas)
                    buf.rewind(); bmp.copyPixelsToBuffer(buf); o.write(bytes)
                }
            }
            check(ff.waitFor() == 0)
        }
    }
}

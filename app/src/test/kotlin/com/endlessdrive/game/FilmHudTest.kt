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

    /** The same for the trailer's gameplay shots, and the game-over screen its crash leads to: TRAILER_HUD=out-dir. */
    @Test
    fun trailerLayer() {
        val dir = System.getenv("TRAILER_HUD")
        assumeTrue(dir != null)
        val only = System.getenv("TRAILER_ONLY")?.split(',')
        for (shot in (com.endlessdrive.desktop.TRAILER + com.endlessdrive.desktop.UPRIGHT).filter { it.hud && (only == null || it.name in only) }) {
            val up = shot.name.startsWith("v_"); val w = if (up) 1080 else 1920; val h = if (up) 1480 else 1080
            val controller = GameController()
            val hud = HudView(RuntimeEnvironment.getApplication(), null)
            hud.controller = controller; hud.active = true; hud.fixedStep = Reel.DT
            hud.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            hud.layout(0, 0, w, h)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val canvas = Canvas(bmp)
            val bytes = ByteArray(w * h * 4); val buf = ByteBuffer.wrap(bytes)
            val d = hud.resources.displayMetrics.density
            val tr = com.endlessdrive.desktop.Trailer(controller.world); tr.begin(shot)
            repeat(90) { bmp.eraseColor(0); hud.draw(canvas) }
            val ff = ProcessBuilder("ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "${w}x$h", "-r", "60", "-i", "-",
                "-c:v", "qtrle", "$dir/${shot.name}.mov").redirectError(ProcessBuilder.Redirect.INHERIT).start()
            var down = false; var knob = 0f
            ff.outputStream.use { o ->
                for (i in 0 until shot.frames) {
                    repeat(8) { tr.advance(Reel.DT / 8) }
                    knob += ((tr.steer * 58f) - knob) * 0.22f
                    val e = MotionEvent.obtain(0L, i * 16L, if (down) MotionEvent.ACTION_MOVE else MotionEvent.ACTION_DOWN, 120f * d + (if (down) knob * d else 0f), h - 64f * d, 0)
                    hud.onTouchEvent(e); e.recycle(); down = true
                    bmp.eraseColor(0); hud.draw(canvas)
                    buf.rewind(); bmp.copyPixelsToBuffer(buf); o.write(bytes)
                }
            }
            check(ff.waitFor() == 0)
        }
    }

    @Test
    @Config(application = TestApp::class, qualifiers = "w640dp-h360dp-land-xxhdpi")
    fun trailerGameOver() {
        val dir = System.getenv("TRAILER_HUD")
        assumeTrue(dir != null)
        GameSurface.glEnabled = false; Audio.threadEnabled = false
        val a = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val idle = { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        val root = a.findViewById<View>(R.id.root); root.setBackgroundColor(0)
        a.findViewById<View>(R.id.btnPlay).performClick(); idle()
        a.stepFrames(1)
        val tr = com.endlessdrive.desktop.Trailer(a.controller.world); tr.begin(com.endlessdrive.desktop.TRAILER.first { it.name == "crash" })
        repeat(30) { tr.advance(Reel.DT) }
        ((RuntimeEnvironment.getApplication() as DriveApp).ads as FakeAds).hasRewarded = false   // no ad loaded: only Retry and Menu
        a.stepFrames(200); idle()
        val retry = a.findViewById<View>(R.id.btnRetry); val at = IntArray(2)
        for (pressed in listOf(false, true)) {
            retry.isPressed = pressed; idle()
            val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bmp))
            java.io.File(dir, if (pressed) "over_pressed.png" else "over.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        retry.getLocationInWindow(at); println("retry at ${at[0]},${at[1]} ${retry.width}x${retry.height} of ${root.width}x${root.height}")
    }
}

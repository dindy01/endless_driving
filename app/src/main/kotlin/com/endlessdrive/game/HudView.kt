package com.endlessdrive.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.endlessdrive.core.Cfg
import com.endlessdrive.core.World
import kotlin.math.abs

/**
 * In-game HUD (score, speed, boost meter, shield timer, combo) and the on-screen controls
 * (analog steering pad, brake, nitro, pause). Drawn with Canvas over the GL surface.
 * Numbers are formatted into a reusable char buffer: onDraw allocates nothing.
 */
class HudView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var controller: GameController? = null
    var onPauseTapped: (() -> Unit)? = null
    /** true while a run is on screen and accepting input. */
    var active = false
        set(v) {
            field = v
            if (!v) releaseAll()
            invalidate()
        }
    var tiltMode = false
        set(v) { field = v; releaseAll(); invalidate() }
    private var insetL = 0f; private var insetT = 0f; private var insetR = 0f; private var insetB = 0f

    private val d = resources.displayMetrics.density
    private val bold: Typeface = font(R.font.display_black, "sans-serif-black")
    private val semi: Typeface = font(R.font.display_semi, "sans-serif-medium")
    private fun font(id: Int, fallback: String): Typeface =
        try { ResourcesCompat.getFont(context, id) } catch (_: Exception) { null } ?: Typeface.create(fallback, Typeface.NORMAL)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); typeface = bold; fontFeatureSettings = "tnum"; setShadowLayer(5f * d, 0f, 1f * d, 0x70000000) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xD0FFFFFF.toInt(); typeface = semi; letterSpacing = 0.08f; setShadowLayer(4f * d, 0f, 1f * d, 0x80000000.toInt()) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()
    private val buf = CharArray(16)

    // icons, in dp around the origin; built once
    private val flame = Path().apply {
        moveTo(1f, -17f); cubicTo(3f, -9f, 12f, -5f, 11f, 5f); cubicTo(10.4f, 12.5f, 5f, 16f, 0f, 16f); cubicTo(-6f, 16f, -11f, 12f, -11f, 5f)
        cubicTo(-11f, 0f, -8f, -3f, -6.5f, -7f); cubicTo(-5f, -4f, -4f, -3f, -2.6f, -2.6f); cubicTo(-3f, -8f, -2f, -13f, 1f, -17f); close()
        moveTo(0.4f, 12.6f); cubicTo(3.6f, 12.6f, 5.4f, 10f, 5f, 7.2f); cubicTo(4.7f, 5f, 2.4f, 3.6f, 1.6f, 0.6f); cubicTo(-0.6f, 3.4f, -4.6f, 5f, -4.6f, 8.4f); cubicTo(-4.6f, 11f, -2.4f, 12.6f, 0.4f, 12.6f); close()
        fillType = Path.FillType.EVEN_ODD
    }
    private val bang = Path().apply { addRoundRect(-1.7f, -6.5f, 1.7f, 2.2f, 1.6f, 1.6f, Path.Direction.CW); addCircle(0f, 5.4f, 1.9f, Path.Direction.CW) }
    private val brakeRing = Path().apply {
        addCircle(0f, 0f, 11f, Path.Direction.CW)
        addArc(-16f, -16f, 16f, 16f, 140f, 80f); addArc(-16f, -16f, 16f, 16f, -40f, 80f)
    }
    private val chevron = Path().apply { moveTo(-3.5f, -7f); lineTo(3.5f, 0f); lineTo(-3.5f, 7f) }
    private val shieldIcon = Path().apply { moveTo(0f, -9f); lineTo(8f, -6f); lineTo(8f, 0f); cubicTo(8f, 5f, 4f, 8.5f, 0f, 10f); cubicTo(-4f, 8.5f, -8f, 5f, -8f, 0f); lineTo(-8f, -6f); close() }
    private val veil = Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 0f, 130f * d, 0x66060A12, 0x00060A12, android.graphics.Shader.TileMode.CLAMP) }
    private val numText = Paint(text)
    /** Film rendering steps the HUD at a fixed rate; 0 = real time. */
    var fixedStep = 0f
    private var hint = 1f; private var lastCoins = 0; private var coinPulse = 0f; private var shownScore = 0f; private var lastDraw = 0L

    private fun icon(canvas: Canvas, p: Path, x: Float, y: Float, scale: Float, paint: Paint) {
        canvas.save(); canvas.translate(x, y); canvas.scale(scale, scale); canvas.drawPath(p, paint); canvas.restore()
    }

    // control geometry (px), computed in layout()
    private var nitroX = 0f; private var nitroY = 0f; private var nitroR = 0f
    private var brakeX = 0f; private var brakeY = 0f; private var brakeR = 0f
    private var pauseX = 0f; private var pauseY = 0f; private var pauseR = 0f
    private var steerRange = 0f
    private var padY = 0f

    // pointers
    private var steerId = -1; private var steerAnchor = 0f; private var steerNow = 0f
    private var brakeId = -1; private var nitroId = -1

    fun setInsets(l: Int, t: Int, r: Int, b: Int) {
        insetL = l.toFloat(); insetT = t.toFloat(); insetR = r.toFloat(); insetB = b.toFloat()
        layoutControls()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = layoutControls()

    private fun layoutControls() {
        val w = width.toFloat(); val h = height.toFloat()
        nitroR = 44f * d; brakeR = 38f * d; pauseR = 20f * d
        nitroX = w - insetR - 70f * d; nitroY = h - insetB - 84f * d
        brakeX = nitroX - 112f * d; brakeY = h - insetB - 58f * d
        pauseX = w - insetR - 34f * d; pauseY = insetT + 34f * d
        steerRange = 62f * d
        padY = h - insetB - 64f * d
    }

    private fun releaseAll() {
        steerId = -1; brakeId = -1; nitroId = -1
        controller?.let { if (!tiltMode) it.steer = 0f; it.brake = false; it.nitro = false }
    }

    // ------------------------------------------------------------------ input

    private fun inCircle(x: Float, y: Float, cx: Float, cy: Float, r: Float): Boolean {
        val dx = x - cx; val dy = y - cy
        return dx * dx + dy * dy <= r * r
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val c = controller ?: return false
        if (!active) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val x = e.getX(i); val y = e.getY(i)
                if (inCircle(x, y, pauseX, pauseY, pauseR * 1.6f)) {
                    onPauseTapped?.invoke()
                    return true
                }
                if (inCircle(x, y, nitroX, nitroY, nitroR * 1.25f)) { nitroId = id; c.nitro = true }
                else if (inCircle(x, y, brakeX, brakeY, brakeR * 1.3f)) { brakeId = id; c.brake = true }
                else if (x < width * 0.55f) {
                    if (tiltMode) { brakeId = id; c.brake = true }
                    else if (steerId < 0) { steerId = id; steerAnchor = x; steerNow = x; c.steer = 0f }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (steerId >= 0) {
                    val i = e.findPointerIndex(steerId)
                    if (i >= 0) {
                        steerNow = e.getX(i)
                        // let the anchor follow once the thumb travels past full lock, so reversing is immediate
                        if (steerNow - steerAnchor > steerRange) steerAnchor = steerNow - steerRange
                        if (steerAnchor - steerNow > steerRange) steerAnchor = steerNow + steerRange
                        c.steer = shape((steerNow - steerAnchor) / steerRange)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(e.actionIndex)
                if (id == steerId) { steerId = -1; c.steer = 0f }
                if (id == brakeId) { brakeId = -1; c.brake = false }
                if (id == nitroId) { nitroId = -1; c.nitro = false }
            }
            MotionEvent.ACTION_CANCEL -> releaseAll()
        }
        invalidate()
        return true
    }

    // ------------------------------------------------------------------ drawing

    private fun digits(value: Int): Int {
        var v = if (value < 0) 0 else value
        var n = 0
        do { buf[buf.size - 1 - n] = ('0' + v % 10); v /= 10; n++ } while (v > 0 && n < buf.size)
        return n
    }

    private fun drawNumber(canvas: Canvas, value: Int, x: Float, y: Float, p: Paint) {
        val n = digits(value)
        canvas.drawText(buf, buf.size - n, n, x, y, p)
    }

    /** Slanted meter: [k] 0..1 filled. */
    private fun meter(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, k: Float, color: Int) {
        canvas.save(); canvas.translate(x, y); canvas.skew(-0.35f, 0f)
        fill.color = 0x59000000; canvas.drawRect(0f, 0f, w, h, fill)
        fill.color = color; canvas.drawRect(0f, 0f, w * k.coerceIn(0f, 1f), h, fill)
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) {
        val c = controller ?: return
        if (!active) return
        val w = c.world
        val now = System.nanoTime()
        val dt = if (lastDraw == 0L) 0f else ((now - lastDraw) * 1e-9f).coerceIn(0f, 0.1f)
        lastDraw = now
        return paint(canvas, c, w, if (fixedStep > 0f) fixedStep else dt)
    }

    private fun paint(canvas: Canvas, c: GameController, w: World, dt: Float) {
        val left = insetL + 22f * d
        val top = insetT + 16f * d

        // a soft veil keeps white figures readable against a bright sky
        canvas.drawRect(0f, 0f, width.toFloat(), 130f * d, veil)

        // ---- score and coins, top left
        if (w.score < shownScore || shownScore == 0f) shownScore = w.score.toFloat() else shownScore += (w.score - shownScore) * (1f - kotlin.math.exp(-dt * 14f)) + 0.01f
        text.textSize = 34f * d; text.textAlign = Paint.Align.LEFT; text.color = WHITE
        drawNumber(canvas, if (w.score - shownScore < 2f) w.score else shownScore.toInt(), left, top + 26f * d, text)
        if (w.coins != lastCoins) { if (w.coins > lastCoins) coinPulse = 1f; lastCoins = w.coins }
        coinPulse = (coinPulse - dt * 4f).coerceAtLeast(0f)
        val cr = (7f + 2.5f * coinPulse) * d
        fill.color = GOLD; canvas.drawCircle(left + 8f * d, top + 44f * d, cr, fill)
        fill.color = 0xFFB07A10.toInt(); canvas.drawCircle(left + 8f * d, top + 44f * d, cr * 0.62f, fill)
        fill.color = 0xFFFFE08A.toInt(); canvas.drawCircle(left + 8f * d, top + 44f * d, cr * 0.44f, fill)
        numText.textSize = 17f * d; numText.textAlign = Paint.Align.LEFT; numText.color = WHITE
        drawNumber(canvas, w.coins, left + 21f * d, top + 50f * d, numText)

        // ---- speed, top right
        val right = pauseX - pauseR - 20f * d
        label.textAlign = Paint.Align.RIGHT; label.textSize = 12f * d; label.color = DIM
        canvas.drawText("km/h", right, top + 26f * d, label)
        text.textAlign = Paint.Align.RIGHT; text.textSize = 34f * d; text.color = if (w.boosting) ICE else WHITE
        drawNumber(canvas, (w.speed * Cfg.KMH).toInt(), right - 36f * d, top + 26f * d, text)

        // ---- pause
        fill.color = GLASS; canvas.drawCircle(pauseX, pauseY, pauseR, fill)
        fill.color = WHITE
        for (e in 0..1) { val x = pauseX + (if (e == 0) -6.5f else 2.5f) * d; rect.set(x, pauseY - 7f * d, x + 4f * d, pauseY + 7f * d); canvas.drawRoundRect(rect, 1.2f * d, 1.2f * d, fill) }

        // ---- shield timer
        if (w.shieldTime > 0f) {
            val y = top + 72f * d; val blink = if (w.shieldTime < 1.3f && (w.shieldTime * 8f).toInt() % 2 == 0) 0x90 else 0xFF
            fill.color = (blink shl 24) or 0x59B9FF; icon(canvas, shieldIcon, left + 8f * d, y, d, fill)
            meter(canvas, left + 25f * d, y - 3.5f * d, 92f * d, 7f * d, w.shieldTime / Cfg.SHIELD_DURATION, (blink shl 24) or 0x59B9FF)
        }

        // ---- combo, top centre
        val cx = width * 0.5f
        if (w.combo.count > 0) {
            val pop = 1f + 0.35f * (1f - (w.sinceNearMiss / 0.22f).coerceIn(0f, 1f))
            text.textAlign = Paint.Align.CENTER; text.textSize = 38f * d * pop; text.color = GOLD
            buf[buf.size - 1] = ('0' + w.combo.multiplier); buf[buf.size - 2] = '\u00D7'
            canvas.drawText(buf, buf.size - 2, 2, cx, top + 28f * d, text)
            meter(canvas, cx - 38f * d, top + 37f * d, 80f * d, 5f * d, w.combo.timer / Cfg.COMBO_WINDOW, GOLD)
        }
        if (w.sinceNearMiss < 1.1f) {
            val k = w.sinceNearMiss / 1.1f; val a = (255 * (1f - k * k * k)).toInt() shl 24
            numText.textSize = 19f * d; numText.textAlign = Paint.Align.RIGHT; numText.color = a or 0xFFFFFF
            val y = top + 72f * d - 10f * d * (1f - (1f - k) * (1f - k))
            canvas.drawText("NEAR MISS", cx + 26f * d, y, numText)
            buf[buf.size - 1 - digits(w.lastNearMissPoints)] = '+'
            val n = digits(w.lastNearMissPoints) + 1
            numText.textAlign = Paint.Align.LEFT; numText.color = a or 0xFFC93C
            canvas.drawText(buf, buf.size - n, n, cx + 34f * d, y, numText)
        }

        // ---- nitro: the ring is the meter
        val ready = w.boostCharge >= 1f || w.boosting
        fill.color = if (w.boosting) 0xB31F7FE0.toInt() else if (ready) 0x8C1F7FE0.toInt() else GLASS
        canvas.drawCircle(nitroX, nitroY, nitroR, fill)
        stroke.strokeWidth = 4.5f * d; stroke.color = 0x40FFFFFF
        canvas.drawCircle(nitroX, nitroY, nitroR - 2f * d, stroke)
        stroke.color = if (ready) ICE else WHITE
        rect.set(nitroX - nitroR + 2f * d, nitroY - nitroR + 2f * d, nitroX + nitroR - 2f * d, nitroY + nitroR - 2f * d)
        canvas.drawArc(rect, -90f, 360f * w.boostCharge, false, stroke)
        fill.color = if (ready) WHITE else 0x8CFFFFFF.toInt()
        icon(canvas, flame, nitroX, nitroY, 1.22f * d, fill)

        // ---- brake
        fill.color = if (c.brake) 0xB3E5342A.toInt() else GLASS; canvas.drawCircle(brakeX, brakeY, brakeR, fill)
        stroke.strokeWidth = 2f * d; stroke.color = 0x59FFFFFF; canvas.drawCircle(brakeX, brakeY, brakeR - d, stroke)
        fill.color = 0xE6FFFFFF.toInt(); icon(canvas, bang, brakeX, brakeY, d, fill)
        stroke.strokeWidth = 2.6f; stroke.color = 0xE6FFFFFF.toInt(); icon(canvas, brakeRing, brakeX, brakeY, d, stroke)

        // ---- steering
        val held = steerId >= 0
        hint = if (w.time > 6f) (hint - dt).coerceAtLeast(0f) else 1f
        if (!tiltMode) {
            val ax = if (held) steerAnchor else insetL + 122f * d
            val kx = if (held) steerNow.coerceIn(ax - steerRange, ax + steerRange) else ax
            val r = 26f * d
            fill.color = if (held) GLASS else 0x40000000
            rect.set(ax - steerRange - r, padY - r, ax + steerRange + r, padY + r); canvas.drawRoundRect(rect, r, r, fill)
            stroke.strokeWidth = 2.6f * d
            stroke.color = if (held && kx < ax - 6f * d) WHITE else 0x80FFFFFF.toInt()
            icon(canvas, chevron, ax - steerRange - 4f * d, padY, -d, stroke.also { it.strokeWidth = 2.6f })
            stroke.color = if (held && kx > ax + 6f * d) WHITE else 0x80FFFFFF.toInt()
            icon(canvas, chevron, ax + steerRange + 4f * d, padY, d, stroke)
            fill.color = if (held) WHITE else 0xB3FFFFFF.toInt(); canvas.drawCircle(kx, padY, 19f * d, fill)
            if (!held && hint > 0f) { label.textAlign = Paint.Align.CENTER; label.textSize = 13f * d; label.color = ((230 * hint).toInt() shl 24) or 0xFFFFFF; canvas.drawText("Drag to steer", ax, padY - 38f * d, label) }
        } else if (hint > 0f) {
            label.textAlign = Paint.Align.LEFT; label.textSize = 13f * d; label.color = ((230 * hint).toInt() shl 24) or 0xFFFFFF
            canvas.drawText("Tilt to steer, hold the left side to brake", left, height - insetB - 24f * d, label)
        }
    }

    companion object {
        private const val WHITE = -1
        private const val DIM = 0xCCFFFFFF.toInt()
        private const val GOLD = 0xFFFFC93C.toInt()
        private const val ICE = 0xFF8FDCFF.toInt()
        private const val GLASS = 0x66101820

        /** Response curve: finer control around the centre, full authority at the ends. */
        fun shape(v: Float): Float {
            val c = v.coerceIn(-1f, 1f)
            return c * (0.5f + 0.5f * abs(c))
        }
    }
}

package bb.geo.dual.space.plus.falcon.os.app

import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.os.SystemClock

/**
 * Shared surface for cards and buttons: glass fill, touch ripple, slow neon outline sweep.
 * Typewriter and outline motion run even when the system animator scale is 0 (developer
 * "animation off"). They stop only when the in-app Battery Saver / Light mode sets [on] = false.
 */
object FalconFx {
    /** False only while the in-app battery saver / light mode is selected. */
    @Volatile var on = true

    /**
     * Typewriter effect, timer-driven so it still runs when phone animations are off.
     * Disabled only when app battery saver is on ([on] == false).
     */
    fun type(v: android.widget.TextView, full: String) {
        if (!on) {
            v.text = full
            return
        }
        var n = 0
        var shown = ""
        v.text = shown
        v.post(object : Runnable {
            override fun run() {
                if (v.text.toString() != shown) return // text was replaced elsewhere
                if (!on) {
                    v.text = full
                    return
                }
                shown = full.take(++n)
                v.text = shown
                if (n < full.length) v.postDelayed(this, 42)
            }
        })
    }

    fun surface(density: Float): Drawable {
        val base = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xF0142257.toInt(), 0xF00C1122.toInt(), 0xF0080808.toInt())
        ).apply {
            cornerRadius = 18 * density
            setStroke(density.toInt().coerceAtLeast(1), 0x442B4FD8)
        }
        val layers = LayerDrawable(arrayOf(base, Glow(density)))
        return RippleDrawable(ColorStateList.valueOf(0x5500BFFF), layers, null)
    }

    private class Glow(private val d: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * d
        }
        private val rect = RectF()
        private val turn = Matrix()
        private var shader: SweepGradient? = null
        private val tick = Runnable { invalidateSelf() }

        override fun onBoundsChange(b: Rect) {
            rect.set(b)
            rect.inset(d, d)
            shader = SweepGradient(
                rect.centerX(), rect.centerY(),
                intArrayOf(0, 0, 0xFF00BFFF.toInt(), 0xFF2B4FD8.toInt(), 0),
                floatArrayOf(0f, 0.55f, 0.75f, 0.88f, 1f)
            )
        }

        override fun draw(c: Canvas) {
            val s = shader ?: return
            val moving = on
            turn.setRotate((SystemClock.uptimeMillis() % 6000L) * 0.06f, rect.centerX(), rect.centerY())
            s.setLocalMatrix(turn)
            paint.shader = s
            c.drawRoundRect(rect, 17 * d, 17 * d, paint)
            if (moving && isVisible) scheduleSelf(tick, SystemClock.uptimeMillis() + 50)
        }

        override fun setAlpha(a: Int) { paint.alpha = a }
        override fun setColorFilter(f: ColorFilter?) { paint.colorFilter = f }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}

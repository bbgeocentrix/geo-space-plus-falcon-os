package bb.geo.dual.space.plus.falcon.os.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** Donut of storage used per app; slices follow the order of the list below it. */
class StorageChart(c: Context, private val sizes: List<Long>) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sweep = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 700
        addUpdateListener { sweep = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(MeasureSpec.getSize(w), (180 * resources.displayMetrics.density).toInt())

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val r = height / 2f - 20 * d
        val cx = width / 2f
        val cy = height / 2f
        val total = sizes.sum().coerceAtLeast(1L)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 18 * d
        paint.color = 0xFF16203A.toInt()
        canvas.drawCircle(cx, cy, r, paint)
        var start = -90f
        sizes.forEachIndexed { i, n ->
            val angle = 360f * n / total * sweep
            paint.color = colors[i % colors.size]
            canvas.drawArc(cx - r, cy - r, cx + r, cy + r, start, (angle - 2f).coerceAtLeast(0.5f), false, paint)
            start += angle
        }
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFFFFF.toInt()
        paint.textSize = 18 * d
        paint.textAlign = Paint.Align.CENTER
        val mb = sizes.sum() / 1048576 * sweep
        canvas.drawText(if (mb >= 1024) String.format("%.2f GB", mb / 1024) else "${mb.toInt()} MB", cx, cy + 2 * d, paint)
        paint.textSize = 11 * d
        paint.color = 0xFF00BFFF.toInt()
        canvas.drawText("${sizes.size} apps", cx, cy + 20 * d, paint)
    }

    companion object {
        val colors = intArrayOf(0xFF2B4FD8.toInt(), 0xFF00BFFF.toInt(), 0xFF7C5CFF.toInt(), 0xFF22D3A6.toInt(), 0xFFFFB020.toInt(), 0xFFFF5C8A.toInt())
        val dots = arrayOf("🔵", "🩵", "🟣", "🟢", "🟠", "🔴")
    }
}

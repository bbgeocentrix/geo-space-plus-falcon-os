package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * v3.31 shared status overlay view: colored topic-matched SVG icons
 * (st_*) + values, grouped into 1-20 rows by [StatusMetrics.buildRows].
 * Used by both the in-game overlay (GameTools) and the floating
 * Bubble overlay so both always look identical.
 */
class StatusView(ctx: Context) : LinearLayout(ctx) {

    init {
        orientation = LinearLayout.VERTICAL
        val d = (6 * resources.displayMetrics.density).toInt()
        setPadding(d, d / 2, d, d / 2)
        isFocusable = false
        // v3.32: children (icons/text) must not steal touches from the
        // container drag/tap listener in GameTools/Bubble.
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
    }

    // Tall overlays are capped at 60% of the screen; drag with two fingers to scroll.
    private var scrolling = false
    private var lastY = 0f

    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val max = (resources.displayMetrics.heightPixels * 0.6f).toInt()
        val full = measuredHeight
        if (full > max) setMeasuredDimension(measuredWidth, max)
        scrollY = scrollY.coerceIn(0, (full - measuredHeight).coerceAtLeast(0))
    }

    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        val action = e.actionMasked
        if (action == android.view.MotionEvent.ACTION_DOWN) scrolling = false
        if (e.pointerCount >= 2) {
            val y = e.getY(0)
            if (scrolling && action == android.view.MotionEvent.ACTION_MOVE) {
                val bottom = if (childCount > 0) getChildAt(childCount - 1).bottom + paddingBottom else height
                scrollY = (scrollY + (lastY - y).toInt()).coerceIn(0, (bottom - height).coerceAtLeast(0))
            }
            scrolling = true
            lastY = y
            return true
        }
        if (scrolling) return true
        return super.dispatchTouchEvent(e)
    }

    fun applyStyle(alphaPct: Int, bgColor: Int) {
        background = FalconTheme.statusBg(alphaPct, bgColor)
    }

    /** Rebuild rows from a fresh snapshot. Safe to call every tick. */
    fun bind(snap: StatusMetrics.Snapshot, textColor: Int, fontSize: Float, iconsOn: Boolean) {
        try {
            removeAllViews()
            val density = resources.displayMetrics.density
            val iconPx = (fontSize * 1.9f * density).toInt().coerceAtLeast(18)
            val gap = (7 * density).toInt()
            for (row in StatusMetrics.buildRows(snap)) {
                val rowView = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                for (field in row) {
                    val seg = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        val lp = LinearLayout.LayoutParams(-2, -2)
                        lp.rightMargin = gap
                        layoutParams = lp
                    }
                    if (iconsOn) {
                        val iconName = StatusMetrics.FIELD_ICONS[field]
                        if (iconName != null) iconView(iconName, iconPx)?.let { seg.addView(it) }
                    }
                    // v3.41 format: Icon + name + status
                    // (e.g. CPU icon + "CPU usage %" + value). App name has
                    // no name part — it IS the value.
                    if (field != "appname") {
                        val nameTv = TextView(context).apply {
                            isClickable = false
                            isFocusable = false
                            text = StatusMetrics.FIELD_LABELS[field] ?: field
                            textSize = fontSize * 0.92f
                            setTextColor(FalconTheme.withAlpha(textColor, 200))
                            isSingleLine = true
                            val lp2 = LinearLayout.LayoutParams(-2, -2)
                            lp2.rightMargin = (4 * density).toInt()
                            layoutParams = lp2
                        }
                        seg.addView(nameTv)
                    }
                    val tv = TextView(context).apply {
                        isClickable = false
                        isFocusable = false
                        text = StatusMetrics.fieldValue(snap, field)
                        textSize = fontSize
                        setTextColor(textColor)
                        isSingleLine = field != "appname"
                        if (field == "appname") maxLines = 2
                    }
                    seg.addView(tv)
                    rowView.addView(seg)
                }
                addView(rowView)
            }
            if (childCount == 0) bindPlain("Falcon OS", textColor, fontSize)
        } catch (_: Throwable) {
            try { bindPlain("status n/a", textColor, fontSize) } catch (_: Throwable) {}
        }
    }

    fun bindPlain(text: String, color: Int, size: Float) {
        removeAllViews()
        addView(TextView(context).apply {
            this.text = text
            textSize = size
            setTextColor(color)
        })
    }

    private fun iconView(name: String, px: Int): View? {
        return try {
            // v3.32: ALWAYS resolve against the HOST package. Inside a cloned
            // game the Activity context is the clone, so context.packageName /
            // resources are the clone's and st_* icons never resolve (blank
            // icons in games). App.context() is the host Application.
            val host = App.context() ?: context
            val res = host.resources
            val id = res.getIdentifier(name, "drawable", host.packageName)
            if (id == 0) return null
            val d = host.getDrawable(id)?.mutate() ?: return null
            d.setBounds(0, 0, px, px)
            ImageView(context).apply {
                setImageDrawable(d)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val lp = LinearLayout.LayoutParams(px, px)
                lp.rightMargin = (3 * resources.displayMetrics.density).toInt()
                layoutParams = lp
            }
        } catch (_: Throwable) { null }
    }
}

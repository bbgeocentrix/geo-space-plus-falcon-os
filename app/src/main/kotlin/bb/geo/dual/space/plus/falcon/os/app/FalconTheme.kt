package bb.geo.dual.space.plus.falcon.os.app

import android.graphics.drawable.RippleDrawable
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.app.AlertDialog
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import android.widget.ImageView
import android.widget.LinearLayout
import android.view.Gravity
import android.view.View

/**
 * GEO-Space / Falcon OS visual theme (v3.25.0).
 *
 * Royal blue + neon blue on black 2.0 (#080808), glass panels, SVG icons only.
 * All programmatic UI (Main, Bubble, GameTools, PadView) must use these
 * helpers so the whole app matches the sent gamepad reference image:
 * translucent dark glass, thin neon-blue outline, white glyphs.
 *
 * v3.38 modern dialogs: [modernBuilder] + [styleDialog] convert every
 * stock Material AlertDialog into the Falcon glass style (rounded dark
 * panel, neon stroke, white text, neon buttons) without changing any
 * dialog behaviour. Callers keep their chains; [styleDialog] is applied
 * to the shown dialog via setOnShowListener in [showModern], or directly
 * to a dialog instance returned by Builder.show().
 */
object FalconTheme {
    val BG: Int = 0xFF080808.toInt()          // black 2.0
    val ROYAL: Int = 0xFF1A237E.toInt()       // royal blue
    val ROYAL_LIGHT: Int = 0xFF4169E1.toInt() // royal light (pressed state)
    val NEON: Int = 0xFF00BFFF.toInt()        // neon blue
    val CYAN: Int = 0xFF00E5FF.toInt()
    val GLASS_FILL: Int = 0x66080808.toInt()  // ~40% black glass
    val GLASS_PANEL: Int = 0xCC0A0A1A.toInt() // dialog/panel glass
    val WHITE: Int = Color.WHITE

    /** Glass panel background: vertical gradient royal -> black, neon stroke. */
    fun glassPanel(radiusPx: Float, alpha: Int = 255): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                withAlpha(0xFF142257.toInt(), (0.96f * alpha).toInt()),
                withAlpha(0xFF080808.toInt(), (0.96f * alpha).toInt())
            )
        ).apply {
            cornerRadius = radiusPx
            setStroke(2, withAlpha(NEON, (0.40f * alpha).toInt()))
        }

    /** Small control background (gamepad buttons, chips). [pressed] = royal fill. */
    fun glassButton(radiusPx: Float, pressed: Boolean, alphaScale: Float = 1f): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (pressed) intArrayOf(
                withAlpha(ROYAL_LIGHT, (204 * alphaScale).toInt()),
                withAlpha(ROYAL, (204 * alphaScale).toInt())
            ) else intArrayOf(
                withAlpha(0xFF0A1428.toInt(), (110 * alphaScale).toInt()),
                withAlpha(BG, (102 * alphaScale).toInt())
            )
        ).apply {
            cornerRadius = radiusPx
            setStroke(2, withAlpha(if (pressed) CYAN else NEON, (220 * alphaScale).toInt()))
        }

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    /** Status-overlay background at [pct]% opacity (25 = mid, 75 = solid-ish). */
    fun statusBg(pct: Int): GradientDrawable = statusBg(pct, BG)

    /** v3.31: status-overlay background with a user-chosen base color. */
    fun statusBg(pct: Int, bg: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(withAlpha(bg, (pct.coerceIn(0, 100) * 255 / 100)))
            cornerRadius = 24f
            setStroke(2, NEON)
        }

    // ---- v3.38 modern dialog style (used by Main.pick/msg/confirm/multi) ----

    /** Rounded dark-glass window background for modern dialogs. */
    fun dialogBg(): GradientDrawable = glassPanel(48f, 255)

    /** A Builder pre-styled for Falcon OS; callers add title/items/buttons as before. */
    fun modernBuilder(c: Context): AlertDialog.Builder =
        AlertDialog.Builder(c, android.R.style.Theme_Material_Dialog_Alert)

    /**
     * Apply the modern Falcon look to a shown [AlertDialog]: transparent
     * window frame over our rounded glass panel, white title/message,
     * neon-blue action buttons, dark list rows with white text.
     * Safe to call on any dialog; every step is guarded.
     */
    fun styleDialog(d: AlertDialog) {
        try {
            d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            // v3.61: enlarge default system dialogs so old small popups are readable.
            try {
                val dm = d.context.resources.displayMetrics
                val w = (dm.widthPixels * 0.90f).toInt()
                d.window?.setLayout(w, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
            } catch (_: Throwable) {}
            // One short entrance animation; nothing loops, to save battery.
            d.window?.decorView?.let { v ->
                if (FalconFx.on) {
                    v.alpha = 0f; v.scaleX = 0.94f; v.scaleY = 0.94f
                    v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
                }
            }
            val root = d.window?.decorView ?: return
            // Panel is the direct child holding the dialog content.
            var panel: android.view.View? = null
            (root as? android.view.ViewGroup)?.let { vg ->
                for (i in 0 until vg.childCount) {
                    val ch = vg.getChildAt(i)
                    if (ch.id != android.R.id.content) { panel = ch; break }
                }
            }
            (panel ?: root).background = dialogBg()
            fun paint(v: android.view.View?) {
                when (v) {
                    is TextView -> {
                        if (v.id == android.R.id.message || v.id == android.R.id.title) {
                            v.setTextColor(WHITE)
                        } else if (v is Button) {
                            v.setTextColor(NEON)
                            v.isAllCaps = false
                        }
                    }
                    is ListView -> {
                        v.background = ColorDrawable(Color.TRANSPARENT)
                        v.divider = ColorDrawable(withAlpha(NEON, 60))
                        v.dividerHeight = 1
                    }
                    is android.view.ViewGroup -> for (i in 0 until v.childCount) paint(v.getChildAt(i))
                }
            }
            paint(root)
            // List rows are drawn by the adapter; force white row text via
            // the list's child views (simple adapters create TextViews).
            try {
                val lv = findListView(root)
                if (lv != null) {
                    for (i in 0 until lv.childCount) {
                        val row = lv.getChildAt(i)
                        fun rowPaint(v: android.view.View?) {
                            if (v is TextView) v.setTextColor(WHITE)
                            else if (v is android.view.ViewGroup) for (j in 0 until v.childCount) rowPaint(v.getChildAt(j))
                        }
                        rowPaint(row)
                    }
                }
            } catch (_: Throwable) {}
        } catch (_: Throwable) {}
    }

    private fun findListView(v: android.view.View?): ListView? {
        if (v is ListView) return v
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) {
                val found = findListView(v.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }


    // ---- v3.40 modern list rows: icon (image) + name + info (settings style) ----

    /** Rounded glass card background for one settings/list row. */
    fun rowBg(): GradientDrawable = glassPanel(36f, 255)

    /** Icon chip background (rounded square behind the row icon). */
    fun iconChipBg(): GradientDrawable = glassButton(28f, false, 1f)

    /**
     * One modern settings row: [icon] image in a glass chip on the left,
     * bold [title] name, smaller [info] line under it, chevron on the right.
     * Used by the Control Center list and Controls settings list view.
     */
    fun settingRow(
        c: Context,
        icon: android.graphics.drawable.Drawable?,
        title: String,
        info: String,
        tint: Int = NEON,
        click: () -> Unit
    ): LinearLayout {
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x5500BFFF), rowBg(), null)
            alpha = 0f
            animate().alpha(1f).setDuration(350).start()
            setPadding(dp(c, 14), dp(c, 12), dp(c, 12), dp(c, 12))
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }
        if (icon != null) {
            val iv = ImageView(c).apply {
                setImageDrawable(icon)
                try { drawable?.setTint(tint) } catch (_: Throwable) {}
                background = iconChipBg()
                setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            row.addView(iv, LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)).apply {
                rightMargin = dp(c, 14)
            })
        }
        val texts = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(c).apply {
            text = title
            textSize = 16f
            setTextColor(WHITE)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 2
        })
        if (info.isNotBlank()) {
            texts.addView(TextView(c).apply {
                text = info
                textSize = 12f
                setTextColor(withAlpha(NEON, 210))
                gravity = Gravity.CENTER_VERTICAL
                maxLines = 2
            })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(c).apply {
            text = "›"
            textSize = 24f
            setTextColor(NEON)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(dp(c, 28), -2))
        return row
    }

    private fun dp(c: Context, v: Int): Int =
        (v * c.resources.displayMetrics.density).toInt()

    /**
     * v3.41 modern Falcon toast: dark glass pill with neon stroke and white
     * text, shown through a floating bubble-chip view (the stock Toast look
     * cannot be themed on modern Android). Falls back to a stock Toast if
     * the window type is unavailable. Same one-line call as Toast.makeText.
     */
    fun toast(c: Context, text: String, long: Boolean = false) {
        try {
            val app = App.context() ?: c
            val wm = app.getSystemService(android.content.Context.WINDOW_SERVICE) as? android.view.WindowManager
            if (wm != null) {
                val density = app.resources.displayMetrics.density
                fun dp(v: Int) = (v * density).toInt()
                val tv = android.widget.TextView(app).apply {
                    this.text = text
                    textSize = 13f
                    setTextColor(WHITE)
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                    background = glassPanel(40f, 235)
                    maxLines = 3
                }
                val type = if (android.os.Build.VERSION.SDK_INT >= 26)
                    android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else
                    @Suppress("DEPRECATION") android.view.WindowManager.LayoutParams.TYPE_PHONE
                val lp = android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    android.graphics.PixelFormat.TRANSLUCENT
                ).apply {
                    // v3.42.1: keep every bottom toast clear of navigation / gesture areas.
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    y = dp(80)
                }
                wm.addView(tv, lp)
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    try { wm.removeView(tv) } catch (_: Throwable) {}
                }, if (long) 3200L else 2000L)
                return
            }
        } catch (_: Throwable) {}
        try { android.widget.Toast.makeText(c, text, if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT).show() } catch (_: Throwable) {}
    }

    /** Build + show a modern-styled dialog, running [build] to configure it. */
    fun showModern(c: Context, build: (AlertDialog.Builder) -> Unit): AlertDialog {
        val b = modernBuilder(c)
        build(b)
        val d = b.create()
        d.setOnShowListener { styleDialog(d) }
        d.show()
        return d
    }
}

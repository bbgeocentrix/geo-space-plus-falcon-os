package bb.geo.dual.space.plus.falcon.os.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * v3.41: game controls / on-screen gamepad FULLY REMOVED (per user request:
 * pad, floating 🎮 chip, key bindings, macros, custom buttons, pad settings).
 * What remains is the in-game STATUS overlay only, installed by the engine
 * hook AppInstrumentation -> attach(activity, pkg) for every cloned activity
 * (unless safe mode / status_off). Rows use the modern format
 * Icon + name + status (see StatusView / StatusMetrics).
 */
object GameTools {
    fun cfg(pkg: String, ext: String): File = File(App.dir, "$pkg.$ext")

    fun statusEnabled(pkg: String): Boolean = !cfg(pkg, "status_off").exists()

    fun attach(activity: Activity, pkg: String) {
        // Crash hardening: the overlay must NEVER crash the cloned app.
        try {
            if (activity.isFinishing || activity.isDestroyed) return
            // Never attach to GEO-Space's own host activities.
            if (pkg == activity.applicationContext.packageName) return
            val w = activity.window ?: return
            val decor = w.decorView ?: return
            if (decor.findViewWithTag<View>("geo-status") != null) return
            val root = decor as? ViewGroup ?: return
            if (statusEnabled(pkg)) try { State(activity, pkg, w.callback).installStatus(root) } catch (t: Throwable) { App.logThrowable("GameTools status install", t) }
        } catch (t: Throwable) {
            App.logThrowable("GameTools attach", t)
        }
    }

    private class State(
        private val a: Activity,
        private val pkg: String,
        private val real: Window.Callback?
    ) : InvocationHandler {
        private val h = Handler(Looper.getMainLooper())
        private var statusView: StatusView? = null
        private var frames = 0
        private var lastFpsAt = SystemClock.uptimeMillis()
        private var fps = 0
        private var appRx = -1L
        private var appTx = -1L
        private var statusExpanded = false

        override fun invoke(proxy: Any?, m: Method, args: Array<out Any>?): Any? {
            val x = args ?: emptyArray()
            try {
                if (m.name == "dispatchTouchEvent") {
                    val e = x.firstOrNull() as? MotionEvent ?: return delegate(m, x)
                    val sv = statusView
                    if (statusExpanded && sv != null && e.actionMasked == MotionEvent.ACTION_DOWN) {
                        val r = android.graphics.Rect()
                        sv.getGlobalVisibleRect(r)
                        if (!r.contains(e.x.toInt(), e.y.toInt())) {
                            statusExpanded = false
                            sv.background?.alpha = midAlpha()
                        }
                    }
                }
            } catch (t: Throwable) {
                App.logThrowable("GameTools dispatch", t)
            }
            return delegate(m, x)
        }

        /** Never let a proxy failure crash the clone; safe default on failure. */
        private fun delegate(m: Method, x: Array<out Any>): Any? {
            val target = real ?: return defaultValue(m.returnType)
            return try {
                m.invoke(target, *x)
            } catch (t: java.lang.reflect.InvocationTargetException) {
                val cause = t.cause ?: t
                App.logThrowable("GameTools delegate ${m.name}", cause)
                defaultValue(m.returnType)
            } catch (t: Throwable) {
                App.logThrowable("GameTools delegate ${m.name}", t)
                defaultValue(m.returnType)
            }
        }

        private fun defaultValue(type: Class<*>): Any? = when (type) {
            java.lang.Boolean.TYPE -> false
            java.lang.Integer.TYPE -> 0
            java.lang.Long.TYPE -> 0L
            java.lang.Float.TYPE -> 0f
            java.lang.Double.TYPE -> 0.0
            java.lang.Short.TYPE -> 0.toShort()
            java.lang.Byte.TYPE -> 0.toByte()
            java.lang.Character.TYPE -> '\u0000'
            Void.TYPE -> null
            else -> null
        }

        private fun toast(s: String) = FalconTheme.toast(a, s)

        fun menu() {
            val stOn = statusEnabled(pkg)
            val items = arrayOf(
                if (stOn) "Hide status overlay" else "Show status overlay",
                "Status transparency… (25 / 55 / 75 / 100)",
                "Exit"
            )
            FalconTheme.styleDialog(AlertDialog.Builder(a).setTitle("Falcon Status").setItems(items) { _, w ->
                when (w) {
                    0 -> {
                        val off = cfg(pkg, "status_off")
                        if (off.exists()) {
                            off.delete()
                            (a.window.decorView as? ViewGroup)?.let { installStatus(it) }
                        } else {
                            off.writeText("1")
                            statusView?.let { (it.parent as? ViewGroup)?.removeView(it) }
                            statusView = null
                        }
                    }
                    1 -> statusTransparency()
                }
            }.show())
        }

        /** On-overlay transparency controls (no need to open Settings). */
        private fun statusTransparency() {
            val cur = (App.read(cfg(pkg, "status_alpha")).toIntOrNull()
                ?: App.read(File(App.dir, "status_alpha_default.txt")).toIntOrNull() ?: 55).coerceIn(5, 100)
            val presets = arrayOf("25% — mid transparent (see-through)", "55% — default", "75% — solid-ish", "100% — full black")
            val vals = intArrayOf(25, 55, 75, 100)
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(36, 20, 36, 8)
            }
            val lab = TextView(a).apply { text = "Background: $cur%"; setTextColor(Color.WHITE); textSize = 14f }
            val bar = SeekBar(a).apply {
                max = 95; progress = cur - 5
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s2: SeekBar?, pr: Int, u: Boolean) {
                        lab.text = "Background: ${pr + 5}%"
                        val pct = pr + 5
                        App.write(cfg(pkg, "status_alpha"), pct.toString())
                        statusExpanded = false
                        statusView?.applyStyle(pct, StatusMetrics.bgColor())
                    }
                    override fun onStartTrackingTouch(s2: SeekBar?) {}
                    override fun onStopTrackingTouch(s2: SeekBar?) {}
                })
            }
            box.addView(lab); box.addView(bar)
            FalconTheme.styleDialog(AlertDialog.Builder(a).setTitle("Status overlay transparency — $pkg")
                .setView(box)
                .setItems(presets) { _, w ->
                    val pct = vals[w]
                    App.write(cfg(pkg, "status_alpha"), pct.toString())
                    App.write(File(App.dir, "status_alpha_default.txt"), pct.toString())
                    statusExpanded = false
                    statusView?.applyStyle(pct, StatusMetrics.bgColor())
                    toast("Background $pct% applied (tap outside = this transparency)")
                }
                .setPositiveButton("Close", null).show())
        }

        private fun midAlpha() = (App.read(cfg(pkg, "status_alpha")).toIntOrNull() ?: 55).coerceIn(5, 100) * 255 / 100

        private val counter = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(t: Long) {
                if (statusView == null) return
                frames++
                val now = SystemClock.uptimeMillis()
                if (now - lastFpsAt >= 1000) {
                    val raw = (frames * 1000L / (now - lastFpsAt).coerceAtLeast(1L)).toInt()
                    fps = StatusMetrics.fpsSmooth(raw)
                    frames = 0
                    lastFpsAt = now
                }
                android.view.Choreographer.getInstance().postFrameCallback(this)
            }
        }

        fun installStatus(root: ViewGroup) {
            if (statusView != null) return
            val alphaPct = (
                App.read(cfg(pkg, "status_alpha")).toIntOrNull()
                    ?: App.read(File(App.dir, "status_alpha_default.txt")).toIntOrNull()
                    ?: 55
            ).coerceIn(5, 100)
            val sv = StatusView(a).apply {
                tag = "geo-status"
                elevation = 6f
                applyStyle(alphaPct, StatusMetrics.bgColor())
            }
            val sx = App.read(cfg(pkg, "status_x")).toFloatOrNull()
            val sy = App.read(cfg(pkg, "status_y")).toFloatOrNull()
            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                if (sx == null) Gravity.BOTTOM or Gravity.END else Gravity.TOP or Gravity.START
            ).apply {
                if (sx == null) { bottomMargin = 8; rightMargin = 8 }
                else { leftMargin = (sx * root.width.coerceAtLeast(1)).toInt(); topMargin = (sy!! * root.height.coerceAtLeast(1)).toInt() }
            }
            var dX = 0f; var dY = 0f; var moved = false
            sv.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dX = e.rawX - v.x; dY = e.rawY - v.y; moved = false; true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val nx = (e.rawX - dX).coerceIn(0f, (root.width - v.width).toFloat().coerceAtLeast(0f))
                        val ny = (e.rawY - dY).coerceIn(0f, (root.height - v.height).toFloat().coerceAtLeast(0f))
                        if (kotlin.math.abs(nx - v.x) + kotlin.math.abs(ny - v.y) > 6f) moved = true
                        v.x = nx; v.y = ny
                        val side = nx < root.width * 0.2f || nx > root.width * 0.7f
                        val sc = if (side) 0.92f else 1f
                        v.scaleX = sc; v.scaleY = sc
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!moved) {
                            statusExpanded = true
                            v.background?.alpha = 255
                        } else {
                            App.write(cfg(pkg, "status_x"), (v.x / root.width.coerceAtLeast(1)).toString())
                            App.write(cfg(pkg, "status_y"), (v.y / root.height.coerceAtLeast(1)).toString())
                        }
                        true
                    }
                    else -> false
                }
            }
            // Long-press the overlay opens the small status menu.
            sv.setOnLongClickListener {
                try { menu() } catch (t: Throwable) { App.logThrowable("GameTools menu", t) }
                true
            }
            root.addView(sv, lp)
            statusView = sv
            lastFpsAt = SystemClock.uptimeMillis()
            frames = 0
            android.view.Choreographer.getInstance().postFrameCallback(counter)
            updateStatus(sv)
            h.post(object : Runnable {
                override fun run() {
                    if (statusView !== sv) return
                    updateStatus(sv)
                    val pm = try { a.getSharedPreferences("s", 0).getInt("power_mode", 1) } catch (_: Throwable) { 1 }
                    val interval = when (pm) { 0 -> 500L; 2, 3 -> 2500L; else -> 1000L }
                    h.postDelayed(this, interval)
                }
            })
        }

        private fun updateStatus(sv: StatusView) {
            try {
                val resolved = StatusMetrics.resolveApp(pkg)
                val label = if (resolved.pkg == pkg) resolved.label else StatusMetrics.appLabel(a, pkg)
                val uid = resolved.uid.takeIf { it > 0 && resolved.pkg == pkg }
                    ?: StatusMetrics.appUid(a, pkg).takeIf { it > 0 }
                    ?: android.os.Process.myUid()
                val (snap, traffic) = StatusMetrics.snapshot(a, fps, pkg, label, uid, appRx, appTx)
                appRx = traffic.first
                appTx = traffic.second
                val nearSide = sv.x < a.window.decorView.width * 0.2f || sv.x > a.window.decorView.width * 0.7f
                val fs = StatusMetrics.fontSize() * if (nearSide) 0.9f else 1f
                sv.bind(snap, StatusMetrics.textColor(), fs, StatusMetrics.iconsOn())
                if (!statusExpanded) sv.applyStyle(
                    (App.read(cfg(pkg, "status_alpha")).toIntOrNull()
                        ?: App.read(File(App.dir, "status_alpha_default.txt")).toIntOrNull() ?: 55).coerceIn(5, 100),
                    StatusMetrics.bgColor()
                )
            } catch (_: Throwable) {
                sv.bindPlain("status n/a", StatusMetrics.textColor(), StatusMetrics.fontSize())
            }
        }
    }
}

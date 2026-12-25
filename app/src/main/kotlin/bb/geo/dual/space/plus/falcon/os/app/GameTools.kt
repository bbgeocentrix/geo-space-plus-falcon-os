package bb.geo.dual.space.plus.falcon.os.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.LinkedHashMap

/** Per-game key binding, PSP-style on-screen gamepad, macros and overlay. */
object GameTools {
    fun cfg(pkg: String, ext: String): File = File(App.dir, "$pkg.$ext")
    fun enabled(pkg: String): Boolean = cfg(pkg, "on").exists()
    fun padEnabled(pkg: String): Boolean = !cfg(pkg, "pad_off").exists()
    fun statusEnabled(pkg: String): Boolean = !cfg(pkg, "status_off").exists()

    fun opacity(pkg: String): Float =
        (App.read(cfg(pkg, "opacity")).toFloatOrNull() ?: 0.72f).coerceIn(0.25f, 1f)

    fun btnScale(pkg: String): Float =
        (App.read(cfg(pkg, "btnscale")).toFloatOrNull() ?: 1f).coerceIn(0.6f, 1.6f)

    fun attach(activity: Activity, pkg: String) {
        if (!enabled(pkg)) return
        val w = activity.window
        if (w.decorView.findViewWithTag<View>("geo") != null) return
        val state = State(activity, pkg, w.callback)
        try {
            w.callback = Proxy.newProxyInstance(
                Window.Callback::class.java.classLoader,
                arrayOf(Window.Callback::class.java),
                state
            ) as Window.Callback
        } catch (t: Throwable) {
            App.logThrowable("GameTools proxy", t)
            return
        }
        val root = w.decorView as ViewGroup
        val chip = TextView(activity).apply {
            tag = "geo"
            text = "🎮"
            textSize = 24f
            alpha = 0.85f
            setPadding(18, 12, 18, 12)
            background = GradientDrawable().apply {
                cornerRadius = 100f
                setColor(0xcc1a237e.toInt())
                setStroke(2, 0xff00bfff.toInt())
            }
            setOnClickListener { state.menu() }
        }
        root.addView(
            chip,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { topMargin = 24; rightMargin = 16 }
        )
        if (padEnabled(pkg)) state.installPad(root)
        if (statusEnabled(pkg)) state.installStatus(root)
    }

    private class State(
        private val a: Activity,
        private val pkg: String,
        private val real: Window.Callback?
    ) : InvocationHandler {
        private val h = Handler(Looper.getMainLooper())
        private val down = LinkedHashMap<Int, FloatArray>()
        private var downTime = 0L
        private var last = 0L
        private var binding = false
        private var recording = false
        private var point: FloatArray? = null
        private val macro = StringBuilder()
        private var padRoot: ViewGroup? = null
        private var statusView: TextView? = null
        private var frames = 0
        private var lastFpsAt = SystemClock.uptimeMillis()
        private var fps = 0

        override fun invoke(proxy: Any?, m: Method, args: Array<out Any>?): Any? {
            val x = args ?: emptyArray()
            try {
                if (m.name == "dispatchKeyEvent" && key(x[0] as KeyEvent)) return true
                if (m.name == "dispatchTouchEvent") {
                    val e = x[0] as MotionEvent
                    val d = a.window.decorView
                    if (binding && point == null) {
                        if (e.actionMasked == MotionEvent.ACTION_UP) {
                            point = floatArrayOf(e.x / d.width.coerceAtLeast(1), e.y / d.height.coerceAtLeast(1))
                            toast("Now press a key / button")
                        }
                        return true
                    }
                    if (recording) {
                        val now = SystemClock.uptimeMillis()
                        val act = e.actionMasked
                        if (act <= 3) {
                            macro.append(if (last == 0L) 0 else now - last)
                                .append(',').append(act).append(',').append(e.x).append(',').append(e.y).append('\n')
                            last = now
                        }
                    }
                    frames++
                    val now = SystemClock.uptimeMillis()
                    if (now - lastFpsAt >= 1000) {
                        fps = frames
                        frames = 0
                        lastFpsAt = now
                        statusView?.let { updateStatus(it) }
                    }
                }
            } catch (t: Throwable) {
                App.logThrowable("GameTools dispatch", t)
            }
            return try {
                m.invoke(real, *x)
            } catch (t: java.lang.reflect.InvocationTargetException) {
                throw t.cause ?: t
            }
        }

        private fun key(e: KeyEvent): Boolean {
            val k = e.keyCode
            if (binding && point != null && e.action == KeyEvent.ACTION_UP) {
                val line = "$k,${point!![0]},${point!![1]}\n"
                val f = cfg(pkg, "keys")
                App.write(f, App.read(f) + line)
                binding = false
                point = null
                toast("Bound key $k")
                return true
            }
            if (e.action != KeyEvent.ACTION_DOWN && e.action != KeyEvent.ACTION_UP) return false
            val map = App.read(cfg(pkg, "keys")).lines().mapNotNull { line ->
                val p = line.split(",")
                if (p.size < 3) null else Triple(p[0].toIntOrNull() ?: return@mapNotNull null, p[1].toFloat(), p[2].toFloat())
            }
            val hit = map.filter { it.first == k }
            if (hit.isEmpty()) return false
            val press = e.action == KeyEvent.ACTION_DOWN
            val d = a.window.decorView
            for (t in hit) {
                inject(t.second * d.width, t.third * d.height, press, k)
            }
            return true
        }

        private fun inject(x: Float, y: Float, press: Boolean, enKey: Int) {
            val now = SystemClock.uptimeMillis()
            if (press) {
                if (down.isEmpty()) downTime = now
                down[enKey] = floatArrayOf(x, y)
            } else {
                down.remove(enKey)
            }
            val n = down.size.coerceAtLeast(1)
            val pp = Array(n) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val pc = Array(n) { MotionEvent.PointerCoords() }
            var i = 0
            var idx = 0
            for ((key, xy) in down) {
                pc[i].x = xy[0]; pc[i].y = xy[1]; pc[i].pressure = 1f; pc[i].size = 1f
                if (enKey == key) idx = i
                i++
            }
            if (down.isEmpty()) {
                pc[0].x = x; pc[0].y = y; pc[0].pressure = 1f; pc[0].size = 1f
            }
            val act = if (n == 1 || down.isEmpty()) {
                if (press) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP
            } else {
                (if (press) MotionEvent.ACTION_POINTER_DOWN else MotionEvent.ACTION_POINTER_UP) or (idx shl 8)
            }
            try {
                val m = MotionEvent.obtain(downTime, now, act, n.coerceAtLeast(1), pp, pc, 0, 0, 1f, 1f, 0, 0, 0x1002, 0)
                real?.dispatchTouchEvent(m)
                m.recycle()
            } catch (t: Throwable) {
                App.logThrowable("inject touch", t)
            }
        }

        private fun play() {
            var t = 0L
            val start = SystemClock.uptimeMillis()
            for (line in App.read(cfg(pkg, "macro")).split("\n")) {
                val q = line.split(",")
                if (q.size < 4) continue
                t += q[0].toLongOrNull() ?: 0L
                val delay = t
                h.postDelayed({
                    try {
                        val m = MotionEvent.obtain(
                            start, SystemClock.uptimeMillis(),
                            q[1].toInt(), q[2].toFloat(), q[3].toFloat(), 0
                        )
                        m.source = 0x1002
                        real?.dispatchTouchEvent(m)
                        m.recycle()
                    } catch (ex: Throwable) {
                        App.logThrowable("macro play", ex)
                    }
                }, delay)
            }
        }

        private fun toast(s: String) = Toast.makeText(a, s, Toast.LENGTH_SHORT).show()

        fun menu() {
            val items = arrayOf(
                "Bind key / gamepad button",
                if (recording) "■ Stop macro recording" else "● Record macro",
                "▶ Play macro",
                "Clear key bindings",
                if (padEnabled(pkg)) "Hide on-screen gamepad" else "Show on-screen gamepad",
                if (statusEnabled(pkg)) "Hide performance overlay" else "Show performance overlay",
                "Gamepad opacity / size…",
                "Exit"
            )
            AlertDialog.Builder(a).setTitle("🎮 Falcon Game Controls").setItems(items) { _, w ->
                when (w) {
                    0 -> { binding = true; point = null; toast("Tap the game button position") }
                    1 -> {
                        if (recording) {
                            App.write(cfg(pkg, "macro"), macro.toString())
                            toast("Macro saved")
                        } else {
                            macro.setLength(0); last = 0; toast("Recording…")
                        }
                        recording = !recording
                    }
                    2 -> play()
                    3 -> { cfg(pkg, "keys").delete(); toast("Bindings cleared") }
                    4 -> {
                        val off = cfg(pkg, "pad_off")
                        if (off.exists()) {
                            off.delete()
                            (a.window.decorView as? ViewGroup)?.let { installPad(it) }
                        } else {
                            off.writeText("1")
                            padRoot?.let { (it.parent as? ViewGroup)?.removeView(it) }
                            padRoot = null
                        }
                    }
                    5 -> {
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
                    6 -> tunePad()
                }
            }.show()
        }

        private fun tunePad() {
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(32, 24, 32, 24)
            }
            val opLabel = TextView(a).apply { text = "Opacity ${(opacity(pkg) * 100).toInt()}%"; setTextColor(Color.WHITE) }
            val op = SeekBar(a).apply {
                max = 75
                progress = ((opacity(pkg) - 0.25f) * 100).toInt().coerceIn(0, 75)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                        val v = 0.25f + p / 100f
                        App.write(cfg(pkg, "opacity"), v.toString())
                        opLabel.text = "Opacity ${(v * 100).toInt()}%"
                        padRoot?.alpha = v
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }
            val scLabel = TextView(a).apply { text = "Button size ${(btnScale(pkg) * 100).toInt()}%"; setTextColor(Color.WHITE) }
            val sc = SeekBar(a).apply {
                max = 100
                progress = ((btnScale(pkg) - 0.6f) / 1.0f * 100).toInt().coerceIn(0, 100)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                        val v = 0.6f + p / 100f
                        App.write(cfg(pkg, "btnscale"), v.toString())
                        scLabel.text = "Button size ${(v * 100).toInt()}%"
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {
                        padRoot?.let { (it.parent as? ViewGroup)?.removeView(it) }
                        padRoot = null
                        if (padEnabled(pkg)) (a.window.decorView as? ViewGroup)?.let { installPad(it) }
                    }
                })
            }
            box.addView(opLabel); box.addView(op); box.addView(scLabel); box.addView(sc)
            AlertDialog.Builder(a).setTitle("Gamepad look").setView(box)
                .setPositiveButton("OK", null).show()
        }

        fun installPad(root: ViewGroup) {
            if (padRoot != null) return
            val scale = btnScale(pkg)
            val dp = a.resources.displayMetrics.density
            fun sz(v: Int) = (v * dp * scale).toInt()
            fun btn(label: String, gx: Float, gy: Float): TextView {
                return TextView(a).apply {
                    text = label
                    textSize = 13f * scale
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0x990a1a3a.toInt())
                        setStroke(2, 0xff00bfff.toInt())
                    }
                    setOnTouchListener { _, e ->
                        when (e.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                inject(gx * root.width, gy * root.height, true, label.hashCode())
                                alpha = 1f
                                true
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                inject(gx * root.width, gy * root.height, false, label.hashCode())
                                alpha = opacity(pkg)
                                true
                            }
                            else -> false
                        }
                    }
                }
            }
            val layer = FrameLayout(a).apply {
                tag = "geo-pad"
                alpha = opacity(pkg)
            }
            val left = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            val mid = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            mid.addView(btn("◀", 0.08f, 0.72f), sz(48), sz(48))
            mid.addView(btn("●", 0.14f, 0.72f), sz(40), sz(40))
            mid.addView(btn("▶", 0.20f, 0.72f), sz(48), sz(48))
            left.addView(btn("▲", 0.14f, 0.62f), sz(48), sz(48))
            left.addView(mid)
            left.addView(btn("▼", 0.14f, 0.82f), sz(48), sz(48))
            layer.addView(left, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = sz(12); bottomMargin = sz(24)
            })
            val right = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            val rMid = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            rMid.addView(btn("□", 0.78f, 0.72f), sz(48), sz(48))
            rMid.addView(btn("○", 0.86f, 0.72f), sz(48), sz(48))
            right.addView(btn("△", 0.82f, 0.62f), sz(48), sz(48))
            right.addView(rMid)
            right.addView(btn("✕", 0.82f, 0.82f), sz(48), sz(48))
            layer.addView(right, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = sz(12); bottomMargin = sz(24)
            })
            val topBar = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            topBar.addView(btn("L", 0.12f, 0.12f), sz(56), sz(36))
            topBar.addView(btn("SEL", 0.40f, 0.12f), sz(56), sz(36))
            topBar.addView(btn("START", 0.55f, 0.12f), sz(64), sz(36))
            topBar.addView(btn("R", 0.88f, 0.12f), sz(56), sz(36))
            layer.addView(topBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
                topMargin = sz(48)
            })
            root.addView(layer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            padRoot = layer
        }

        private var appRx = -1L
        private var appTx = -1L
        private var statusExpanded = false

        fun installStatus(root: ViewGroup) {
            if (statusView != null) return
            val alphaPct = (
                App.read(cfg(pkg, "status_alpha")).toIntOrNull()
                    ?: App.read(File(App.dir, "status_alpha_default.txt")).toIntOrNull()
                    ?: 55
            ).coerceIn(15, 95)
            val bgAlpha = (alphaPct * 255 / 100).coerceIn(40, 240)
            val tv = TextView(a).apply {
                textSize = 10.5f
                setTextColor(0xff00bfff.toInt())
                setBackgroundColor((bgAlpha shl 24) or 0x00080808)
                setPadding(16, 8, 16, 8)
                tag = "geo-status"
                elevation = 6f
                maxLines = 4
            }
            // Restored position or default bottom-end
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
            // Drag to move + tap to expand (full black) / outside concept via long-press collapse
            var dX = 0f; var dY = 0f; var moved = false
            tv.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dX = e.rawX - v.x; dY = e.rawY - v.y; moved = false; true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val nx = (e.rawX - dX).coerceIn(0f, (root.width - v.width).toFloat().coerceAtLeast(0f))
                        val ny = (e.rawY - dY).coerceIn(0f, (root.height - v.height).toFloat().coerceAtLeast(0f))
                        if (kotlin.math.abs(nx - v.x) + kotlin.math.abs(ny - v.y) > 6f) moved = true
                        v.x = nx; v.y = ny
                        // Side snap: if near left/right edge, shrink text size slightly
                        val side = nx < root.width * 0.2f || nx > root.width * 0.7f
                        v.scaleX = if (side) 0.92f else 1f
                        v.scaleY = if (side) 0.92f else 1f
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!moved) {
                            // Tap: toggle full black vs mid transparent
                            statusExpanded = !statusExpanded
                            val aPct = if (statusExpanded) 95 else (App.read(cfg(pkg, "status_alpha")).toIntOrNull() ?: 55)
                            val ba = (aPct.coerceIn(15, 95) * 255 / 100)
                            tv.setBackgroundColor((ba shl 24) or 0x00080808)
                        } else {
                            // Persist relative position
                            App.write(cfg(pkg, "status_x"), (v.x / root.width.coerceAtLeast(1)).toString())
                            App.write(cfg(pkg, "status_y"), (v.y / root.height.coerceAtLeast(1)).toString())
                        }
                        true
                    }
                    else -> false
                }
            }
            root.addView(tv, lp)
            statusView = tv
            updateStatus(tv)
            h.post(object : Runnable {
                override fun run() {
                    if (statusView == null) return
                    updateStatus(statusView!!)
                    h.postDelayed(this, 1000)
                }
            })
        }

        private fun updateStatus(tv: TextView) {
            try {
                val uid = try { a.packageManager.getApplicationInfo(pkg, 0).uid } catch (_: Throwable) { -1 }
                val label = try { a.packageManager.getApplicationLabel(a.packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Throwable) { pkg }
                val (snap, traffic) = StatusMetrics.snapshot(a, fps, pkg, label, uid, appRx, appTx)
                appRx = traffic.first
                appTx = traffic.second
                tv.text = StatusMetrics.format(snap)
            } catch (_: Throwable) {
                tv.text = "status n/a"
            }
        }
    }
}

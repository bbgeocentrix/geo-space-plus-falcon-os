package bb.geo.dual.space.plus.falcon.os.app

import android.app.Activity
import android.app.AlertDialog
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
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.LinkedHashMap

/** Per-game key binding, gamepad buttons and macros inside the running virtual app. */
object GameTools {
    fun cfg(pkg: String, ext: String): File = File(App.dir, "$pkg.$ext")
    fun enabled(pkg: String): Boolean = cfg(pkg, "on").exists()

    fun attach(activity: Activity, pkg: String) {
        if (!enabled(pkg)) return
        val w = activity.window
        if (w.decorView.findViewWithTag<View>("geo") != null) return
        val state = State(activity, pkg, w.callback)
        w.callback = Proxy.newProxyInstance(
            Window.Callback::class.java.classLoader,
            arrayOf(Window.Callback::class.java),
            state
        ) as Window.Callback
        val b = TextView(activity).apply {
            tag = "geo"
            text = "🎮"
            textSize = 26f
            alpha = 0.7f
            setOnClickListener { state.menu() }
        }
        (w.decorView as ViewGroup).addView(
            b,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            )
        )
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

        override fun invoke(proxy: Any?, m: Method, args: Array<out Any>?): Any? {
            val x = args ?: emptyArray()
            if (m.name == "dispatchKeyEvent" && key(x[0] as KeyEvent)) return true
            if (m.name == "dispatchTouchEvent") {
                val e = x[0] as MotionEvent
                val d = a.window.decorView
                if (binding && point == null) {
                    if (e.actionMasked == MotionEvent.ACTION_UP) {
                        point = floatArrayOf(e.x / d.width, e.y / d.height)
                        toast("Now press a key / button • දැන් key එක ඔබන්න")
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
            }
            return try {
                m.invoke(real, *x)
            } catch (t: java.lang.reflect.InvocationTargetException) {
                throw t.cause ?: t
            }
        }

        private fun key(e: KeyEvent): Boolean {
            val k = e.keyCode
            if (k == KeyEvent.KEYCODE_BACK || k == 24 || k == 25) return false
            if (binding && point != null) {
                App.write(cfg(pkg, "keys"), App.read(cfg(pkg, "keys")) + "$k,${point!![0]},${point!![1]}\n")
                binding = false
                point = null
                toast("Bound ${KeyEvent.keyCodeToString(k)}")
                return true
            }
            for (line in App.read(cfg(pkg, "keys")).split("\n")) {
                val q = line.split(",")
                if (q.size < 3 || q[0].toIntOrNull() != k) continue
                val d = a.window.decorView
                if (e.action == KeyEvent.ACTION_DOWN && !down.containsKey(k)) {
                    down[k] = floatArrayOf(q[1].toFloat() * d.width, q[2].toFloat() * d.height)
                    send(k, true)
                } else if (e.action == KeyEvent.ACTION_UP && down.containsKey(k)) {
                    send(k, false)
                    down.remove(k)
                }
                return true
            }
            return false
        }

        private fun send(key: Int, press: Boolean) {
            val now = SystemClock.uptimeMillis()
            val n = down.size
            if (press && n == 1) downTime = now
            val pp = Array(n) { MotionEvent.PointerProperties() }
            val pc = Array(n) { MotionEvent.PointerCoords() }
            var i = 0
            var idx = 0
            for ((enKey, enVal) in down) {
                pp[i].id = enKey % 32
                pp[i].toolType = MotionEvent.TOOL_TYPE_FINGER
                pc[i].x = enVal[0]
                pc[i].y = enVal[1]
                pc[i].pressure = 1f
                pc[i].size = 1f
                if (enKey == key) idx = i
                i++
            }
            val act = if (n == 1) {
                if (press) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP
            } else {
                (if (press) MotionEvent.ACTION_POINTER_DOWN else MotionEvent.ACTION_POINTER_UP) or (idx shl 8)
            }
            val m = MotionEvent.obtain(downTime, now, act, n, pp, pc, 0, 0, 1f, 1f, 0, 0, 0x1002, 0)
            real?.dispatchTouchEvent(m)
            m.recycle()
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
                    val m = MotionEvent.obtain(
                        start, SystemClock.uptimeMillis(),
                        q[1].toInt(), q[2].toFloat(), q[3].toFloat(), 0
                    )
                    m.source = 0x1002
                    real?.dispatchTouchEvent(m)
                    m.recycle()
                }, delay)
            }
        }

        private fun toast(s: String) = Toast.makeText(a, s, Toast.LENGTH_SHORT).show()

        fun menu() {
            val items = arrayOf(
                "Bind key / gamepad button",
                if (recording) "■ Stop macro recording" else "● Record macro",
                "▶ Play macro",
                "Clear key bindings"
            )
            AlertDialog.Builder(a).setTitle("🎮 Falcon Game Controls").setItems(items) { _, w ->
                when (w) {
                    0 -> {
                        binding = true
                        point = null
                        toast("Tap the game button position • තැන tap කරන්න")
                    }
                    1 -> {
                        if (recording) {
                            App.write(cfg(pkg, "macro"), macro.toString())
                            toast("Macro saved")
                        } else {
                            macro.setLength(0)
                            last = 0
                            toast("Recording…")
                        }
                        recording = !recording
                    }
                    2 -> play()
                    else -> cfg(pkg, "keys").delete()
                }
            }.show()
        }
    }
}

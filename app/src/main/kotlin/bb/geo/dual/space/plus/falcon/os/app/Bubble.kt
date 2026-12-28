package bb.geo.dual.space.plus.falcon.os.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.ImageView
import android.widget.TextView
import android.widget.FrameLayout
import android.view.ViewGroup
import java.io.File
import kotlin.math.abs

/**
 * Falcon OS floating assistant button.
 * Tap → assistant-style popup menu (does NOT open the full GEO-Space activity by default).
 * Drag to move. Auto-hides (fades) after idle.
 */
class Bubble : Service() {

    private var wm: WindowManager? = null
    private var torch = false
    private var bubble: TextView? = null
    private var panel: View? = null
    private var lp: WindowManager.LayoutParams? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private val h = Handler(Looper.getMainLooper())
    private var hideRunnable: Runnable? = null
    private val NEON = 0xff00bfff.toInt()
    // v3.41: on-screen gamepad + floating game chip FULLY REMOVED.

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Required within seconds of startForegroundService(), otherwise Android kills GEO-Space.
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel("bubble", "Falcon bubble", NotificationManager.IMPORTANCE_LOW)
                )
                startForeground(
                    8,
                    Notification.Builder(this, "bubble")
                        .setContentTitle("Falcon floating button")
                        .setSmallIcon(android.R.drawable.ic_menu_view)
                        .build()
                )
            } catch (t: Throwable) {
                App.logThrowable("Bubble foreground start failed", t)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val game = intent?.getBooleanExtra("game", false) == true
        // v3.33 launched-app detection: Main passes the exact clone it opened.
        intent?.getStringExtra("pkg")?.takeIf { it.isNotBlank() }?.let { bubPkg = it }
        intent?.getStringExtra("appname")?.takeIf { it.isNotBlank() }?.let { bubLabel = it }
        if (bubPkg == null) detectLaunched()
        if (bubble != null) {
            if (game) showStats()
            return START_STICKY
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        bubble = TextView(this).apply {
            text = "◈"
            textSize = 22f
            setTextColor(0xffffffff.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            includeFontPadding = false
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xee1a237e.toInt(), 0xee00bfff.toInt(), 0xee7c4dff.toInt())
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(3, NEON)
            }
            alpha = 0.92f
        }
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        // Equal width and height keeps the button round on every screen density.
        val dpSize = intArrayOf(44, 56, 68)[getSharedPreferences("s", 0).getInt("bubble_size", 1).coerceIn(0, 2)]
        val px = (dpSize * resources.displayMetrics.density).toInt()
        lp = WindowManager.LayoutParams(
            px,
            px,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 16
            y = 200
        }
        val last = floatArrayOf(0f, 0f)
        var moved = false
        bubble!!.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    last[0] = e.rawX; last[1] = e.rawY; moved = false
                    cancelAutoHide()
                    bubble!!.alpha = 1f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - last[0]
                    val dy = e.rawY - last[1]
                    if (abs(dx) > 6 || abs(dy) > 6) {
                        moved = true
                        lp!!.x -= dx.toInt()
                        lp!!.y += dy.toInt()
                        last[0] = e.rawX; last[1] = e.rawY
                        try {
                            wm!!.updateViewLayout(bubble, lp)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) togglePanel()
                    if (panel == null) scheduleAutoHide()
                    true
                }
                else -> false
            }
        }
        try {
            wm!!.addView(bubble, lp)
            scheduleAutoHide()
            if (game || getSharedPreferences("s", 0).getBoolean("stats", false)) showStats()
        } catch (e: Exception) {
            App.log("bubble: $e")
            stopSelf()
        }
        return START_STICKY
    }

    private var stats: StatusView? = null
    private var lastRx = 0L
    private var lastTx = 0L
    // v3.29: Bubble status overlay reuses StatusMetrics (same 2-4 lines,
    // CPU/temp/power/app-data/app-name) instead of its old fixed 2 lines.
    private var bubRx = -1L
    private var bubTx = -1L
    private var bubPkg: String? = null
    private var bubLabel: String? = null
    @Volatile private var fpsCount = 0
    @Volatile private var fpsValue = 0
    private var fpsWindowAt = 0L
    @Volatile private var pingMs = -1
    private var pingBusy = false
    private var frameCb: android.view.Choreographer.FrameCallback? = null

    private val tick = object : Runnable {
        override fun run() {
            val view = stats ?: return
            try {
                val rx = android.net.TrafficStats.getTotalRxBytes()
                val tx = android.net.TrafficStats.getTotalTxBytes()
                val downB = (rx - lastRx).coerceAtLeast(0)
                val upB = (tx - lastTx).coerceAtLeast(0)
                lastRx = rx
                lastTx = tx
                fun speed(b: Long): String {
                    val kb = b / 1024.0
                    return if (kb >= 1024) "%.1f MB/s".format(kb / 1024.0) else "${kb.toInt()} KB/s"
                }
                val down = speed(downB)
                val up = speed(upB)

                // v3.33 CORRECT FPS: frames counted over a true 1s window,
                // divided by elapsed seconds, then smoothed. Old code copied
                // the raw count every tick, so Ultra (0.5s) halved it and
                // Saver (2.5s) multiplied it — always wrong.
                val nowMs = android.os.SystemClock.uptimeMillis()
                if (fpsWindowAt == 0L) fpsWindowAt = nowMs
                val elapsed = (nowMs - fpsWindowAt).coerceAtLeast(1L)
                if (elapsed >= 1000L) {
                    val raw = (fpsCount * 1000L / elapsed).toInt()
                    fpsValue = StatusMetrics.fpsSmooth(raw)
                    fpsCount = 0
                    fpsWindowAt = nowMs
                }

                val mem = android.app.ActivityManager.MemoryInfo()
                (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(mem)
                val ramPct = ((mem.totalMem - mem.availMem) * 100 / mem.totalMem).toInt()

                val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val battTemp = (battery?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
                val thermal = readThermalC()
                val tempStr = if (thermal != null) "%.0f°C".format(thermal) else "%.0f°C".format(battTemp)

                val power = readPowerUsage()
                val gpu = readGpu()
                val pingStr = if (pingMs >= 0) "${pingMs}ms" else "…"

// v3.29: full StatusMetrics lines (2-4 per settings): fps/net/ping,
                // CPU+temp/GPU+temp/RAM, battery/power/app data, app name.
                try {
                    val uid0 = android.os.Process.myUid()
                    // v3.36: ALWAYS re-detect. Old code detected once, so the
                    // status kept showing the first app after switching games.
                    // A different running app now takes over instantly and
                    // its data counters reset (StatusMetrics handles the pkg
                    // change; bubRx/bubTx reset here for a clean first rate).
                    val prevPkg = bubPkg
                    detectLaunched()
                    if (bubPkg != null && prevPkg != null && bubPkg != prevPkg) { bubRx = -1L; bubTx = -1L }
                    val (snap0, traf0) = StatusMetrics.snapshot(this@Bubble, fpsValue, bubPkg ?: this@Bubble.packageName, bubLabel ?: "Falcon OS", uid0, bubRx, bubTx)
                    bubRx = traf0.first; bubTx = traf0.second
                    view.bind(snap0, StatusMetrics.textColor(), StatusMetrics.fontSize(), StatusMetrics.iconsOn())
                } catch (_: Throwable) {
                    view.bindPlain("↓$down  ↑$up  FPS $fpsValue  Ping $pingStr  GPU $gpu  $tempStr  $power  RAM $ramPct%", StatusMetrics.textColor(), StatusMetrics.fontSize())
                }

                maybePing()
            } catch (t: Throwable) {
                App.logThrowable("status tick", t)
            }
            // v3.26 power-aware: Ultra=500ms, Balanced=1000ms, Battery Saver/Light=2500ms.
            val pm = try { getSharedPreferences("s", 0).getInt("power_mode", 1) } catch (_: Throwable) { 1 }
            h.postDelayed(this, when (pm) { 0 -> 500L; 2, 3 -> 2500L; else -> 1000L })
        }
    }

    /** v3.36: find the launched clone via the shared auto-detect
     *  (StatusMetrics.resolveApp): running clone process wins, then the
     *  last launched app remembered by Main. Safe to call every tick. */
    private fun detectLaunched() {
        try {
            val r = StatusMetrics.resolveApp(bubPkg)
            bubPkg = r.pkg
            bubLabel = r.label
        } catch (_: Throwable) {}
    }

    private fun startFpsCounter() {
        stopFpsCounter()
        fpsWindowAt = android.os.SystemClock.uptimeMillis()
        StatusMetrics.fpsReset()
        val cb = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                fpsCount++
                if (stats != null) {
                    android.view.Choreographer.getInstance().postFrameCallback(this)
                }
            }
        }
        frameCb = cb
        try {
            android.view.Choreographer.getInstance().postFrameCallback(cb)
        } catch (t: Throwable) {
            App.logThrowable("FPS counter", t)
        }
    }

    private fun stopFpsCounter() {
        frameCb?.let {
            try {
                android.view.Choreographer.getInstance().removeFrameCallback(it)
            } catch (_: Throwable) {
            }
        }
        frameCb = null
        fpsCount = 0
    }

    private fun maybePing() {
        if (pingBusy) return
        pingBusy = true
        Thread {
            var ms = -1
            try {
                val start = System.nanoTime()
                val p = java.net.InetAddress.getByName("1.1.1.1")
                val ok = p.isReachable(900)
                if (ok) ms = ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(1)
                else {
                    // TCP fallback to Cloudflare DNS
                    val s = java.net.Socket()
                    try {
                        val t0 = System.nanoTime()
                        s.connect(java.net.InetSocketAddress("1.1.1.1", 443), 900)
                        ms = ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
                    } finally {
                        try { s.close() } catch (_: Throwable) {}
                    }
                }
            } catch (_: Throwable) {
                ms = -1
            }
            pingMs = ms
            pingBusy = false
        }.start()
    }

    /** Best-effort GPU load/freq from common sysfs nodes. */
    private fun readGpu(): String {
        val paths = arrayOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/gpubusy",
            "/sys/devices/platform/kgsl-3d0.0/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/devfreq/gpufreq/load",
            "/sys/class/misc/mali0/device/utilization",
            "/sys/kernel/gpu/gpu_busy"
        )
        for (path in paths) {
            try {
                val f = java.io.File(path)
                if (!f.canRead()) continue
                val raw = f.readText().trim()
                if (raw.isEmpty()) continue
                // gpubusy sometimes "busy total"
                val parts = raw.split(Regex("\\s+"))
                if (parts.size >= 2) {
                    val busy = parts[0].toLongOrNull()
                    val total = parts[1].toLongOrNull()
                    if (busy != null && total != null && total > 0)
                        return "${(busy * 100 / total).toInt()}%"
                }
                val n = raw.filter { it.isDigit() || it == '.' }.toFloatOrNull()
                if (n != null) return "${n.toInt()}%"
                return raw.take(8)
            } catch (_: Throwable) {
            }
        }
        // Freq fallback
        for (path in arrayOf(
            "/sys/class/kgsl/kgsl-3d0/gpuclk",
            "/sys/class/devfreq/gpufreq/cur_freq"
        )) {
            try {
                val f = java.io.File(path)
                if (!f.canRead()) continue
                val hz = f.readText().trim().toLongOrNull() ?: continue
                val mhz = hz / 1_000_000L
                if (mhz > 0) return "${mhz}MHz"
            } catch (_: Throwable) {
            }
        }
        return "n/a"
    }

    private fun readThermalC(): Double? {
        try {
            val dir = java.io.File("/sys/class/thermal")
            if (!dir.isDirectory) return null
            var best: Double? = null
            dir.listFiles()?.forEach { zone ->
                try {
                    val type = java.io.File(zone, "type").takeIf { it.canRead() }?.readText()?.trim().orEmpty()
                    val t = java.io.File(zone, "temp").takeIf { it.canRead() }?.readText()?.trim()?.toDoubleOrNull()
                        ?: return@forEach
                    // millidegree C common
                    val c = if (t > 200) t / 1000.0 else t
                    if (c < 1 || c > 120) return@forEach
                    val prefer = type.contains("cpu", true) || type.contains("gpu", true) ||
                        type.contains("skin", true) || type.contains("battery", true)
                    if (prefer || best == null) best = c
                } catch (_: Throwable) {
                }
            }
            return best
        } catch (_: Throwable) {
            return null
        }
    }

    /** Battery current draw when available (mW or mA). */
    private fun readPowerUsage(): String {
        return try {
            val bm = getSystemService(BATTERY_SERVICE) as android.os.BatteryManager
            // microamperes; negative on many devices while discharging
            val ua = bm.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            if (ua == Long.MIN_VALUE || ua == 0L) {
                val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
                val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
                if (pct >= 0) "Bat $pct%" else "Pwr n/a"
            } else {
                val ma = kotlin.math.abs(ua) / 1000.0
                if (ma >= 1000) "Pwr %.1fA".format(ma / 1000.0) else "Pwr %.0fmA".format(ma)
            }
        } catch (_: Throwable) {
            "Pwr n/a"
        }
    }

    private fun showStats() {
        if (stats != null) return
        // v3.31: shared icon-row StatusView; drag to move, tap toggles
        // full-black / mid-transparent (saved %). Position kept in prefs.
        val alphaPct0 = (App.read(File(App.dir, "status_alpha_default.txt")).toIntOrNull() ?: 55).coerceIn(5, 100)
        val view = StatusView(this).apply {
            applyStyle(alphaPct0, StatusMetrics.bgColor())
            bindPlain("Status…", StatusMetrics.textColor(), StatusMetrics.fontSize())
        }
        val type = lp?.type ?: if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val sp = getSharedPreferences("s", 0)
        val savedX = sp.getInt("stats_x", Int.MIN_VALUE)
        val savedY = sp.getInt("stats_y", Int.MIN_VALUE)
        val params = WindowManager.LayoutParams(
            -2, -2, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = if (savedX == Int.MIN_VALUE) Gravity.BOTTOM or Gravity.END else Gravity.TOP or Gravity.START
            x = if (savedX == Int.MIN_VALUE) 8 else savedX
            y = if (savedY == Int.MIN_VALUE) 8 else savedY
            alpha = 0.92f
        }
        var dX = 0f; var dY = 0f; var moved = false
        var startX = 0; var startY = 0
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    // v3.32: drag in SCREEN coordinates. The old code used
                    // v.x/v.y (view-local = 0) so the first move jumped.
                    // params.x/y are gravity-relative offsets, so track the
                    // grab offset from the window's top-left corner instead.
                    val loc = intArrayOf(0, 0)
                    v.getLocationOnScreen(loc)
                    dX = e.rawX - loc[0]; dY = e.rawY - loc[1]
                    startX = params.x; startY = params.y
                    moved = false
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val loc = intArrayOf(0, 0)
                    v.getLocationOnScreen(loc)
                    val nx = (e.rawX - dX).toInt()
                    val ny = (e.rawY - dY).toInt()
                    if (kotlin.math.abs(nx - loc[0]) + kotlin.math.abs(ny - loc[1]) > 6) moved = true
                    // Keep TOP|START gravity so x/y map directly to screen px.
                    if (params.gravity != (Gravity.TOP or Gravity.START)) {
                        params.gravity = Gravity.TOP or Gravity.START
                    }
                    params.x = nx; params.y = ny
                    // Side-snap: hug left/right edge -> compact (same as in-game).
                    val sw = v.context.resources.displayMetrics.widthPixels
                    val side = nx < sw * 0.2f || nx > sw * 0.7f
                    val sc = if (side) 0.92f else 1f
                    v.scaleX = sc; v.scaleY = sc
                    try { wm!!.updateViewLayout(v, params) } catch (_: Exception) {}
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        getSharedPreferences("s", 0).edit()
                            .putInt("stats_x", params.x).putInt("stats_y", params.y).apply()
                    } else {
                        // Tap overlay = full black; tap again or outside tap = mid transparent (saved %).
                        val full = view.background?.alpha == 255
                        val mid = (App.read(File(App.dir, "status_alpha_default.txt")).toIntOrNull() ?: 55).coerceIn(5, 100)
                        if (full) {
                            view.applyStyle(mid, StatusMetrics.bgColor())
                        } else {
                            view.background?.alpha = 255
                        }
                    }
                    true
                }
                android.view.MotionEvent.ACTION_OUTSIDE -> {
                    // Outside tap = back to saved mid transparency.
                    val mid = (App.read(File(App.dir, "status_alpha_default.txt")).toIntOrNull() ?: 55).coerceIn(5, 100)
                    view.applyStyle(mid, StatusMetrics.bgColor())
                    true
                }
                else -> false
            }
        }
        try {
            wm!!.addView(view, params)
            stats = view
            lastRx = android.net.TrafficStats.getTotalRxBytes()
            lastTx = android.net.TrafficStats.getTotalTxBytes()
            startFpsCounter()
            maybePing()
            h.postDelayed(tick, 400)
            App.log("Status overlay ON (icons fps/net/ping/cpu/gpu/temp/power/data)")
        } catch (e: Exception) {
            App.log("status line: $e")
        }
    }

    private fun hideStats() {
        h.removeCallbacks(tick)
        stopFpsCounter()
        stats?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        stats = null
    }

    private fun scheduleAutoHide() {
        cancelAutoHide()
        hideRunnable = Runnable {
            bubble?.animate()?.alpha(0.35f)?.setDuration(400)?.start()
            dismissPanel()
        }
        h.postDelayed(hideRunnable!!, 4500)
    }

    private fun cancelAutoHide() {
        hideRunnable?.let { h.removeCallbacks(it) }
        hideRunnable = null
    }

    private fun togglePanel() {
        if (panel != null) {
            dismissPanel()
            return
        }
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 24)
            background = GradientDrawable().apply {
                cornerRadius = 28f
                setColor(0xf00a0a18.toInt())
                setStroke(2, NEON)
            }
        }
        fun row(label: String, action: () -> Unit) {
            col.addView(TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(0xffffffff.toInt())
                setPadding(18, 16, 18, 16)
                setOnClickListener {
                    dismissPanel()
                    action()
                }
            })
        }
        col.addView(TextClock(this).apply {
            format24Hour = "GEO-Space  •  HH:mm:ss"
            format12Hour = "GEO-Space  •  HH:mm:ss"
            textSize = 15f
            setTextColor(NEON)
            setPadding(18, 8, 18, 8)
        })
        val info = TextView(this).apply {
            textSize = 13f
            setTextColor(NEON)
            setPadding(18, 8, 18, 8)
            visibility = View.GONE
        }
        col.addView(info)
        // Shown inside the list, so the running app is never paused.
        fun infoRow(label: String, load: () -> String) {
            col.addView(item(label) {
                info.visibility = View.VISIBLE
                info.text = "Loading…"
                Thread {
                    val result = try {
                        load()
                    } catch (t: Throwable) {
                        App.logThrowable("Bubble $label failed", t)
                        "Not available"
                    }
                    h.post { info.text = result }
                }.start()
            })
        }
        infoRow("📊  Status") { AppTools.status(this) }
        infoRow("📱  Device info") {
            "${Build.MANUFACTURER} ${Build.MODEL}\nAndroid ${Build.VERSION.RELEASE}\nRAM: ${AppTools.deviceRam(this)}"
        }
        infoRow("📄  Crash log") { App.read(File(App.dir, "log.txt")).takeLast(1500).ifBlank { "Empty" } }
        val awake = (lp!!.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
        row(if (awake) "☀  Keep screen on: ON" else "☀  Keep screen on: OFF") {
            lp!!.flags = lp!!.flags xor WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            try {
                wm!!.updateViewLayout(bubble, lp)
            } catch (e: Exception) {
                App.log("keep screen on: $e")
            }
        }
        row(if (torch) "🔦  Flashlight: ON" else "🔦  Flashlight: OFF") { toggleTorch() }
        row("📸  Screenshot") { openPanel("action", "Screenshot") }
        row(if (Recorder.running) "⏹  Stop recording" else "⏺  Record screen") { openPanel("action", "Record") }
        row(if (stats != null) "📈  Status line: ON" else "📈  Status line: OFF") {
            val on = stats == null
            getSharedPreferences("s", 0).edit().putBoolean("stats", on).apply()
            if (on) showStats() else hideStats()
        }
        // v3.33 transparent controls on the floating panel (no Settings trip).
        val curAlpha = (App.read(File(App.dir, "status_alpha_default.txt")).toIntOrNull() ?: 55).coerceIn(5, 100)
        row("🎨  Overlay transparency: $curAlpha% — change…") {
            val names = arrayOf("25% mid transparent", "55% default", "75% solid-ish", "100% full black")
            val vals = intArrayOf(25, 55, 75, 100)
            FalconTheme.styleDialog(android.app.AlertDialog.Builder(this@Bubble).setTitle("Status overlay background")
                .setItems(names) { _, w ->
                    val pct = vals[w]
                    App.write(File(App.dir, "status_alpha_default.txt"), pct.toString())
                    stats?.applyStyle(pct, StatusMetrics.bgColor())
                    FalconTheme.toast(this@Bubble, "Background $pct% (tap overlay = full black, outside = this)")
                }
                .setNegativeButton("Close", null).show())
        }
        infoRow("📊  All status now") {
            // Fresh all-status line incl. detected launched app name (v3.36:
            // always re-detect so switching games shows the right app).
            detectLaunched()
            val uidA = android.os.Process.myUid()
            val (snapA, _) = StatusMetrics.snapshot(this@Bubble, fpsValue, bubPkg ?: packageName, bubLabel ?: "Falcon OS", uidA, -1L, -1L)
            StatusMetrics.allStatusLine(snapA)
        }
        row("☰  Falcon menu") { openPanel("menu", null) }
        row("🧽  Clear all app cache") {
            background("Clear cache") {
                AppTools.clearAllCache(this)
                "All app cache cleared"
            }
        }
        row("⏻  Kill all apps") {
            background("Kill apps") {
                AppTools.killAll(this)
                "All clones stopped"
            }
        }
        row("🧹  Clear host cache") {
            try {
                cacheDir.deleteRecursively()
                externalCacheDir?.deleteRecursively()
                FalconTheme.toast(this, "Host cache cleared")
            } catch (t: Throwable) {
                App.logThrowable("Bubble clear cache", t)
            }
        }
        row("✕  Hide button (until restart)") {
            stopSelf()
        }

        row("—  All settings  —") {}
        val inList = setOf("Status", "Device info", "Crash log", "Record", "Kill all apps", "Clear all cache")
        for (title in Main.SETTINGS) if (title !in inList) row("⚙  $title") { openPanel("action", title) }
        row("◈  Open GEO-Space home (background — game keeps running)") {
            // Background-first: options above run in place; this row only opens
            // the host when the user explicitly asks. The running clone is NOT
            // restarted or relaunched.
            startActivity(Intent(this, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        row("◈  Keep working in background (close this menu)") {
            dismissPanel()
        }

        val scroll = ScrollView(this).apply {
            addView(col)
        }
        panel = scroll
        panelLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            (resources.displayMetrics.heightPixels * 0.6).toInt(),
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (lp?.x ?: 16) + 8
            y = 100
        }
        scroll.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) dismissPanel()
            false
        }
        try {
            wm!!.addView(panel, panelLp)
        } catch (e: Exception) {
            App.log("bubble panel: $e")
            panel = null
        }
    }

    private fun toggleTorch() {
        try {
            val cameras = getSystemService(CAMERA_SERVICE) as CameraManager
            val id = cameras.cameraIdList.firstOrNull {
                cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: run { FalconTheme.toast(this, "No flashlight"); return }
            cameras.setTorchMode(id, !torch)
            torch = !torch
        } catch (e: Exception) {
            App.log("flashlight: $e")
            FalconTheme.toast(this, "Flashlight is in use")
        }
    }

    private fun openPanel(key: String, value: String?) {
        val i = Intent(this, Panel::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (value == null) i.putExtra(key, true) else i.putExtra(key, value)
        startActivity(i)
    }

    private fun item(label: String, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 15f
        setTextColor(0xffffffff.toInt())
        setPadding(18, 16, 18, 16)
        setOnClickListener { action() }
    }

    private fun background(name: String, job: () -> String) {
        Thread {
            val result = try {
                job()
            } catch (t: Throwable) {
                App.logThrowable("Bubble $name failed", t)
                "$name failed"
            }
            h.post { FalconTheme.toast(this, result) }
        }.start()
    }

    private fun dismissPanel() {
        try {
            if (panel != null && wm != null) wm!!.removeView(panel)
        } catch (_: Exception) {
        }
        panel = null
        panelLp = null
    }

    
    override fun onDestroy() {
        hideStats()
        cancelAutoHide()
        dismissPanel()
        hideStats()
        try {
            if (wm != null && bubble != null) wm!!.removeView(bubble)
        } catch (_: Exception) {
        }
        wm = null
        bubble = null
        super.onDestroy()
    }
}

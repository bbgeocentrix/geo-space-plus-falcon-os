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
import android.widget.Toast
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
    private var gameChip: ImageView? = null
    private var gameChipLp: WindowManager.LayoutParams? = null
    private var padLayer: FrameLayout? = null
    private var padVisible = false
    private var gameCtrlVisible = true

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
        if (bubble != null) {
            if (game) showStats()
            showGameControlChip()
            return START_STICKY
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        bubble = TextView(this).apply {
            text = "◈"
            textSize = 22f
            setTextColor(0xffffffff.toInt())
            gravity = Gravity.CENTER
            setPadding(28, 22, 28, 22)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xee1a237e.toInt(), 0xee00bfff.toInt(), 0xee7c4dff.toInt())
            ).apply {
                cornerRadius = 100f
                setStroke(3, NEON)
            }
            alpha = 0.92f
        }
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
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
            // Always show game-control floating icon when overlay is allowed
            showGameControlChip()
            if (game || File(App.dir, "macro.all").exists() || getSharedPreferences("s", 0).getBoolean("pad", false)) {
                // Ready gamepad layer toggled from the chip
            }
        } catch (e: Exception) {
            App.log("bubble: $e")
            stopSelf()
        }
        return START_STICKY
    }

    private var stats: TextView? = null
    private var lastRx = 0L
    private var lastTx = 0L
    private val tick = object : Runnable {
        override fun run() {
            val view = stats ?: return
            val rx = android.net.TrafficStats.getTotalRxBytes()
            val tx = android.net.TrafficStats.getTotalTxBytes()
            val mem = android.app.ActivityManager.MemoryInfo()
            (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(mem)
            val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val temp = (battery?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10
            val cpu = try {
                val load = java.io.File("/proc/loadavg").readText().split(" ")
                "CPU ${load[0]}"
            } catch (_: Throwable) { "CPU —" }
            view.text = "↓${(rx - lastRx) / 1024} ↑${(tx - lastTx) / 1024} KB/s  " +
                "RAM ${(mem.totalMem - mem.availMem) * 100 / mem.totalMem}%  $cpu  ${temp}°C"
            lastRx = rx
            lastTx = tx
            h.postDelayed(this, 1000)
        }
    }

    private fun showStats() {
        if (stats != null) return
        val view = TextView(this).apply {
            textSize = 11f
            setTextColor(NEON)
            setBackgroundColor(0xcc080808.toInt())
            setPadding(12, 4, 12, 4)
        }
        val params = WindowManager.LayoutParams(
            -2, -2, lp!!.type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            alpha = 0.8f // Lets touches pass through on Android 12+.
        }
        try {
            wm!!.addView(view, params)
            stats = view
            lastRx = android.net.TrafficStats.getTotalRxBytes()
            lastTx = android.net.TrafficStats.getTotalTxBytes()
            h.postDelayed(tick, 1000)
        } catch (e: Exception) {
            App.log("status line: $e")
        }
    }

    private fun hideStats() {
        h.removeCallbacks(tick)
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
        row("☰  Falcon menu") { openPanel("menu", null) }
        row(if (padVisible) "🎛  On-screen gamepad: ON" else "🎛  On-screen gamepad: OFF") {
            if (padVisible) hidePad() else showPad()
            dismissPanel()
        }
        row(if (gameChip != null) "🎮  Game control icon: ON" else "🎮  Game control icon: OFF") {
            if (gameChip != null) hideGameControlChip() else showGameControlChip()
            dismissPanel()
        }
        val macroOn = File(App.dir, "macro.all").exists()
        row(if (macroOn) "🎮  Macro / game controls: ON" else "🎮  Macro / game controls: OFF") {
            background("Macro") {
                val flag = File(App.dir, "macro.all")
                AppTools.list().forEach {
                    if (macroOn) GameTools.cfg(it.pkg, "on").delete() else App.write(GameTools.cfg(it.pkg, "on"), "1")
                }
                if (macroOn) flag.delete() else App.write(flag, "1")
                AppTools.killAll(this)
                "Macro ${if (macroOn) "off" else "on"}. Open the app again."
            }
        }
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
                Toast.makeText(this, "Host cache cleared", Toast.LENGTH_SHORT).show()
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
        row("◈  Open GEO-Space home") {
            startActivity(Intent(this, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        val scroll = ScrollView(this).apply {
            addView(col)
        }
        panel = scroll
        panelLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            (resources.displayMetrics.heightPixels * 0.6).toInt(),
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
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
            } ?: return Toast.makeText(this, "No flashlight", Toast.LENGTH_SHORT).show()
            cameras.setTorchMode(id, !torch)
            torch = !torch
        } catch (e: Exception) {
            App.log("flashlight: $e")
            Toast.makeText(this, "Flashlight is in use", Toast.LENGTH_SHORT).show()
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
            h.post { Toast.makeText(this, result, Toast.LENGTH_SHORT).show() }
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

    
    /** Floating game-control icon (vector) — always visible next to the main bubble when possible. */
    private fun showGameControlChip() {
        if (wm == null || gameChip != null) return
        try {
            val type = if (Build.VERSION.SDK_INT >= 26)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            val chip = ImageView(this).apply {
                setImageResource(R.drawable.gamepad)
                setPadding(22, 22, 22, 22)
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0xee1a237e.toInt(), 0xee7c4dff.toInt())
                ).apply {
                    cornerRadius = 100f
                    setStroke(3, NEON)
                }
                alpha = 0.95f
                contentDescription = "Game controls"
                setOnClickListener {
                    if (padVisible) hidePad() else showPad()
                }
                setOnLongClickListener {
                    // Open game tools quick menu
                    Toast.makeText(
                        this@Bubble,
                        if (padVisible) "Gamepad ON — tap icon to hide" else "Gamepad OFF — tap icon to show",
                        Toast.LENGTH_SHORT
                    ).show()
                    true
                }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = 16
                y = 320
            }
            wm!!.addView(chip, params)
            gameChip = chip
            gameChipLp = params
            App.log("Game control chip shown")
        } catch (t: Throwable) {
            App.logThrowable("showGameControlChip", t)
        }
    }

    private fun hideGameControlChip() {
        try {
            gameChip?.let { wm?.removeView(it) }
        } catch (_: Exception) {
        }
        gameChip = null
        gameChipLp = null
    }

    /** PSP-like on-screen gamepad as small overlay clusters (does not block the whole screen). */
    private fun showPad() {
        if (wm == null || padLayer != null) return
        try {
            val type = if (Build.VERSION.SDK_INT >= 26)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            val dens = resources.displayMetrics.density
            fun sz(v: Int) = (v * dens).toInt()
            val root = FrameLayout(this)
            // We only add the root as a tracking holder; actual visible pads are child overlays stored as tags
            val overlays = ArrayList<View>()

            fun makeBtn(label: String): TextView = TextView(this).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(0xffffffff.toInt())
                setPadding(sz(6), sz(6), sz(6), sz(6))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xcc0a1a3a.toInt())
                    setStroke(3, NEON)
                }
                alpha = 0.9f
                minWidth = sz(48)
                minHeight = sz(48)
                setOnTouchListener { v, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            v.alpha = 1f
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            v.alpha = 0.9f
                            true
                        }
                        else -> false
                    }
                }
            }

            fun addCluster(gravity: Int, x: Int, y: Int, content: View) {
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    this.gravity = gravity
                    this.x = x
                    this.y = y
                }
                wm!!.addView(content, params)
                overlays.add(content)
            }

            // Left D-pad cluster
            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(makeBtn("▲"), sz(52), sz(52))
                addView(LinearLayout(this@Bubble).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(makeBtn("◀"), sz(52), sz(52))
                    addView(makeBtn("●"), sz(44), sz(44))
                    addView(makeBtn("▶"), sz(52), sz(52))
                })
                addView(makeBtn("▼"), sz(52), sz(52))
            }
            addCluster(Gravity.BOTTOM or Gravity.START, sz(8), sz(24), left)

            // Right face buttons
            val right = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(makeBtn("△"), sz(52), sz(52))
                addView(LinearLayout(this@Bubble).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(makeBtn("□"), sz(52), sz(52))
                    addView(makeBtn("○"), sz(52), sz(52))
                })
                addView(makeBtn("✕"), sz(52), sz(52))
            }
            addCluster(Gravity.BOTTOM or Gravity.END, sz(8), sz(24), right)

            // Top L / R / SEL / START
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(sz(8), sz(4), sz(8), sz(4))
                background = GradientDrawable().apply {
                    cornerRadius = 40f
                    setColor(0x66080808.toInt())
                    setStroke(2, NEON)
                }
                addView(makeBtn("L"), sz(56), sz(40))
                addView(makeBtn("SEL"), sz(56), sz(36))
                addView(makeBtn("START"), sz(64), sz(36))
                addView(makeBtn("R"), sz(56), sz(40))
            }
            addCluster(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, sz(48), top)

            // Hide control
            val hide = ImageView(this).apply {
                setImageResource(R.drawable.gamectrl)
                setPadding(sz(12), sz(12), sz(12), sz(12))
                background = GradientDrawable().apply {
                    cornerRadius = 100f
                    setColor(0xee1a237e.toInt())
                    setStroke(2, NEON)
                }
                setOnClickListener { hidePad() }
            }
            addCluster(Gravity.TOP or Gravity.START, sz(12), sz(48), hide)

            // Store list of overlays on a holder view
            root.tag = overlays
            padLayer = root
            padVisible = true
            getSharedPreferences("s", 0).edit().putBoolean("pad", true).apply()
            Toast.makeText(this, "Gamepad ON — L/R · D-pad · face buttons", Toast.LENGTH_SHORT).show()
            App.log("Overlay gamepad clusters shown (${overlays.size})")
        } catch (t: Throwable) {
            App.logThrowable("showPad", t)
            Toast.makeText(this, "Gamepad failed — enable Display over other apps", Toast.LENGTH_LONG).show()
        }
    }

    private fun hidePad() {
        try {
            @Suppress("UNCHECKED_CAST")
            val overlays = padLayer?.tag as? List<View>
            overlays?.forEach { v ->
                try { wm?.removeView(v) } catch (_: Exception) {}
            }
        } catch (_: Exception) {
        }
        padLayer = null
        padVisible = false
        getSharedPreferences("s", 0).edit().putBoolean("pad", false).apply()
        try {
            Toast.makeText(this, "Gamepad OFF", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
        }
    }


    override fun onDestroy() {
        hidePad()
        hideGameControlChip()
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

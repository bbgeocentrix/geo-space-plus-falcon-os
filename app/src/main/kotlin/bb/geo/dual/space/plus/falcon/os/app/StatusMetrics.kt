package bb.geo.dual.space.plus.falcon.os.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.view.WindowManager
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

/**
 * System / network / thermal / power metrics for the Falcon status overlay.
 * v3.31: extended snapshot (CPU/GPU %, all temps, battery %, time, RAM,
 * storage, app data), user-configurable fields/order/lines/colors, and
 * icon rows via [buildRows]. Blocked readings show "—" honestly.
 */
object StatusMetrics {
    private val lastRx = AtomicLong(-1)
    private val lastTx = AtomicLong(-1)
    private val lastAt = AtomicLong(0)
    @Volatile private var downKbS = 0L
    @Volatile private var upKbS = 0L
    @Volatile private var pingMs: Int = -1
    @Volatile private var pingAt = 0L

    // ---- user config (App.dir files, shared by both overlays) ----
    fun lines(): Int = App.read(File(App.dir, "status_lines.txt")).toIntOrNull()?.coerceIn(1, 40) ?: 4
    fun alphaPct(): Int = App.read(File(App.dir, "status_alpha_default.txt")).toIntOrNull()?.coerceIn(5, 100) ?: 55
    fun textColor(): Int = try {
        App.read(File(App.dir, "status_text_color.txt")).trim().toInt()
    } catch (_: Throwable) { FalconTheme.NEON }
    fun bgColor(): Int = try {
        App.read(File(App.dir, "status_bg_color.txt")).trim().toInt()
    } catch (_: Throwable) { FalconTheme.BG }
    fun fontSize(): Float = App.read(File(App.dir, "status_font.txt")).toFloatOrNull()?.coerceIn(8f, 16f) ?: 10.5f
    fun iconsOn(): Boolean = App.read(File(App.dir, "status_icons.txt")).trim() != "0"

    /** All available fields in canonical order. */
    val ALL_FIELDS = listOf(
        "fps", "down", "up", "ping", "cpu", "cputemp", "gpu", "gputemp",
        "alltemp", "power", "batt", "ram", "appdata", "appname", "time", "storage",
        "cores", "bright", "sound", "nettype", "uptime",
        // v3.36: more correct info (app process/network delay, real refresh, device)
        "netdelay", "refreshrate", "device"
    )
    val FIELD_LABELS = mapOf(
        "fps" to "FPS", "down" to "Download speed", "up" to "Upload speed",
        "ping" to "Ping (ms)", "cpu" to "CPU usage %", "cputemp" to "CPU temperature",
        "gpu" to "GPU usage %", "gputemp" to "GPU temperature",
        "alltemp" to "All temperatures", "power" to "Power usage",
        "batt" to "Battery % + temp", "ram" to "RAM usage %",
        "appdata" to "Launched-app data (1s + total)", "appname" to "App name",
        "time" to "Clock time", "storage" to "Free storage",
        "cores" to "CPU load + cores", "bright" to "Screen brightness",
        "sound" to "Media volume", "nettype" to "Network type + signal",
        "uptime" to "Uptime + charge state",
        "netdelay" to "Network delay (ms)", "refreshrate" to "Display refresh (Hz)",
        "device" to "Device + Android"
    )
    val FIELD_ICONS = mapOf(
        "fps" to "st_fps", "down" to "st_down", "up" to "st_up", "ping" to "st_ping",
        "cpu" to "st_cpu", "cputemp" to "st_temp", "gpu" to "st_gpu", "gputemp" to "st_gputemp",
        "alltemp" to "st_heat", "power" to "st_power", "batt" to "st_batt",
        "ram" to "st_ram", "appdata" to "st_data", "appname" to "st_app",
        "time" to "st_clock", "storage" to "st_disk",
        "cores" to "st_cpu2", "bright" to "st_sun", "sound" to "st_sound",
        "nettype" to "st_signal", "uptime" to "st_theme",
        "netdelay" to "st_netdelay", "refreshrate" to "st_refresh", "device" to "st_device"
    )
    val DEFAULT_FIELDS = listOf(
        "fps", "down", "up", "ping", "cpu", "cputemp", "gpu", "gputemp",
        "power", "batt", "appdata", "appname"
    )

    /** Persist enabled fields in user order (comma list). */
    fun saveFields(fields: List<String>) {
        val clean = fields.filter { ALL_FIELDS.contains(it) }.distinct()
        App.write(File(App.dir, "status_fields.txt"), clean.joinToString(","))
    }

    /** Enabled fields in user order (falls back to defaults). */
    fun enabledFields(): List<String> {
        val raw = App.read(File(App.dir, "status_fields.txt")).trim()
        if (raw.isBlank()) return DEFAULT_FIELDS
        val f = raw.split(",").map { it.trim() }.filter { ALL_FIELDS.contains(it) }.distinct()
        return if (f.isEmpty()) DEFAULT_FIELDS else f
    }

    data class Snapshot(
        val fps: Int,
        val downKbS: Long,
        val upKbS: Long,
        val pingMs: Int,
        val ramPct: Int,
        val cpuLoad: String,
        val cpuPct: Int,
        val gpuPct: String,
        val cpuTempC: String,
        val gpuTempC: String,
        val batTempC: String,
        val allTemps: String,
        val powerMw: String,
        val battPct: Int,
        val freeGb: String,
        val clock: String,
        val appDownKb: Long,
        val appUpKb: Long,
        val appTotalMb: String,
        val appName: String,
        val cores: String,
        val bright: String,
        val sound: String,
        val netType: String,
        val uptime: String,
        val lines: Int,
        // v3.36 more info
        val appDelayMs: Int = -1,
        val refreshHz: String = "—",
        val device: String = "—"
    )

    fun sampleNetwork() {
        val now = SystemClock.elapsedRealtime()
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        val prevAt = lastAt.get()
        val prx = lastRx.get()
        val ptx = lastTx.get()
        lastRx.set(rx)
        lastTx.set(tx)
        lastAt.set(now)
        if (prx >= 0 && prevAt > 0 && now > prevAt) {
            val sec = ((now - prevAt) / 1000.0).coerceAtLeast(0.5)
            downKbS = (((rx - prx) / 1024.0) / sec).toLong().coerceAtLeast(0)
            upKbS = (((tx - ptx) / 1024.0) / sec).toLong().coerceAtLeast(0)
        }
    }

    /** Non-blocking ping sample (TCP connect RTT to 1.1.1.1:443). */
    fun samplePingAsync() {
        val now = SystemClock.elapsedRealtime()
        if (now - pingAt < 4000) return
        pingAt = now
        Thread {
            try {
                val t0 = SystemClock.elapsedRealtime()
                Socket().use { s ->
                    s.soTimeout = 1500
                    s.connect(InetSocketAddress("1.1.1.1", 443), 1500)
                }
                pingMs = (SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)
            } catch (_: Throwable) {
                pingMs = -1
            }
        }.start()
    }

    fun thermalC(): Pair<String, String> {
        var cpu: String = "—"
        var gpu: String = "—"
        try {
            val zones = File("/sys/class/thermal").listFiles()?.filter { it.name.startsWith("thermal_zone") }.orEmpty()
            val temps = mutableListOf<Pair<String, Float>>()
            for (z in zones) {
                val type = try { File(z, "type").readText().trim().lowercase() } catch (_: Throwable) { "" }
                val raw = try { File(z, "temp").readText().trim().toLong() } catch (_: Throwable) { continue }
                val c = if (raw > 1000) raw / 1000f else raw.toFloat()
                if (c in 1f..120f) temps.add(type to c)
            }
            val cpuZones = temps.filter { it.first.contains("cpu") || it.first.contains("soc") }
            val gpuZones = temps.filter { it.first.contains("gpu") || it.first.contains("mali") || it.first.contains("adreno") }
            if (cpuZones.isNotEmpty()) cpu = "%.0f°".format(cpuZones.map { it.second }.average())
            if (gpuZones.isNotEmpty()) gpu = "%.0f°".format(gpuZones.map { it.second }.average())
        } catch (_: Throwable) {}
        return cpu to gpu
    }

    /** All readable thermal zones: "cpu 42° gpu 38° soc 40° bat 31°" (best effort). */
    fun allTemps(): String {
        return try {
            val zones = File("/sys/class/thermal").listFiles()?.filter { it.name.startsWith("thermal_zone") }.orEmpty().take(8)
            val parts = mutableListOf<String>()
            for (z in zones) {
                val type = try { File(z, "type").readText().trim().lowercase() } catch (_: Throwable) { "" }
                val raw = try { File(z, "temp").readText().trim().toLong() } catch (_: Throwable) { continue }
                val c = if (raw > 1000) raw / 1000f else raw.toFloat()
                if (c !in 1f..120f) continue
                val key = when {
                    type.contains("cpu") -> "cpu"
                    type.contains("gpu") || type.contains("mali") || type.contains("adreno") -> "gpu"
                    type.contains("soc") -> "soc"
                    type.contains("batt") -> "bat"
                    type.contains("skin") -> "skin"
                    else -> type.take(4).ifBlank { "t" }
                }
                parts.add("$key %.0f°".format(c))
            }
            if (parts.isEmpty()) "—" else parts.distinct().joinToString(" ")
        } catch (_: Throwable) { "—" }
    }

    fun battery(c: Context): Pair<String, String> {
        return try {
            val bm = c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val intent = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val temp = intent?.getIntExtra("temperature", 0)?.let { "%.1f°".format(it / 10f) } ?: "—"
            val ua = if (Build.VERSION.SDK_INT >= 21) {
                try { bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) } catch (_: Throwable) { 0L }
            } else 0L
            val mw = if (ua != 0L) {
                val volts = intent?.getIntExtra("voltage", 0)?.let { it / 1000f } ?: 3.8f
                val w = (Math.abs(ua) / 1_000_000.0) * volts
                if (w >= 0.05) "%.1fW".format(w) else "—"
            } else "—"
            temp to mw
        } catch (_: Throwable) {
            "—" to "—"
        }
    }

    fun batteryPct(c: Context): Int = try {
        val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (level >= 0 && scale > 0) level * 100 / scale else -1
    } catch (_: Throwable) { -1 }

    fun ramPct(c: Context): Int = try {
        val mem = ActivityManager.MemoryInfo()
        (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mem)
        ((mem.totalMem - mem.availMem) * 100 / mem.totalMem).toInt()
    } catch (_: Throwable) { 0 }

    fun cpuLoad(): String = try {
        File("/proc/loadavg").readText().split(" ")[0]
    } catch (_: Throwable) { "—" }

    fun gpuLoad(): String {
        val paths = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/gpubusy",
            "/sys/devices/platform/kgsl-3d0.0/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/devfreq/gpufreq/load",
            "/sys/class/misc/mali0/device/utilization",
            "/sys/kernel/gpu/gpu_busy"
        )
        for (path in paths) {
            try {
                val f = File(path)
                if (!f.canRead()) continue
                val raw = f.readText().trim().substringBefore('@')
                if (raw.isEmpty()) continue
                val parts = raw.split(Regex("\\s+"))
                if (parts.size >= 2) {
                    val busy = parts[0].toLongOrNull()
                    val total = parts[1].toLongOrNull()
                    if (busy != null && total != null && total > 0)
                        return "${(busy * 100 / total).toInt()}%"
                }
                val n = raw.filter { it.isDigit() || it == '.' }.toFloatOrNull()
                if (n != null) return "${n.toInt().coerceIn(0, 100)}%"
                continue
            } catch (_: Throwable) {}
        }
        return "—"
    }

    fun uidTraffic(uid: Int): Pair<Long, Long> {
        if (uid <= 0) return 0L to 0L
        return try {
            val rx = TrafficStats.getUidRxBytes(uid)
            val tx = TrafficStats.getUidTxBytes(uid)
            (if (rx < 0) 0 else rx) to (if (tx < 0) 0 else tx)
        } catch (_: Throwable) {
            0L to 0L
        }
    }

    // ---- v3.36 auto-detect: ONE correct answer for "which app is running" ----
    data class ResolvedApp(val pkg: String, val label: String, val uid: Int, val running: Boolean)

    fun appLabel(c: Context?, pkg: String): String {
        if (pkg.isBlank()) return "Falcon OS"
        // Host PM first (clone PM inside a game often cannot resolve labels).
        try {
            val host = App.context()
            if (host != null) return host.packageManager.getApplicationLabel(
                host.packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Throwable) {}
        try {
            if (c != null) return c.packageManager.getApplicationLabel(
                c.packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Throwable) {}
        // Clone list knows the label even for imported-only apps.
        try {
            val v = AppTools.list().firstOrNull { it.pkg == pkg }
            if (v != null) return c?.packageManager?.getApplicationLabel(v.info)?.toString() ?: pkg.substringAfterLast('.')
        } catch (_: Throwable) {}
        return pkg.substringAfterLast('.').ifBlank { pkg }
    }

    fun appUid(c: Context?, pkg: String): Int {
        try {
            val host = App.context()
            if (host != null) return host.packageManager.getApplicationInfo(pkg, 0).uid
        } catch (_: Throwable) {}
        try { if (c != null) return c.packageManager.getApplicationInfo(pkg, 0).uid } catch (_: Throwable) {}
        return -1
    }

    /** True when a virtual process for [pkg] is alive right now. */
    fun isRunning(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        return try {
            AppTools.processes().any { it.name == pkg || it.name.startsWith("$pkg:") }
        } catch (_: Throwable) { false }
    }

    /**
     * Auto-detect the currently running/launched clone.
     * Priority: explicit hint (if still running) > newest running clone
     * process > last_launched.txt > host itself.
     * The host package and ":pN" engine slots are never reported as the app.
     */
    fun resolveApp(hintPkg: String? = null): ResolvedApp {
        val hostPkg = try { App.context()?.packageName ?: "" } catch (_: Throwable) { "" }
        val clones = try { AppTools.list() } catch (_: Throwable) { emptyList() }
        val clonePkgs = clones.map { it.pkg }.toSet()
        val runningPkgs = try {
            AppTools.processes()
                .map { it.name.substringBefore(":") }
                .filter { it.isNotBlank() && it != hostPkg && !it.startsWith("$hostPkg:") && !Regex(".*:p\\d+$").matches(it) }
        } catch (_: Throwable) { emptyList() }
        val runningClone = runningPkgs.firstOrNull { it in clonePkgs }
            ?: runningPkgs.firstOrNull()
        val hint = hintPkg?.trim().orEmpty()
        val last = try { App.read(File(App.dir, "last_launched.txt")).trim() } catch (_: Throwable) { "" }
        val lastPkg = last.substringBefore("|").trim()
        val lastName = last.substringAfter("|", "").trim()
        val chosen = when {
            hint.isNotBlank() && hint != hostPkg && (hint in clonePkgs || runningPkgs.contains(hint)) -> hint
            runningClone != null -> runningClone
            hint.isNotBlank() && hint != hostPkg -> hint
            lastPkg.isNotBlank() && lastPkg != hostPkg -> lastPkg
            else -> hostPkg
        }
        val label = when {
            chosen == hostPkg -> "Falcon OS"
            chosen == lastPkg && lastName.isNotBlank() -> lastName
            else -> appLabel(null, chosen)
        }
        return ResolvedApp(chosen, label, appUid(null, chosen), runningPkgs.contains(chosen))
    }

    /** Display refresh rate of the active display, e.g. "90Hz". */
    fun refreshHz(c: Context): String {
        return try {
            val wm = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val hz = if (Build.VERSION.SDK_INT >= 30) {
                wm.defaultDisplay?.refreshRate ?: 0f
            } else {
                @Suppress("DEPRECATION") wm.defaultDisplay?.refreshRate ?: 0f
            }
            if (hz > 0f) "${hz.toInt()}Hz" else "—"
        } catch (_: Throwable) { "—" }
    }

    /** Device + Android version, e.g. "Pixel 8 · Android 14". */
    fun deviceInfo(): String {
        val model = listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }
            .joinToString(" ").trim()
        val name = model.ifBlank { "Device" }
        return "$name · Android ${Build.VERSION.RELEASE ?: "?"}"
    }

    /** CPU load average + core count, e.g. "1.24 · 8 cores". */
    fun coresInfo(): String {
        val cores = try { Runtime.getRuntime().availableProcessors() } catch (_: Throwable) { 0 }
        val load = try { File("/proc/loadavg").readText().split(" ")[0] } catch (_: Throwable) { "—" }
        return if (cores > 0) "$load · $cores cores" else load
    }

    /** Screen brightness % (window override first, then system setting). */
    fun brightness(c: Context): String {
        return try {
            var v = -1f
            val act = c as? android.app.Activity
            val lp = act?.window?.attributes
            if (lp != null && lp.screenBrightness >= 0f) v = lp.screenBrightness
            if (v < 0f) {
                val sys = android.provider.Settings.System.getInt(
                    c.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, -1
                )
                if (sys >= 0) v = sys / 255f
            }
            if (v < 0f) "—" else "${(v * 100).toInt().coerceIn(0, 100)}%"
        } catch (_: Throwable) { "—" }
    }

    /** Media volume % of max. */
    fun soundPct(c: Context): String = try {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max > 0) "${(cur * 100 / max).coerceIn(0, 100)}%" else "—"
    } catch (_: Throwable) { "—" }

    /** Wi-Fi / mobile / ethernet + signal level, e.g. "Wi-Fi 4/4". */
    fun netType(c: Context): String {
        return try {
            val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return "—"
            val caps = cm.getNetworkCapabilities(net) ?: return "—"
            val kind = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                else -> "Net"
            }
            val sig = try {
                val wm = c.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
                val rssi = wm.connectionInfo?.rssi ?: -127
                ((rssi + 100) / 15).coerceIn(0, 4)
            } catch (_: Throwable) { -1 }
            if (kind == "Wi-Fi" && sig >= 0) "$kind $sig/4" else kind
        } catch (_: Throwable) { "—" }
    }

    /** Uptime (d h m) + charging state, e.g. "2d 4h · Charging". */
    fun uptimeInfo(c: Context): String {
        return try {
            val ms = SystemClock.elapsedRealtime()
            val d = ms / 86400000L
            val h = (ms / 3600000L) % 24
            val m = (ms / 60000L) % 60
            val up = when {
                d > 0 -> "${d}d ${h}h"
                h > 0 -> "${h}h ${m}m"
                else -> "${m}m"
            }
            val charging = try {
                val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
                pm.isPowerSaveMode
            } catch (_: Throwable) { false }
            val plugged = try {
                val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val pluggedNow = i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
                val st = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                pluggedNow != 0 && (st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL)
            } catch (_: Throwable) { false }
            val state = when {
                plugged -> "Charging"
                charging -> "Saver"
                else -> "Uptime"
            }
            "$up · $state"
        } catch (_: Throwable) { "—" }
    }

    private var lastClockAt = 0L
    private var lastClockSec = -1L

    /** Host seconds since boot, smoothed (for FPS fallback). */
    fun hostSeconds(nowMs: Long): Long {
        if (nowMs - lastClockAt >= 1000 || lastClockSec < 0) {
            lastClockAt = nowMs
            lastClockSec = SystemClock.elapsedRealtime() / 1000L
        }
        return lastClockSec
    }

    fun snapshot(
        c: Context,
        fps: Int,
        pkg: String,
        appLabel: String,
        uid: Int,
        lastAppRx: Long,
        lastAppTx: Long
    ): Pair<Snapshot, Pair<Long, Long>> {
        // v3.36: never trust a stale caller package. If the caller passed
        // the host/blank or an app that is no longer running, re-detect.
        // The in-game overlay passes its own clone pkg (running) so it wins.
        val resolved = resolveApp(pkg.takeIf { it.isNotBlank() })
        val effPkg = resolved.pkg
        val effLabel = when {
            appLabel.isNotBlank() && appLabel != "Falcon OS" && pkg == effPkg -> appLabel
            else -> resolved.label
        }
        val effUid = if (uid > 0 && pkg == effPkg) uid else resolved.uid
        sampleNetwork()
        samplePingAsync()
        val (cpuT, gpuT) = thermalC()
        val (batT, power) = battery(c)
        val (rx, tx) = uidTraffic(effUid)
        // v3.36 CORRECT per-app rates: divide by the REAL elapsed seconds
        // between samples (old code assumed 1s, so 0.5s/2.5s ticks lied),
        // and reset cleanly when the detected app changes.
        val nowMs = SystemClock.elapsedRealtime()
        val prevAt = appRateAt
        val prevPkg = appRatePkg
        val sameApp = prevPkg == effPkg && lastAppRx >= 0
        val sec = if (sameApp && prevAt > 0 && nowMs > prevAt) ((nowMs - prevAt) / 1000.0).coerceIn(0.1, 10.0) else 0.0
        val dRx = if (sec > 0) (((rx - lastAppRx).coerceAtLeast(0) / 1024.0) / sec).toLong() else 0L
        val dTx = if (sec > 0) (((tx - lastAppTx).coerceAtLeast(0) / 1024.0) / sec).toLong() else 0L
        appRateAt = nowMs
        appRatePkg = effPkg
        val totalMb = "%.1fMB".format((rx + tx) / (1024.0 * 1024.0))
        val freeGb = try {
            val st = android.os.StatFs("/storage/emulated/0")
            "%.1fGB free".format(st.availableBytes / (1024.0 * 1024.0 * 1024.0))
        } catch (_: Throwable) { "—" }
        val clock = try {
            java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        } catch (_: Throwable) { "—" }
        val snap = Snapshot(
            fps = fps,
            downKbS = downKbS,
            upKbS = upKbS,
            pingMs = pingMs,
            ramPct = ramPct(c),
            cpuLoad = cpuLoad(),
            cpuPct = cpuPercent(),
            gpuPct = gpuLoad(),
            cpuTempC = cpuT,
            gpuTempC = gpuT,
            batTempC = batT,
            allTemps = allTemps(),
            powerMw = power,
            battPct = batteryPct(c),
            freeGb = freeGb,
            clock = clock,
            appDownKb = dRx,
            appUpKb = dTx,
            appTotalMb = totalMb,
            appName = effLabel.ifBlank { effPkg.substringAfterLast('.') },
            cores = coresInfo(),
            bright = brightness(c),
            sound = soundPct(c),
            netType = netType(c),
            uptime = uptimeInfo(c),
            lines = lines(),
            // App delay: reuse the async TCP ping when the shown app is the
            // host/running clone; honest "—" when it cannot be measured.
            appDelayMs = if (pingMs >= 0) pingMs else -1,
            refreshHz = refreshHz(c),
            device = deviceInfo()
        )
        return snap to (rx to tx)
    }

    @Volatile private var appRateAt = 0L
    @Volatile private var appRatePkg = ""

    // v3.33 FPS: exponential smoothing so the value is correct + stable.
    // fpsSmooth returns the smoothed FPS for a raw measured value; 0 raw
    // (no frames in window) decays toward 0 honestly.
    @Volatile private var fpsSmoothF = 0f
    @Volatile private var fpsInit = false
    fun fpsSmooth(raw: Int): Int {
        val r = raw.coerceIn(0, 240).toFloat()
        fpsSmoothF = if (!fpsInit) { fpsInit = true; r } else fpsSmoothF * 0.55f + r * 0.45f
        return fpsSmoothF.toInt().coerceIn(0, 240)
    }
    fun fpsReset() { fpsInit = false; fpsSmoothF = 0f }

    /** One-line all-status summary for panels/logs (no icons). */
    fun allStatusLine(s: Snapshot): String =
        "App: ${s.appName} · FPS ${fieldValue(s, "fps")} · ↓${s.downKbS}KB/s ↑${s.upKbS}KB/s · ping ${fieldValue(s, "ping")} · delay ${fieldValue(s, "netdelay")} · CPU ${fieldValue(s, "cpu")} · ${s.cpuTempC} · GPU ${fieldValue(s, "gpu")} · ${s.gpuTempC} · ${s.allTemps} · power ${fieldValue(s, "power")} · batt ${fieldValue(s, "batt")} · RAM ${s.ramPct}% · ${s.appName} ↓${s.appDownKb}KB/s ↑${s.appUpKb}KB/s all ${s.appTotalMb} · ${s.refreshHz} · ${s.device} · ${s.clock}"

    private var lastStatAt = 0L
    private var lastStatTotal = 0L
    private var lastStatIdle = 0L
    @Volatile private var cpuPctCache = -1

    /** System CPU busy % from /proc/stat, sampled at most every 2s. */
    fun cpuPercent(): Int {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStatAt < 2000 && cpuPctCache >= 0) return cpuPctCache
        return try {
            val parts = File("/proc/stat").readLines().firstOrNull { it.startsWith("cpu ") }
                ?.trim()?.split(Regex("\\s+")) ?: return cpuPctCache
            val nums = parts.drop(1).mapNotNull { it.toLongOrNull() }
            if (nums.size < 5) return cpuPctCache
            val idle = nums[3] + (nums.getOrNull(4) ?: 0L)
            val total = nums.sum()
            lastStatAt = now
            if (lastStatTotal > 0 && total > lastStatTotal) {
                val dTotal = total - lastStatTotal
                val dIdle = idle - lastStatIdle
                cpuPctCache = if (dTotal > 0) (((dTotal - dIdle) * 100) / dTotal).toInt().coerceIn(0, 100) else cpuPctCache
            }
            lastStatTotal = total; lastStatIdle = idle
            cpuPctCache
        } catch (_: Throwable) { cpuPctCache }
    }

    /** /proc/stat is blocked on newer Android: show average core clock vs max, marked "clk" (not load). */
    private fun cpuClock(): String {
        val r = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { i ->
            try {
                val d = "/sys/devices/system/cpu/cpu$i/cpufreq/"
                File(d + "scaling_cur_freq").readText().trim().toFloat() / File(d + "cpuinfo_max_freq").readText().trim().toFloat()
            } catch (_: Throwable) { null }
        }
        return if (r.isEmpty()) "n/a" else "${(r.average() * 100).toInt()}% clk"
    }

    /** Value text for one field (no icon). */
    fun fieldValue(s: Snapshot, field: String): String = when (field) {
        "fps" -> if (s.fps <= 0) "FPS …" else "${s.fps}"
        "down" -> "${s.downKbS}KB/s"
        "up" -> "${s.upKbS}KB/s"
        "ping" -> if (s.pingMs < 0) "n/a" else "${s.pingMs}ms"
        "cpu" -> if (s.cpuPct >= 0) "${s.cpuPct}%" else cpuClock()
        "cputemp" -> s.cpuTempC
        "gpu" -> if (s.gpuPct == "—") "GPU n/a" else s.gpuPct
        "gputemp" -> s.gpuTempC
        "alltemp" -> if (s.allTemps == "—") "temps n/a" else s.allTemps
        "power" -> if (s.powerMw == "—") "power n/a" else s.powerMw
        "batt" -> (if (s.battPct >= 0) "${s.battPct}% " else "") + s.batTempC
        "ram" -> "${s.ramPct}%"
        "appdata" -> "↓${s.appDownKb} ↑${s.appUpKb} KB/s all ${s.appTotalMb}"
        "appname" -> s.appName
        "time" -> s.clock
        "storage" -> if (s.freeGb == "—") "storage n/a" else s.freeGb
        "cores" -> s.cores
        "bright" -> if (s.bright == "—") "bright n/a" else s.bright
        "sound" -> if (s.sound == "—") "sound n/a" else s.sound
        "nettype" -> if (s.netType == "—") "net n/a" else s.netType
        "uptime" -> if (s.uptime == "—") "uptime n/a" else s.uptime
        "netdelay" -> if (s.appDelayMs < 0) "n/a" else "${s.appDelayMs}ms"
        "refreshrate" -> s.refreshHz
        "device" -> s.device
        else -> ""
    }

    /**
     * Group enabled fields into at most [Snapshot.lines] rows (1..40).
     * Row 1 is always FPS+net+ping when enabled; app name goes last when
     * many lines are requested. Returns field lists per row.
     */
    fun buildRows(s: Snapshot): List<List<String>> {
        val fields = enabledFields()
        val want = s.lines.coerceIn(1, 40)
        if (fields.isEmpty()) return listOf(emptyList())
        if (want >= fields.size) return fields.map { listOf(it) }
        // Chunk evenly into `want` rows.
        val rows = mutableListOf<MutableList<String>>()
        val per = (fields.size + want - 1) / want
        var i = 0
        while (i < fields.size) {
            rows.add(fields.subList(i, minOf(i + per, fields.size)).toMutableList())
            i += per
        }
        return rows
    }

    /** Plain-text format (fallback / accessibility). */
    fun format(s: Snapshot): String {
        val rows = buildRows(s)
        return rows.joinToString("\n") { row ->
            row.joinToString("  ") { f ->
                val v = fieldValue(s, f)
                if (f == "appname") v else "${FIELD_LABELS[f] ?: f} $v"
            }
        }
    }
}

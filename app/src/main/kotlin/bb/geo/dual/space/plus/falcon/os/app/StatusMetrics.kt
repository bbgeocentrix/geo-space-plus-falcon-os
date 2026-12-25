package bb.geo.dual.space.plus.falcon.os.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

/**
 * System / network / thermal / power metrics for the Falcon status overlay.
 * Updates are safe to call from a 1s UI timer; ping is sampled in background.
 */
object StatusMetrics {
    private val lastRx = AtomicLong(-1)
    private val lastTx = AtomicLong(-1)
    private val lastAt = AtomicLong(0)
    @Volatile private var downKbS = 0L
    @Volatile private var upKbS = 0L
    @Volatile private var pingMs: Int = -1
    @Volatile private var pingAt = 0L

    data class Snapshot(
        val fps: Int,
        val downKbS: Long,
        val upKbS: Long,
        val pingMs: Int,
        val ramPct: Int,
        val cpuLoad: String,
        val cpuTempC: String,
        val gpuTempC: String,
        val batTempC: String,
        val powerMw: String,
        val appDownKb: Long,
        val appUpKb: Long,
        val appTotalMb: String,
        val appName: String,
        val lines: Int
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
        // CPU: average of thermal zones; GPU: zones named gpu if present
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
            val cpuZones = temps.filter { it.first.contains("cpu") || it.first.contains("soc") || it.first.contains("skin") }
            val gpuZones = temps.filter { it.first.contains("gpu") || it.first.contains("mali") || it.first.contains("adreno") }
            if (cpuZones.isNotEmpty()) cpu = "%.0f°".format(cpuZones.map { it.second }.average())
            else if (temps.isNotEmpty()) cpu = "%.0f°".format(temps.map { it.second }.average())
            if (gpuZones.isNotEmpty()) gpu = "%.0f°".format(gpuZones.map { it.second }.average())
        } catch (_: Throwable) {}
        return cpu to gpu
    }

    fun battery(c: Context): Pair<String, String> {
        // temp C, power estimate
        return try {
            val bm = c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val intent = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val temp = intent?.getIntExtra("temperature", 0)?.let { "%.1f°".format(it / 10f) } ?: "—"
            val ua = if (Build.VERSION.SDK_INT >= 21) {
                try { bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) } catch (_: Throwable) { 0L }
            } else 0L
            val uv = if (Build.VERSION.SDK_INT >= 21) {
                try { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) } catch (_: Throwable) { 0 }
            } else 0
            // current_now is µA on most devices (sign = charge/discharge)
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

    fun ramPct(c: Context): Int = try {
        val mem = ActivityManager.MemoryInfo()
        (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mem)
        ((mem.totalMem - mem.availMem) * 100 / mem.totalMem).toInt()
    } catch (_: Throwable) { 0 }

    fun cpuLoad(): String = try {
        File("/proc/loadavg").readText().split(" ")[0]
    } catch (_: Throwable) { "—" }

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

    fun snapshot(
        c: Context,
        fps: Int,
        pkg: String,
        appLabel: String,
        uid: Int,
        lastAppRx: Long,
        lastAppTx: Long
    ): Pair<Snapshot, Pair<Long, Long>> {
        sampleNetwork()
        samplePingAsync()
        val (cpuT, gpuT) = thermalC()
        val (batT, power) = battery(c)
        val (rx, tx) = uidTraffic(uid)
        val dRx = if (lastAppRx >= 0) ((rx - lastAppRx) / 1024).coerceAtLeast(0) else 0
        val dTx = if (lastAppTx >= 0) ((tx - lastAppTx) / 1024).coerceAtLeast(0) else 0
        val totalMb = "%.1fMB".format((rx + tx) / (1024.0 * 1024.0))
        val lines = App.read(File(App.dir, "status_lines.txt")).toIntOrNull()?.coerceIn(2, 4) ?: 3
        val snap = Snapshot(
            fps = fps,
            downKbS = downKbS,
            upKbS = upKbS,
            pingMs = pingMs,
            ramPct = ramPct(c),
            cpuLoad = cpuLoad(),
            cpuTempC = cpuT,
            gpuTempC = gpuT,
            batTempC = batT,
            powerMw = power,
            appDownKb = dRx,
            appUpKb = dTx,
            appTotalMb = totalMb,
            appName = appLabel.ifBlank { pkg.takeLast(20) },
            lines = lines
        )
        return snap to (rx to tx)
    }

    fun format(s: Snapshot): String {
        val ping = if (s.pingMs < 0) "—" else "${s.pingMs}ms"
        val l1 = "FPS ${s.fps}  ↓${s.downKbS} ↑${s.upKbS} KB/s  ping $ping"
        val l2 = "CPU ${s.cpuLoad} ${s.cpuTempC}  GPU ${s.gpuTempC}  RAM ${s.ramPct}%"
        val l3 = "Bat ${s.batTempC}  ${s.powerMw}  App ↓${s.appDownKb} ↑${s.appUpKb} KB  ${s.appTotalMb}"
        val l4 = s.appName
        return when (s.lines) {
            2 -> "$l1\n$l2"
            4 -> "$l1\n$l2\n$l3\n$l4"
            else -> "$l1\n$l2\n$l3"
        }
    }
}

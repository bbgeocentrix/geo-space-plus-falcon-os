package bb.geo.dual.space.plus.falcon.os.app

import android.app.Application
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.app.configuration.ClientConfiguration
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * GEO-Space + Falcon OS host Application.
 *
 * v3.25.1 hotfix (app would not start on Android 14/15):
 *  - The engine MUST be attached in [attachBaseContext] (before onCreate),
 *    following the NewBlackbox sample sequence: closeCodeInit ->
 *    onBeforeMainApplicationAttach -> doAttachBaseContext ->
 *    onAfterMainApplicationAttach. Attaching only in onCreate left the
 *    engine half-initialised and crashed the host on modern Android.
 *  - Every engine step is individually guarded: a failure is logged and
 *    surfaced via [engineError] instead of killing the host UI, so the
 *    home screen always opens and Menu -> Crash log stays reachable.
 *  - Store.prepare / OBB sync / AutoImport run defensively and never block
 *    or crash first launch.
 */
class App : Application() {

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        if (base == null) return
        instance = this
        // Internal dir must exist before any logging (also used in clone processes).
        dir = try { File(base.filesDir, "geo-space").apply { mkdirs() } } catch (_: Throwable) { File("geo-space") }
        installCrashLog()
        log("GEO-Space attach • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) • ${Build.MANUFACTURER} ${Build.MODEL}")
        val core = try { BlackBoxCore.get() } catch (t: Throwable) {
            engineError = "Falcon OS engine get: ${t.message ?: t.javaClass.simpleName}"
            logThrowable("Falcon OS engine get failed", t)
            return
        }
        try { core.closeCodeInit() } catch (t: Throwable) { logThrowable("closeCodeInit failed", t) }
        try { core.onBeforeMainApplicationAttach(this, base) } catch (t: Throwable) { logThrowable("onBeforeMainApplicationAttach failed", t) }
        try {
            core.doAttachBaseContext(base, object : ClientConfiguration() {
                override fun getHostPackageName(): String = try { base.packageName } catch (_: Throwable) { "unknown" }
                override fun isHideRoot(): Boolean = true
            })
            engineAttached = true
        } catch (t: Throwable) {
            engineError = "${t.javaClass.simpleName}: ${t.message ?: "engine attach failed"}"
            logThrowable("Falcon OS engine attach failed", t)
        }
        try { core.onAfterMainApplicationAttach(this, base) } catch (t: Throwable) { logThrowable("onAfterMainApplicationAttach failed", t) }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Primary folders first, so Importer / AutoImport always find them.
        // Guarded: folder creation must never crash first launch.
        try { Store.prepare(this) } catch (t: Throwable) { logThrowable("Store.prepare on first launch", t) }
        try {
            BlackBoxCore.get().doCreate()
            if (engineAttached) {
                engineReady = true
                log("Falcon OS engine ready")
            } else if (engineError == null) {
                engineError = "Engine attach did not run in this process"
            }
        } catch (t: Throwable) {
            engineError = "${t.javaClass.simpleName}: ${t.message ?: "engine create failed"}"
            logThrowable("Falcon OS engine create failed", t)
        }
        // OBB source of truth is GEO-Space/Android/obb — push everything in once.
        if (engineReady) Thread {
            try { Store.syncAllObbToEngine(this@App, 0) } catch (t: Throwable) {
                logThrowable("OBB sync at start", t)
            }
            // Files dropped into GEO-Space/Apps while the app was closed.
            try { AutoImport.scan(this@App, toast = false) } catch (t: Throwable) {
                logThrowable("AutoImport at start", t)
            }
        }.start()
        // v3.27 fast loading: hold a low-latency Wi-Fi lock + multicast lock
        // while GEO-Space runs so cloned apps load without Wi-Fi power-save
        // stalls (Facebook Lite / social / video apps). Guarded, never fatal.
        try { acquireFastNetworkLocks() } catch (t: Throwable) { logThrowable("Fast network locks", t) }
    }

    /** Re-acquire after the user toggles Menu → Network → Fast loading. */
    fun refreshFastNetworkLocks() {
        try { acquireFastNetworkLocks() } catch (t: Throwable) { logThrowable("Fast network locks refresh", t) }
    }

    private fun acquireFastNetworkLocks() {
        // v3.28: locks belong to the host process only. Cloned-app processes
        // also run this Application class; grabbing Wi-Fi/multicast locks in
        // every clone process is wasteful and can misbehave on some OEMs.
        try {
            val proc = if (Build.VERSION.SDK_INT >= 28) getProcessName() else null
            if (proc != null && proc != packageName) return
        } catch (_: Throwable) {}
        val on = try { getSharedPreferences("s", 0).getBoolean("fast_net", true) } catch (_: Throwable) { true }
        val wm = getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        if (!on) {
            releaseFastNetworkLocks()
            return
        }
        try {
            if (wifiLock == null) {
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                else WifiManager.WIFI_MODE_FULL
                wifiLock = wm.createWifiLock(mode, "GEO-Space:fast").apply { setReferenceCounted(false) }
            }
            if (wifiLock?.isHeld != true) wifiLock?.acquire()
        } catch (t: Throwable) { logThrowable("Wi-Fi lock acquire", t) }
        try {
            if (multicastLock == null) {
                multicastLock = wm.createMulticastLock("GEO-Space:mcast").apply { setReferenceCounted(false) }
            }
            if (multicastLock?.isHeld != true) multicastLock?.acquire()
        } catch (t: Throwable) { logThrowable("Multicast lock acquire", t) }
    }

    private fun releaseFastNetworkLocks() {
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Throwable) {}
        try { if (multicastLock?.isHeld == true) multicastLock?.release() } catch (_: Throwable) {}
    }

    private fun installCrashLog() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                log("CRASH in ${thread.name}:\n$sw")
            } catch (_: Throwable) {}
            previous?.uncaughtException(thread, error) ?: run {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    companion object {
        @Volatile private var wifiLock: WifiManager.WifiLock? = null
        @Volatile private var multicastLock: WifiManager.MulticastLock? = null

        @Volatile var engineAttached: Boolean = false
        @Volatile var engineReady: Boolean = false
        @Volatile var engineError: String? = null

        /** Internal config dir (per-app game configs, logs, status settings). */
        @Volatile var dir: File = File("geo-space")

        @Volatile private var instance: App? = null
        fun context(): Context? = instance

        private val mainHandler = Handler(Looper.getMainLooper())
        private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        private val logLock = Any()

        fun log(msg: String) {
            synchronized(logLock) {
                try {
                    val f = File(dir, "log.txt")
                    f.parentFile?.mkdirs()
                    if (f.exists() && f.length() > 512_000) {
                        val keep = f.readText().takeLast(256_000)
                        f.writeText(keep)
                    }
                    f.appendText("[${stamp.format(Date())}] $msg\n")
                } catch (_: Throwable) {}
            }
        }

        fun logThrowable(where: String, t: Throwable) {
            val sw = StringWriter()
            t.printStackTrace(PrintWriter(sw))
            log("$where: ${t.javaClass.simpleName}: ${t.message}\n$sw")
        }

        fun read(f: File): String = try {
            if (f.isFile) f.readText() else ""
        } catch (_: Throwable) { "" }

        fun write(f: File, text: String) {
            try {
                f.parentFile?.mkdirs()
                f.writeText(text)
            } catch (t: Throwable) {
                logThrowable("Write ${f.name} failed", t)
            }
        }

        /** Run on the UI thread (used by overlay code paths). */
        fun post(block: () -> Unit) {
            if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
        }
    }
}

package bb.geo.dual.space.plus.falcon.os.app

import android.app.Application
import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.app.configuration.ClientConfiguration
import java.io.File

/** Host Application: boots the virtual engine and keeps the local log. */
class App : Application() {

    companion object {
        private var host: Context? = null
        lateinit var dir: File
            private set
        @Volatile var engineAttached = false
            private set
        @Volatile var engineReady = false
            private set
        @Volatile var engineError: String? = null
            private set

        fun context(): Context? = host

        fun read(f: File): String = try { if (f.isFile) f.readText() else "" } catch (_: Throwable) { "" }

        fun write(f: File, s: String) {
            try { f.parentFile?.mkdirs(); f.writeText(s) } catch (t: Throwable) { Log.w("GEO-Space", "write ${f.name}", t) }
        }

        @Synchronized fun log(line: String) {
            Log.i("GEO-Space", line)
            try {
                val f = File(dir, "log.txt")
                if (f.length() > 512 * 1024) f.writeText(f.readText().takeLast(128 * 1024))
                f.appendText("${System.currentTimeMillis()} $line\n")
            } catch (_: Throwable) {}
        }

        fun logThrowable(what: String, t: Throwable) = log("$what: ${Log.getStackTraceString(t)}")
    }

    /** Low-latency Wi-Fi lock for "Fast loading" (fast_net pref). */
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    /**
     * Acquire or release Wi-Fi + multicast locks based on SharedPreferences
     * key "fast_net" (default true). Called from Main when the user toggles
     * Fast loading, and once at startup so the lock matches the saved pref.
     */
    @Suppress("DEPRECATION")
    fun refreshFastNetworkLocks() {
        try {
            val on = getSharedPreferences("s", Context.MODE_PRIVATE)
                .getBoolean("fast_net", true)
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return
            if (on) {
                if (wifiLock == null) {
                    wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "GEO-Space:FastNet")
                        .apply { setReferenceCounted(false); acquire() }
                } else if (wifiLock?.isHeld != true) {
                    wifiLock?.acquire()
                }
                if (multicastLock == null) {
                    multicastLock = wm.createMulticastLock("GEO-Space:FastNetMC")
                        .apply { setReferenceCounted(false); acquire() }
                } else if (multicastLock?.isHeld != true) {
                    multicastLock?.acquire()
                }
            } else {
                try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Throwable) {}
                wifiLock = null
                try { if (multicastLock?.isHeld == true) multicastLock?.release() } catch (_: Throwable) {}
                multicastLock = null
            }
        } catch (t: Throwable) {
            logThrowable("refreshFastNetworkLocks", t)
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        host = base
        dir = base.filesDir
        try {
            BlackBoxCore.get().doAttachBaseContext(base, object : ClientConfiguration() {
                override fun getHostPackageName(): String = base.packageName
            })
            engineAttached = true
        } catch (t: Throwable) {
            engineError = t.toString()
            logThrowable("Engine attach", t)
        }
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {
                if (!a.javaClass.name.startsWith("bb.geo.")) return
                val v = a.window.decorView
                v.alpha = 0f
                v.animate().alpha(1f).setDuration(220).start()
            }
            override fun onActivityStarted(a: android.app.Activity) {}
            override fun onActivityResumed(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivityStopped(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        try { refreshFastNetworkLocks() } catch (_: Throwable) {}
        if (!engineAttached) return
        try {
            BlackBoxCore.get().doCreate()
            engineReady = true
        } catch (t: Throwable) {
            engineError = t.toString()
            logThrowable("Engine create", t)
        }
    }
}

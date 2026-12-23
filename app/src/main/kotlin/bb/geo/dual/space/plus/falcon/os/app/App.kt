package bb.geo.dual.space.plus.falcon.os.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback
import top.niunaijun.blackbox.app.configuration.ClientConfiguration
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.RandomAccessFile
import java.io.StringWriter
import java.util.Date

class App : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        dir = base.filesDir.apply { mkdirs() }
        log("startup: package=${base.packageName}, sdk=${Build.VERSION.SDK_INT}, release=${Build.VERSION.RELEASE}, device=${Build.MANUFACTURER} ${Build.MODEL}")

        try {
            BlackBoxCore.get().doAttachBaseContext(base, object : ClientConfiguration() {
                override fun getHostPackageName(): String =
                    "bb.geo.dual.space.plus.falcon.os.app"

                // Keep crash reporting local. No remote log destination is configured.
                override fun getLogSenderChatId(): String = ""
            })
            engineAttached = true
            BlackBoxCore.get().addAppLifecycleCallback(object : AppLifecycleCallback() {
                override fun onActivityResumed(activity: Activity) {
                    try {
                        val pkg = BlackBoxCore.getAppPackageName() ?: return
                        GameTools.attach(activity, pkg)
                    } catch (t: Throwable) {
                        logThrowable("GameTools lifecycle attach", t)
                    }
                }
            })
            log("BlackBox attach completed")
        } catch (t: Throwable) {
            engineAttached = false
            engineReady = false
            engineError = t.message ?: t.javaClass.name
            logThrowable("BlackBox attach failed", t)
        }
    }

    override fun onCreate() {
        super.onCreate()

        // Capture full Java stack traces, including nested causes, before the
        // original Android/engine handler receives the exception.
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            logThrowable("UNCAUGHT thread=${thread.name}", e)
            old?.uncaughtException(thread, e)
        }

        if (!engineAttached) {
            log("BlackBox create skipped because attach did not complete")
            return
        }

        try {
            BlackBoxCore.get().doCreate()
            engineReady = true
            engineError = null
            log("BlackBox create completed; virtual engine ready")
        } catch (t: Throwable) {
            engineReady = false
            engineError = t.message ?: t.javaClass.name
            logThrowable("BlackBox create failed", t)
        }
    }

    companion object {
        @JvmField
        var dir: File = File(".")

        @Volatile
        @JvmField
        var engineAttached: Boolean = false

        @Volatile
        @JvmField
        var engineReady: Boolean = false

        @Volatile
        @JvmField
        var engineError: String? = null

        /** Keep a bounded local log while preserving newlines in stack traces. */
        @JvmStatic
        @Synchronized
        fun log(m: String) {
            try {
                val f = File(dir, "log.txt")
                val old = read(f)
                val entry = "${Date()} | ${m.trimEnd()}"
                val combined = if (old.isBlank()) entry else "$old\n$entry"
                val maxChars = 48_000
                val bounded = if (combined.length > maxChars) combined.takeLast(maxChars) else combined
                write(f, bounded)
            } catch (_: Throwable) {
                // Diagnostics must never crash the app.
            }
        }

        @JvmStatic
        fun logThrowable(tag: String, error: Throwable) {
            val writer = StringWriter()
            error.printStackTrace(PrintWriter(writer))
            log("$tag\n${writer}")
        }

        @JvmStatic
        fun read(f: File): String = try {
            if (f.isFile) String(bytes(f), Charsets.UTF_8) else ""
        } catch (_: Throwable) {
            ""
        }

        @JvmStatic
        fun bytes(f: File): ByteArray = RandomAccessFile(f, "r").use { r ->
            val length = r.length().coerceAtMost(48_000L).toInt()
            ByteArray(length).also { r.readFully(it) }
        }

        @JvmStatic
        fun write(f: File, s: String) {
            try {
                FileOutputStream(f).use { it.write(s.toByteArray(Charsets.UTF_8)) }
            } catch (_: Exception) {
            }
        }
    }
}

package bb.geo.dual.space.plus.falcon.os.app

import android.app.Application
import android.content.Context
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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * GEO-Space host Application.
 * Boots NewBlackbox / BlackBox, owns the crash log, and exposes engine state to the UI.
 */
class App : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        dir = File(base.filesDir, "geo").apply { mkdirs() }
        instance = this
        try {
            BlackBoxCore.get().doAttachBaseContext(base, object : ClientConfiguration() {
                override fun getHostPackageName(): String = base.packageName
            })
            engineAttached = true
            log("BlackBox attachBaseContext OK")
        } catch (t: Throwable) {
            engineAttached = false
            engineError = "attachBaseContext: ${t.message ?: t.javaClass.simpleName}"
            logThrowable("BlackBox attachBaseContext failed", t)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            logThrowable("Uncaught in ${thread.name}", throwable)
            defaultHandler?.uncaughtException(thread, throwable)
        }
        if (!engineAttached) {
            engineReady = false
            if (engineError == null) engineError = "Engine was not attached"
            return
        }
        try {
            BlackBoxCore.get().doCreate()
            engineReady = true
            engineError = null
            log("BlackBox doCreate OK — Falcon OS ready")
            try {
                Store.prepare(this)
            } catch (t: Throwable) {
                logThrowable("Store.prepare on engine create", t)
            }
        } catch (t: Throwable) {
            engineReady = false
            engineError = "doCreate: ${t.message ?: t.javaClass.simpleName}"
            logThrowable("BlackBox doCreate failed", t)
        }
    }

    companion object {
        @JvmField
        var instance: App? = null

        /** Set in attachBaseContext. Do NOT use lateinit + @JvmField together. */
        @JvmField
        var dir: File = File(".")

        @JvmField
        @Volatile
        var engineReady: Boolean = false

        @JvmField
        @Volatile
        var engineAttached: Boolean = false

        @JvmField
        @Volatile
        var engineError: String? = null

        private val writing = AtomicBoolean(false)
        private val main = Handler(Looper.getMainLooper())

        fun write(f: File, text: String) {
            try {
                f.parentFile?.mkdirs()
                f.writeText(text)
            } catch (t: Throwable) {
                logThrowable("write ${f.name}", t)
            }
        }

        fun read(f: File): String = try {
            if (f.isFile) f.readText() else ""
        } catch (_: Throwable) {
            ""
        }

        fun log(msg: String) {
            appendLog("I", msg)
        }

        fun logThrowable(msg: String, t: Throwable) {
            val sw = StringWriter()
            t.printStackTrace(PrintWriter(sw))
            appendLog("E", "$msg\n$sw")
        }

        private fun appendLog(level: String, msg: String) {
            if (dir.path == "." || !dir.exists()) return
            if (!writing.compareAndSet(false, true)) {
                main.post {
                    if (writing.compareAndSet(false, true)) {
                        try {
                            writeLogLine(level, msg)
                        } finally {
                            writing.set(false)
                        }
                    }
                }
                return
            }
            try {
                writeLogLine(level, msg)
            } finally {
                writing.set(false)
            }
        }

        private fun writeLogLine(level: String, msg: String) {
            try {
                val f = File(dir, "log.txt")
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                f.appendText("[$ts][$level] $msg\n")
                if (f.length() > 1_500_000) {
                    val keep = f.readText().takeLast(800_000)
                    f.writeText(keep)
                }
            } catch (_: Throwable) {
            }
        }
    }
}

package bb.geo.dual.space.plus.falcon.os.app

import android.app.Activity
import android.app.Application
import android.content.Context
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback
import top.niunaijun.blackbox.app.configuration.ClientConfiguration
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Date

class App : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        dir = base.filesDir.apply { mkdirs() }
        try {
            BlackBoxCore.get().doAttachBaseContext(base, object : ClientConfiguration() {
                override fun getHostPackageName(): String =
                    "bb.geo.dual.space.plus.falcon.os.app"

                override fun getLogSenderChatId(): String = ""
            })
            BlackBoxCore.get().addAppLifecycleCallback(object : AppLifecycleCallback() {
                override fun onActivityResumed(activity: Activity) {
                    val pkg = BlackBoxCore.getAppPackageName() ?: return
                    GameTools.attach(activity, pkg)
                }
            })
        } catch (t: Throwable) {
            log("engine attach: $t")
        }
    }

    override fun onCreate() {
        super.onCreate()
        try {
            BlackBoxCore.get().doCreate()
        } catch (t: Throwable) {
            log("engine create: $t")
        }
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            log("CRASH $e")
            old?.uncaughtException(thread, e)
        }
    }

    companion object {
        @JvmField
        var dir: File = File(".")

        @JvmStatic
        @Synchronized
        fun log(m: String) {
            val f = File(dir, "log.txt")
            val lines = read(f).split("\n").filter { it.isNotEmpty() }.toMutableList()
            lines.add("${Date()} | ${m.replace('\n', ' ')}")
            while (lines.size > 30) lines.removeAt(0)
            write(f, lines.joinToString("\n"))
        }

        @JvmStatic
        fun read(f: File): String = try {
            String(bytes(f), Charsets.UTF_8)
        } catch (_: Throwable) {
            ""
        }

        @JvmStatic
        fun bytes(f: File): ByteArray = RandomAccessFile(f, "r").use { r ->
            ByteArray(r.length().toInt()).also { r.readFully(it) }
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

package bb.geo.dual.space.plus.falcon.os.app

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Process
import android.system.Os
import android.system.OsConstants
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.env.BEnvironment
import top.niunaijun.blackbox.entity.pm.InstallResult
import java.io.File
import java.io.IOException

data class VApp(val info: ApplicationInfo, val userId: Int) {
    val pkg: String get() = info.packageName
    val key: String get() = "${info.packageName}#$userId"
}

data class Proc(val pid: Int, val name: String, val ramKb: Long, val ticks: Long)

/** Per-app data, storage, CPU / RAM and repair helpers. */
object AppTools {
    /** Single Falcon OS space only (multi-space removed). */
    const val SPACES = 1

    @Volatile private var listCache: List<VApp>? = null
    @Volatile private var listCacheAt = 0L

    fun invalidateList() { listCache = null }

    fun list(): List<VApp> {
        if (!App.engineReady) return emptyList()
        val now = System.currentTimeMillis()
        listCache?.let { if (now - listCacheAt < 1500) return it }
        val out = ArrayList<VApp>()
        for (u in 0 until SPACES) {
            try {
                BlackBoxCore.get().getInstalledApplications(0, u)?.forEach { out.add(VApp(it, u)) }
            } catch (t: Throwable) {
                App.logThrowable("List virtual apps failed (space ${u + 1})", t)
            }
        }
        listCache = out
        listCacheAt = now
        return out
    }

    fun sizeOf(f: File?): Long {
        if (f == null || !f.exists()) return 0
        if (f.isFile) return f.length()
        var n = 0L
        f.listFiles()?.forEach { x ->
            try {
                if (x.canonicalPath == File(f.canonicalFile, x.name).path) n += sizeOf(x)
            } catch (_: Exception) {
            }
        }
        return n
    }

    fun totalUsed(c: Context): Long =
        sizeOf(File(c.applicationInfo.dataDir)) + sizeOf(c.getExternalFilesDir("blackbox"))

    fun codeSize(a: VApp): Long = sizeOf(BEnvironment.getAppDir(a.pkg))

    fun dataSize(a: VApp): Long =
        sizeOf(BEnvironment.getDataDir(a.pkg, a.userId)) + sizeOf(BEnvironment.getDeDataDir(a.pkg, a.userId))

    fun externalSize(a: VApp): Long =
        sizeOf(BEnvironment.getExternalDataDir(a.pkg, a.userId)) + sizeOf(BEnvironment.getExternalObbDir(a.pkg, a.userId))

    /** Virtual processes run under our UID and are named after the cloned package. */
    fun processes(): List<Proc> {
        val out = ArrayList<Proc>()
        File("/proc").listFiles()?.forEach { d ->
            val pid = d.name.toIntOrNull() ?: return@forEach
            try {
                if (Os.stat(d.path).st_uid != Process.myUid()) return@forEach
                val name = File(d, "cmdline").readText().substringBefore('\u0000').trim()
                val stat = File(d, "stat").readText().substringAfterLast(')').trim().split(" ")
                val ram = File(d, "status").readLines().firstOrNull { it.startsWith("VmRSS") }
                    ?.filter { it.isDigit() }?.toLongOrNull() ?: 0L
                out.add(Proc(pid, name, ram, stat[11].toLong() + stat[12].toLong()))
            } catch (_: Exception) {
            }
        }
        return out
    }

    private fun matches(p: Proc, pkg: String) = p.name == pkg || p.name.startsWith("$pkg:")

    /** Returns "CPU x% • RAM y MB" sampled over half a second. Call off the main thread. */
    fun usage(pkg: String): String {
        val before = processes().filter { matches(it, pkg) }
        if (before.isEmpty()) return "Not running"
        Thread.sleep(500)
        val after = processes().filter { matches(it, pkg) }
        val delta = after.sumOf { a -> a.ticks - (before.firstOrNull { it.pid == a.pid }?.ticks ?: a.ticks) }
        val hz = Os.sysconf(OsConstants._SC_CLK_TCK).coerceAtLeast(1)
        val cpu = delta * 100.0 / hz / 0.5 / Runtime.getRuntime().availableProcessors()
        return "CPU ${"%.1f".format(cpu)}% • RAM ${after.sumOf { it.ramKb } / 1024} MB"
    }

    /** Engine stop first, then end any clone process that is still alive. Returns how many were still alive. */
    fun killAll(c: Context): Int {
        val apps = list()
        for (a in apps) try {
            BlackBoxCore.get().stopPackage(a.pkg, a.userId)
        } catch (t: Throwable) {
            App.logThrowable("Stop failed: ${a.pkg}", t)
        }
        Thread.sleep(300)
        val slot = Regex(Regex.escape(c.packageName) + ":p\\d+")
        val left = processes().filter { p ->
            p.pid != Process.myPid() && (slot.matches(p.name) || apps.any { matches(p, it.pkg) })
        }
        left.forEach { Process.killProcess(it.pid) }
        return left.size
    }

    fun clearAllCache(c: Context) {
        killAll(c)
        list().forEach { clearCache(it) }
    }

    /** Erases logins and saved data of every clone. Returns the names that failed. */
    fun clearAllData(c: Context): List<String> {
        killAll(c)
        return list().mapNotNull { a ->
            try {
                BlackBoxCore.get().clearPackage(a.pkg, a.userId)
                null
            } catch (t: Throwable) {
                App.logThrowable("Clear data failed: ${a.pkg}", t)
                a.pkg
            }
        }
    }

    /** Call off the main thread. */
    fun status(c: Context): String {
        val apps = list()
        val procs = processes()
        val running = apps.map { it.pkg }.distinct().filter { pkg -> procs.any { matches(it, pkg) } }
        // v3.36: auto-detect the running/launched app + correct live line.
        val det = StatusMetrics.resolveApp()
        val live = try {
            val (snap, _) = StatusMetrics.snapshot(c, 0, det.pkg, det.label, det.uid, -1L, -1L)
            StatusMetrics.allStatusLine(snap)
        } catch (_: Throwable) { "live status n/a" }
        return "Engine: ${if (App.engineReady) "ready" else "not ready"}\n" +
            "Detected app: ${det.label} (${det.pkg})${if (det.running) " • running" else " • not running"}\n" +
            "Live: $live\n" +
            "Cloned apps: ${apps.size}\nRunning: ${running.size}\n" +
            "RAM: ${deviceRam(c)}\nStorage used: ${totalUsed(c) / 1048576} MB"
    }

    fun deviceRam(c: Context): String {
        val m = ActivityManager.MemoryInfo()
        (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(m)
        return "${m.availMem / 1048576} / ${m.totalMem / 1048576} MB free"
    }

    /** Clone an app that already lives in the virtual space into another space. */
    fun cloneToSpace(c: Context, a: VApp, target: Int): InstallResult {
        try {
            c.packageManager.getPackageInfo(a.pkg, 0)
            return BlackBoxCore.get().installPackageAsUser(a.pkg, target)
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
        }
        // Imported app: the engine clears its code folder on reinstall, so copy first.
        val tmp = File(c.cacheDir, "space_${System.nanoTime()}").apply { mkdirs() }
        try {
            val apks = BEnvironment.getAppDir(a.pkg).listFiles()?.filter { it.isFile && it.name.endsWith(".apk") }
            if (apks.isNullOrEmpty()) throw IOException("Original APK files not found. Import the app again.")
            apks.forEach { it.copyTo(File(tmp, it.name)) }
            return BlackBoxCore.get().installPackageAsUser(File(tmp, "base.apk"), target)
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun cacheDirs(a: VApp) =
        listOf(BEnvironment.getDataDir(a.pkg, a.userId), BEnvironment.getExternalDataDir(a.pkg, a.userId))
            .flatMap { listOf(File(it, "cache"), File(it, "code_cache")) }

    fun cacheSize(a: VApp): Long = cacheDirs(a).sumOf { sizeOf(it) }

    /** Stops the clone and removes cache files only; logins and data stay. */
    fun clearCache(a: VApp) {
        try {
            BlackBoxCore.get().stopPackage(a.pkg, a.userId)
            cacheDirs(a).forEach { d -> d.listFiles()?.forEach { it.deleteRecursively() } }
            repairIfStale(a)
        } catch (t: Throwable) {
            App.logThrowable("Clear cache failed: ${a.pkg}", t)
        }
    }

    /** A host-app update moves its APK; refresh the clone (app data is kept). */
    fun repairIfStale(a: VApp) {
        val source = a.info.sourceDir ?: return
        if (File(source).exists()) return
        App.log("Clone source moved, refreshing: ${a.pkg}")
        val r = BlackBoxCore.get().installPackageAsUser(a.pkg, a.userId)
        if (!r.success) App.log("Clone refresh failed: ${r.msg}")
    }
}

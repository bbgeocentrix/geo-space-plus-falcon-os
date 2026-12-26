package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import top.niunaijun.blackbox.entity.pm.InstallResult
import java.io.File
import java.util.Collections

/**
 * Auto-import packages dropped into GEO-Space folders:
 *   Apps/APK  Apps/APKS  Apps/XAPK  Apps/APKM  Apps/IPA  Apps/EXE  Apps/ISO
 *   Imports/
 *
 * On success: Falcon OS notification + Toast.
 * Processed files are moved to GEO-Space/Downloads/Imported/ to avoid re-import.
 */
object AutoImport {
    private val EXTS = setOf("apk", "apks", "xapk", "apkm", "ipa", "exe", "iso")
    private val SCAN = arrayOf(
        "Imports",
        "Apps/APK", "Apps/APKS", "Apps/XAPK", "Apps/APKM",
        "Apps/IPA", "Apps/EXE", "Apps/ISO"
    )
    @Volatile private var running = false
    private val addonStaged = Collections.synchronizedSet(HashSet<String>())
    private val stagedLock = Object()

    /** v3.39: names of EXE/ISO/IPA files already staged (persisted marker). */
    private fun stagedNames(c: Context): Set<String> {
        val out = HashSet<String>()
        try {
            val marker = File(Store.dir(c, "Downloads/Imported"), ".addon-staged.txt")
            if (marker.exists()) marker.readLines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { out.add(it) }
        } catch (_: Throwable) {}
        synchronized(addonStaged) { out.addAll(addonStaged) }
        return out
    }

    private fun markStaged(c: Context, name: String, targetSub: String) {
        synchronized(stagedLock) {
            try {
                val marker = File(Store.dir(c, "Downloads/Imported"), ".addon-staged.txt")
                val cur = if (marker.exists()) marker.readText() else ""
                val line = "$targetSub/$name"
                if (!cur.contains(line)) marker.appendText(line + "\n")
            } catch (_: Throwable) {}
        }
    }

    fun scan(c: Context, userId: Int = 0, toast: Boolean = true) {
        if (!App.engineReady || running) return
        running = true
        Thread {
            try {
                Store.prepare(c)
                val done = Store.dir(c, "Downloads/Imported")
                val found = mutableListOf<File>()
                val already = stagedNames(c)
                for (sub in SCAN) {
                    val d = Store.dir(c, sub)
                    d.listFiles()?.filter {
                        it.isFile && it.extension.lowercase() in EXTS && it.length() > 1024 &&
                            !(it.extension.lowercase() in setOf("exe", "iso", "ipa") &&
                                ("$sub/${it.name}" in already || it.name in already))
                    }?.forEach { found.add(it) }
                }
                if (found.isEmpty()) return@Thread
                var addonCount = 0
                val room = 64L * 1024 * 1024 * 1024 // large soft limit for auto path
                for (f in found) {
                    val name = f.name
                    val ext = f.extension.lowercase()
                    try {
                        when (ext) {
                            "apk", "apks", "xapk", "apkm" -> {
                                // v3.35: know BEFORE install whether this package
                                // is already cloned, so the toast can say Updated.
                                val wasCloned = try {
                                    AppTools.list().any { it.pkg == peekPackage(c, f) }
                                } catch (_: Throwable) { false }
                                val result: InstallResult = Importer.install(c, Uri.fromFile(f), userId, room)
                                if (result.success) {
                                    // OBB already handled inside Importer → GEO-Space + engine sync
                                    try { Store.syncObbToEngine(c, result.packageName ?: "", userId) } catch (_: Throwable) {}
                                    val label = result.packageName ?: name
                                    ui(c, toast) {
                                        FalconTheme.toast(c, if (wasCloned) "✓ Updated: $label" else "✓ $name → Falcon OS", true)
                                    }
                                    try { Notify.show(c, if (wasCloned) "Clone updated" else "Clone imported", "$label is in Falcon OS") } catch (_: Throwable) {}
                                    moveDone(f, done)
                                } else {
                                    ui(c, toast) {
                                        FalconTheme.toast(c, "✗ $name: ${result.msg ?: "fail"}", true)
                                    }
                                }
                            }
                            "ipa", "exe", "iso" -> {
                                // v3.39 FIX (repeated toasts + add-on loop): EXE/ISO/IPA
                                // files STAY in their Apps folder and are marked done
                                // by NAME in a marker file, so later scans skip them.
                                // They are NOT auto-launched here (that re-opened the
                                // add-on on every scan/home visit). Open them from
                                // Menu -> Add-on modules -> Imported files, or tap
                                // the file in the GEO-Space folder.
                                val targetSub = when (ext) {
                                    "ipa" -> "Apps/IPA"
                                    "exe" -> "Apps/EXE"
                                    else -> "Apps/ISO"
                                }
                                val dest = File(Store.dir(c, targetSub), name)
                                if (f.absolutePath != dest.absolutePath) {
                                    if (!dest.exists()) f.copyTo(dest, overwrite = false)
                                    try { f.delete() } catch (_: Throwable) {}
                                }
                                markStaged(c, name, targetSub)
                                addonStaged.add(name)
                                addonCount++
                            }
                        }
                    } catch (t: Throwable) {
                        App.logThrowable("AutoImport $name", t)
                        ui(c, toast) {
                            FalconTheme.toast(c, "✗ $name: ${t.message ?: "error"}", true)
                        }
                    }
                }
                if (addonCount > 0) {
                    ui(c, toast) {
                        FalconTheme.toast(c, "✓ $addonCount file(s) ready in GEO-Space/Apps (EXE/ISO/IPA) — Menu → Add-on modules → Imported files", true)
                    }
                }
            } finally {
                running = false
            }
        }.start()
    }

    private fun moveDone(f: File, done: File) {
        try {
            val dest = File(done, f.name)
            if (dest.exists()) dest.delete()
            if (!f.renameTo(dest)) {
                f.copyTo(dest, overwrite = true)
                f.delete()
            }
        } catch (_: Throwable) {}
    }

    /** v3.35: read the package name of a plain .apk without installing.
     *  Bundle files (.apks/.xapk/.apkm) return null — their InstallResult
     *  still drives the toast, and the engine update path keeps user data. */
    private fun peekPackage(c: Context, f: File): String? {
        return try {
            if (!f.name.endsWith(".apk", ignoreCase = true)) return null
            val info = c.packageManager.getPackageArchiveInfo(f.absolutePath, 0) ?: return null
            info.packageName
        } catch (_: Throwable) { null }
    }

    private fun ui(c: Context, toast: Boolean, block: () -> Unit) {
        if (!toast) return
        Handler(Looper.getMainLooper()).post {
            try { block() } catch (_: Throwable) {}
        }
    }
}

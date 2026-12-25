package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import top.niunaijun.blackbox.entity.pm.InstallResult
import java.io.File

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

    fun scan(c: Context, userId: Int = 0, toast: Boolean = true) {
        if (!App.engineReady || running) return
        running = true
        Thread {
            try {
                Store.prepare(c)
                val done = Store.dir(c, "Downloads/Imported")
                val found = mutableListOf<File>()
                for (sub in SCAN) {
                    val d = Store.dir(c, sub)
                    d.listFiles()?.filter {
                        it.isFile && it.extension.lowercase() in EXTS && it.length() > 1024
                    }?.forEach { found.add(it) }
                }
                if (found.isEmpty()) return@Thread
                val room = 64L * 1024 * 1024 * 1024 // large soft limit for auto path
                for (f in found) {
                    val name = f.name
                    val ext = f.extension.lowercase()
                    try {
                        when (ext) {
                            "apk", "apks", "xapk", "apkm" -> {
                                val result: InstallResult = Importer.install(c, Uri.fromFile(f), userId, room)
                                if (result.success) {
                                    // OBB already handled inside Importer → GEO-Space + engine sync
                                    try { Store.syncObbToEngine(c, result.packageName ?: "", userId) } catch (_: Throwable) {}
                                    ui(c, toast) {
                                        Toast.makeText(c, "✓ $name → Falcon OS", Toast.LENGTH_LONG).show()
                                    }
                                    moveDone(f, done)
                                } else {
                                    ui(c, toast) {
                                        Toast.makeText(c, "✗ $name: ${result.msg ?: "fail"}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                            "ipa", "exe", "iso" -> {
                                // Staged for engine modules (Winlator / Vectras) — copy to correct Apps folder
                                val targetSub = when (ext) {
                                    "ipa" -> "Apps/IPA"
                                    "exe" -> "Apps/EXE"
                                    else -> "Apps/ISO"
                                }
                                val dest = File(Store.dir(c, targetSub), name)
                                if (!dest.exists()) f.copyTo(dest, overwrite = false)
                                ui(c, toast) {
                                    Toast.makeText(
                                        c,
                                        "✓ $name staged in GEO-Space/$targetSub (engine module)",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                if (f.absolutePath != dest.absolutePath) moveDone(f, done)
                            }
                        }
                    } catch (t: Throwable) {
                        App.logThrowable("AutoImport $name", t)
                        ui(c, toast) {
                            Toast.makeText(c, "✗ $name: ${t.message ?: "error"}", Toast.LENGTH_LONG).show()
                        }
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

    private fun ui(c: Context, toast: Boolean, block: () -> Unit) {
        if (!toast) return
        Handler(Looper.getMainLooper()).post {
            try { block() } catch (_: Throwable) {}
        }
    }
}

package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File
import top.niunaijun.blackbox.core.env.BEnvironment

/**
 * GEO-Space primary folder structure (v3.20.0 — full layout).
 *
 * ONLY location for Falcon OS / cloned data:
 *   /storage/emulated/0/GEO-Space/
 *
 * Do NOT use primary device Android/data or Android/obb for Falcon OS data.
 *
 * Layout:
 *   GEO-Space/
 *     Android/data/          – cloned app data
 *     Android/obb/           – OBB game files  ← canonical OBB path
 *       <package.name>/
 *     Apps/
 *       APK/  APKS/  XAPK/  APKM/  IPA/  EXE/  ISO/
 *     Downloads/
 *     Shared/                – share primary ↔ Falcon OS (lockable)
 *     Private/               – private encrypted storage (lockable)
 *     Hides/                 – hidden apps metadata
 *     Imports/ Screenshots/ Recordings/ Logs/ Icons/
 */
object Store {
    private val SUB = arrayOf(
        "Imports", "Screenshots", "Recordings", "Logs", "Icons", "Downloads",
        "Android/data", "Android/obb",
        "Apps/APK", "Apps/APKS", "Apps/XAPK", "Apps/APKM", "Apps/IPA", "Apps/EXE", "Apps/ISO",
        "Shared", "Private", "Hides"
    )

    fun root(c: Context): File {
        val public = File(Environment.getExternalStorageDirectory(), "GEO-Space")
        val allowed = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true
        if (allowed && (public.isDirectory || public.mkdirs()) && public.canWrite()) return public
        return File(c.getExternalFilesDir(null) ?: c.filesDir, "GEO-Space").apply { mkdirs() }
    }

    fun internalRoot(c: Context): File =
        File(c.filesDir, "GEO-Space").apply { mkdirs() }

    fun dir(c: Context, name: String): File = File(root(c), name).apply { mkdirs() }

    /** Canonical OBB root: GEO-Space/Android/obb/ */
    fun obbRoot(c: Context): File = dir(c, "Android/obb")

    /** Per-package OBB folder: GEO-Space/Android/obb/<package>/ */
    fun obbDir(c: Context, packageName: String): File =
        File(obbRoot(c), packageName).apply { mkdirs() }

    fun dataRoot(c: Context): File = dir(c, "Android/data")
    fun shared(c: Context): File = dir(c, "Shared")
    fun privateStorage(c: Context): File = dir(c, "Private")
    fun hides(c: Context): File = dir(c, "Hides")

    fun prepare(c: Context) {
        // Migrate legacy OBB → Android/obb
        val old = File(root(c), "OBB")
        val obb = File(root(c), "Android/obb")
        if (old.isDirectory && !obb.exists()) {
            obb.parentFile?.mkdirs()
            old.renameTo(obb)
        }
        // Also migrate any loose .obb files sitting directly under GEO-Space/
        try {
            root(c).listFiles()?.filter { it.isFile && it.name.endsWith(".obb", true) }?.forEach { f ->
                val dest = File(obb, f.name)
                if (!dest.exists()) f.renameTo(dest)
            }
        } catch (_: Throwable) {}
        SUB.forEach { dir(c, it) }
        val internal = internalRoot(c)
        SUB.forEach { File(internal, it).mkdirs() }
    }

    fun ensureFolders(c: Context) = prepare(c)

    /**
     * Copy OBB files from GEO-Space/Android/obb/<pkg>/ into the BlackBox engine
     * external OBB dir so the cloned app can read them at runtime.
     * Source of truth is always GEO-Space.
     */
    fun syncObbToEngine(c: Context, packageName: String, userId: Int) {
        try {
            val geo = obbDir(c, packageName)
            val files = geo.listFiles()?.filter { it.isFile && it.name.endsWith(".obb", true) }.orEmpty()
            if (files.isEmpty()) return
            val engine = BEnvironment.getExternalObbDir(packageName, userId).apply { mkdirs() }
            for (f in files) {
                val dest = File(engine, f.name)
                if (!dest.exists() || dest.length() != f.length()) {
                    f.copyTo(dest, overwrite = true)
                }
            }
            App.log("OBB sync engine ← GEO-Space/Android/obb/$packageName (${files.size})")
        } catch (t: Throwable) {
            App.logThrowable("syncObbToEngine $packageName", t)
        }
    }

    /** Sync all package OBB folders under GEO-Space/Android/obb/ into the engine. */
    fun syncAllObbToEngine(c: Context, userId: Int = 0) {
        try {
            obbRoot(c).listFiles()?.filter { it.isDirectory }?.forEach { d ->
                syncObbToEngine(c, d.name, userId)
            }
        } catch (t: Throwable) {
            App.logThrowable("syncAllObbToEngine", t)
        }
    }
}

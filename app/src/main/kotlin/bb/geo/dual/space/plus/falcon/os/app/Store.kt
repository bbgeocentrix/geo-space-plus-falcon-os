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
 *     Android/media/         – cloned app media (v3.34)
 *     Apps/
 *       APK/  APKS/  XAPK/  APKM/  IPA/  EXE/  ISO/
 *     Downloads/ + Download/ (v3.34 alias, same folder content mirrored)
 *     Shared/                – share primary ↔ Falcon OS (lockable)
 *     Private/               – private encrypted storage (lockable)
 *     Hides/                 – hidden apps metadata
 *     Imports/ Screenshots/ Recordings/ Logs/ Icons/
 */
object Store {
    private val SUB = arrayOf(
        "Imports", "Screenshots", "Recordings", "Logs", "Icons", "Downloads", "Download",
        "Android/data", "Android/obb", "Android/media",
        "Apps/APK", "Apps/APKS", "Apps/XAPK", "Apps/APKM", "Apps/IPA", "Apps/EXE", "Apps/ISO",
        "Shared", "Private", "Hides",
        "Downloads/Imported", "Cache", "Modules"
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
    /** Canonical media root: GEO-Space/Android/media/ (v3.34). */
    fun mediaRoot(c: Context): File = dir(c, "Android/media")
    fun mediaDir(c: Context, packageName: String): File =
        File(mediaRoot(c), packageName).apply { mkdirs() }
    /** GEO-Space/Downloads (primary, kept for compatibility). */
    fun downloadsDir(c: Context): File = dir(c, "Downloads")
    /** GEO-Space/Download (v3.34 clone download folder name). */
    fun downloadDir(c: Context): File = dir(c, "Download")
    fun shared(c: Context): File = dir(c, "Shared")
    fun privateStorage(c: Context): File = dir(c, "Private")
    fun hides(c: Context): File = dir(c, "Hides")

    /** Folder for an import type: APK/APKS/XAPK/APKM/IPA/EXE/ISO (Apps/<TYPE>/). */
    fun appsDir(c: Context, type: String): File =
        dir(c, "Apps/" + type.uppercase().trim('/'))

    /** GEO-Space/Modules/<name>/ — add-on engine staging (Winlator, Vectras…). */
    fun moduleDir(c: Context, name: String): File =
        dir(c, "Modules/" + name.replace(Regex("[^A-Za-z0-9._-]"), "_"))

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
        // v3.34: keep Downloads/ and Download/ mirrored (both names used).
        try {
            val a = dir(c, "Downloads"); val b = dir(c, "Download")
            a.listFiles()?.forEach { f ->
                val t = File(b, f.name)
                if (!t.exists()) { try { f.copyTo(t) } catch (_: Throwable) {} }
            }
            b.listFiles()?.forEach { f ->
                val t = File(a, f.name)
                if (!t.exists()) { try { f.copyTo(t) } catch (_: Throwable) {} }
            }
        } catch (_: Throwable) {}
        val internal = internalRoot(c)
        SUB.forEach { File(internal, it).mkdirs() }
    }

    fun ensureFolders(c: Context) = prepare(c)

    /**
     * Copy OBB files from GEO-Space/Android/obb/<pkg>/ into the Falcon OS engine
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

    // ---- v3.34 clone file lifecycle (remove dialog) -----------------------
    private fun cloneFileDirs(c: Context, pkg: String): List<File> = listOf(
        File(dataRoot(c), pkg),
        File(obbRoot(c), pkg),
        File(mediaRoot(c), pkg)
    )

    /** Folder holding preserved files of removed clones: Hides/Removed/. */
    fun removedArchive(c: Context): File = File(hides(c), "Removed").apply { mkdirs() }

    fun hasPreservedFiles(c: Context, pkg: String): Boolean = try {
        removedArchive(c).listFiles()?.any { it.isDirectory && it.name.startsWith(pkg) } == true
    } catch (_: Throwable) { false }

    /** v3.37: short "data X MB · obb Y MB · media Z MB" for the remove dialog. */
    private fun sizeOf(f: File?): Long {
        if (f == null || !f.exists()) return 0
        if (f.isFile) return f.length()
        var n = 0L
        f.listFiles()?.forEach { x ->
            try {
                if (x.canonicalPath == File(f.canonicalFile, x.name).path) n += sizeOf(x)
            } catch (_: Throwable) {}
        }
        return n
    }

    fun cloneFilesInfo(c: Context, pkg: String): String {
        return try {
            val kinds = listOf("data", "obb", "media")
            val parts = cloneFileDirs(c, pkg).mapIndexedNotNull { i, d ->
                if (d.exists()) {
                    val mb = sizeOf(d) / (1024.0 * 1024.0)
                    "${kinds[i]} ${"%.1f".format(mb)} MB"
                } else null
            }
            parts.joinToString(" · ")
        } catch (_: Throwable) { "" }
    }

    /**
     * Move a clone's GEO-Space files (Android/data|obb|media/<pkg>) into
     * Hides/Removed/<pkg>_<timestamp>/ so a later re-clone can restore them.
     * Returns the archive folder, or null if there was nothing to save.
     */
    fun archiveCloneFiles(c: Context, pkg: String): File? {
        return try {
            val stamp = System.currentTimeMillis()
            val dest = File(removedArchive(c), "${pkg}_$stamp").apply { mkdirs() }
            var moved = false
            val kinds = listOf("data", "obb", "media")
            cloneFileDirs(c, pkg).forEachIndexed { i, src ->
                if (src.exists()) {
                    val dst = File(dest, kinds[i])
                    val ok = try { src.renameTo(dst) } catch (_: Throwable) { false }
                    if (ok) moved = true else {
                        try { src.copyRecursively(dst, overwrite = true); src.deleteRecursively(); moved = true } catch (_: Throwable) {}
                    }
                }
            }
            if (moved) {
                App.write(File(dest, "INFO.txt"), "Preserved clone files for $pkg\nSaved: $stamp\nRestore: clone this app again in Falcon OS.")
                App.log("Clone files preserved: $pkg -> ${dest.path}")
                dest
            } else {
                dest.deleteRecursively()
                null
            }
        } catch (t: Throwable) {
            App.logThrowable("archiveCloneFiles $pkg", t)
            null
        }
    }

    /**
     * Restore preserved files for [pkg] into GEO-Space Android folders and
     * sync OBB into the engine. Returns true if anything was restored.
     * Call off the main thread.
     */
    fun restorePreservedFiles(c: Context, pkg: String, userId: Int = 0): Boolean {
        return try {
            val archives = removedArchive(c).listFiles()
                ?.filter { it.isDirectory && it.name.startsWith(pkg) }
                ?.sortedByDescending { it.name }.orEmpty()
            if (archives.isEmpty()) return false
            val src0 = archives.first()
            val kinds = listOf("data", "obb", "media")
            val roots = listOf(dataRoot(c), obbRoot(c), mediaRoot(c))
            var restored = false
            kinds.forEachIndexed { i, kind ->
                val src = File(src0, kind)
                if (src.isDirectory) {
                    val dst = File(roots[i], pkg)
                    dst.mkdirs()
                    // Merge: never overwrite newer files with older ones blindly;
                    // preserved copy wins only where the live folder is empty/missing.
                    val liveEmpty = dst.listFiles().isNullOrEmpty()
                    if (liveEmpty) {
                        val ok = try { src.renameTo(dst) } catch (_: Throwable) { false }
                        if (!ok) { try { src.copyRecursively(dst, overwrite = false) } catch (_: Throwable) {} }
                        restored = true
                    } else {
                        // Fill gaps only (keep current clone data intact).
                        try { src.copyRecursively(dst, overwrite = false); restored = true } catch (_: Throwable) {}
                    }
                }
            }
            if (restored) {
                try { syncObbToEngine(c, pkg, userId) } catch (_: Throwable) {}
                App.log("Preserved files restored for $pkg from ${src0.name}")
            }
            restored
        } catch (t: Throwable) {
            App.logThrowable("restorePreservedFiles $pkg", t)
            false
        }
    }

    /** Delete a clone's GEO-Space files (data/obb/media) and any preserved archive. */
    fun deleteCloneFiles(c: Context, pkg: String) {
        try {
            cloneFileDirs(c, pkg).forEach { it.deleteRecursively() }
            removedArchive(c).listFiles()?.filter { it.isDirectory && it.name.startsWith(pkg) }
                ?.forEach { it.deleteRecursively() }
            App.log("Clone files deleted: $pkg")
        } catch (t: Throwable) {
            App.logThrowable("deleteCloneFiles $pkg", t)
        }
    }

    /**
     * Sync a clone's external Download folder into GEO-Space/Download/ and
     * Downloads/, and seed an empty clone Download folder from GEO-Space.
     * Best-effort; public Download dir itself stays with the phone apps.
     */
    fun syncCloneDownloads(c: Context, pkg: String, userId: Int = 0) {
        try {
            val extFiles = try {
                BEnvironment.getExternalDataFilesDir(pkg, userId)
            } catch (_: Throwable) { null } ?: return
            val cloneDl = File(extFiles, "Download").apply { mkdirs() }
            val geoDl = downloadDir(c); val geoDls = downloadsDir(c)
            // GEO -> clone (seed missing files only).
            listOf(geoDl, geoDls).forEach { src ->
                src.listFiles()?.filter { it.isFile }?.forEach { f ->
                    val t = File(cloneDl, f.name)
                    if (!t.exists()) { try { f.copyTo(t) } catch (_: Throwable) {} }
                }
            }
            // Clone -> GEO (collect what the clone downloaded).
            cloneDl.listFiles()?.filter { it.isFile }?.forEach { f ->
                listOf(geoDl, geoDls).forEach { dstDir ->
                    val t = File(dstDir, f.name)
                    if (!t.exists()) { try { f.copyTo(t) } catch (_: Throwable) {} }
                }
            }
        } catch (t: Throwable) {
            App.logThrowable("syncCloneDownloads $pkg", t)
        }
    }
}

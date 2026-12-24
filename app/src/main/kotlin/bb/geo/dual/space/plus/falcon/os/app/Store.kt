package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File

/**
 * GEO-Space folder on internal app storage and public external storage.
 * Created on first launch and whenever prepare/ensureFolders is called.
 */
object Store {
    private val SUB = arrayOf(
        "Imports", "Screenshots", "Recordings", "Logs", "Icons", "Downloads",
        "Android/data", "Android/obb", "Apps/APK", "Apps/APKS", "Apps/XAPK"
    )

    fun root(c: Context): File {
        val public = File(Environment.getExternalStorageDirectory(), "GEO-Space")
        val allowed = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true
        if (allowed && (public.isDirectory || public.mkdirs()) && public.canWrite()) return public
        return File(c.getExternalFilesDir(null) ?: c.filesDir, "GEO-Space").apply { mkdirs() }
    }

    /** Always also ensure an internal GEO-Space under filesDir for reliability. */
    fun internalRoot(c: Context): File =
        File(c.filesDir, "GEO-Space").apply { mkdirs() }

    fun dir(c: Context, name: String): File = File(root(c), name).apply { mkdirs() }

    fun prepare(c: Context) {
        // Move the old OBB folder to Android/obb when it is safe to do so.
        val old = File(root(c), "OBB")
        val obb = File(root(c), "Android/obb")
        if (old.isDirectory && !obb.exists()) {
            obb.parentFile?.mkdirs()
            old.renameTo(obb)
        }
        SUB.forEach { dir(c, it) }
        val internal = internalRoot(c)
        SUB.forEach { File(internal, it).mkdirs() }
    }

    /** Alias used from splash / first launch. */
    fun ensureFolders(c: Context) = prepare(c)
}

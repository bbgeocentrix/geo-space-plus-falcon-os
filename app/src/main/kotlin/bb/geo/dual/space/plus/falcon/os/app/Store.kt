package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File

/** GEO-Space folder: /GEO-Space when storage access is granted, else the app's external folder. */
object Store {
    private val SUB = arrayOf("Imports", "Screenshots", "Recordings", "Logs", "Icons")

    fun root(c: Context): File {
        val public = File(Environment.getExternalStorageDirectory(), "GEO-Space")
        val allowed = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true
        if (allowed && (public.isDirectory || public.mkdirs()) && public.canWrite()) return public
        return File(c.getExternalFilesDir(null) ?: c.filesDir, "GEO-Space").apply { mkdirs() }
    }

    fun dir(c: Context, name: String): File = File(root(c), name).apply { mkdirs() }

    fun prepare(c: Context) = SUB.forEach { dir(c, it) }
}

package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Share files between primary storage and Falcon OS (GEO-Space/Shared).
 */
object ShareBridge {

    fun sharedDir(c: Context): File = Store.shared(c)

    /** Copy a primary/content URI into GEO-Space/Shared. */
    fun importToShared(c: Context, uri: Uri, name: String? = null): File? {
        return try {
            val n = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "share_${System.currentTimeMillis()}"
            val dest = File(sharedDir(c), n)
            c.contentResolver.openInputStream(uri)?.use { inp ->
                FileOutputStream(dest).use { out -> inp.copyTo(out, 65536) }
            } ?: return null
            dest
        } catch (t: Throwable) {
            App.logThrowable("ShareBridge.import", t)
            null
        }
    }

    /** Copy a GEO-Space file out via system share sheet (primary apps). */
    fun shareOut(c: Context, file: File) {
        try {
            val uri = try {
                // Prefer FileProvider if configured; fallback file://
                Uri.fromFile(file)
            } catch (_: Throwable) {
                Uri.fromFile(file)
            }
            val i = Intent(Intent.ACTION_SEND).apply {
                type = c.contentResolver.getType(uri) ?: "*/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            c.startActivity(Intent.createChooser(i, "Share from Falcon OS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) {
            Toast.makeText(c, t.message ?: "Share failed", Toast.LENGTH_SHORT).show()
        }
    }

    /** Move between Shared and primary Downloads (best-effort). */
    fun exportToPrimaryDownloads(c: Context, file: File): File? {
        return try {
            val dl = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            if (!dl.exists()) dl.mkdirs()
            val dest = File(dl, file.name)
            FileInputStream(file).use { i -> FileOutputStream(dest).use { o -> i.copyTo(o) } }
            dest
        } catch (t: Throwable) {
            App.logThrowable("exportToPrimaryDownloads", t)
            null
        }
    }
}

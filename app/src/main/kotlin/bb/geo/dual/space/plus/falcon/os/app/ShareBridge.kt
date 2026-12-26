package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.content.Intent
import android.net.Uri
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
                androidx.core.content.FileProvider.getUriForFile(
                    c, "bb.geo.dual.space.plus.falcon.os.app.fileprovider", file)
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
            FalconTheme.toast(c, t.message ?: "Share failed")
        }
    }

    /** Copy a file into GEO-Space/Download/ + Downloads/ (clone download folder, v3.34). */
    fun exportToGeoDownloads(c: Context, file: File): File? {
        return try {
            Store.prepare(c)
            val dest = File(Store.downloadDir(c), file.name)
            FileInputStream(file).use { i -> FileOutputStream(dest).use { o -> i.copyTo(o, 65536) } }
            try { file.copyTo(File(Store.downloadsDir(c), file.name), overwrite = true) } catch (_: Throwable) {}
            dest
        } catch (t: Throwable) {
            App.logThrowable("exportToGeoDownloads", t)
            null
        }
    }

    /** Copy a primary/content URI into GEO-Space/Download/ (clone downloads). */
    fun importToDownloads(c: Context, uri: Uri, name: String? = null): File? {
        return try {
            val n = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "download_${System.currentTimeMillis()}"
            val dest = File(Store.downloadDir(c), n)
            c.contentResolver.openInputStream(uri)?.use { inp ->
                FileOutputStream(dest).use { out -> inp.copyTo(out, 65536) }
            } ?: return null
            try { dest.copyTo(File(Store.downloadsDir(c), n), overwrite = true) } catch (_: Throwable) {}
            dest
        } catch (t: Throwable) {
            App.logThrowable("ShareBridge.importToDownloads", t)
            null
        }
    }

    /** Move between Shared and primary Downloads (best-effort). */
    fun exportToPrimaryDownloads(c: Context, file: File): File? {
        return try {
            val dl = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            if (!dl.exists()) dl.mkdirs()
            val dest = File(dl, file.name)
            FileInputStream(file).use { i -> FileOutputStream(dest).use { o -> i.copyTo(o, 65536) } }
            dest
        } catch (t: Throwable) {
            App.logThrowable("exportToPrimaryDownloads", t)
            null
        }
    }
}

package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.content.SharedPreferences
import top.niunaijun.blackbox.BlackBoxCore

/** Launch modes of the bundled NewBlackbox engine. */
object Engines {

    /** Launch modes available for every cloned app (long-press → Engine / launch mode). */
    val MODES = arrayOf(
        "NewBlackbox: Standard",
        "NewBlackbox: Clean start (stop the app first)",
        "NewBlackbox: Refresh from phone, then start",
        "NewBlackbox: Force stop + clear cache, then start",
        "NewBlackbox: Cold start (stop all clones of this package)",
        "NewBlackbox: Low-RAM start (stop all other clones first)"
    )

    fun mode(sp: SharedPreferences, key: String) =
        sp.getInt("mode_$key", 0).coerceIn(0, MODES.lastIndex)

    /** Runs off the UI thread, before the app is launched. App data is kept unless mode clears cache. */
    fun prepare(c: Context, a: VApp, mode: Int) {
        when (mode) {
            1 -> BlackBoxCore.get().stopPackage(a.pkg, a.userId)
            2 -> {
                try {
                    c.packageManager.getPackageInfo(a.pkg, 0)
                    BlackBoxCore.get().stopPackage(a.pkg, a.userId)
                    val r = BlackBoxCore.get().installPackageAsUser(a.pkg, a.userId)
                    if (!r.success) App.log("Refresh failed for ${a.pkg}: ${r.msg}")
                } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                    App.log("${a.pkg} is not installed on the phone; starting the imported copy")
                }
            }
            3 -> {
                BlackBoxCore.get().stopPackage(a.pkg, a.userId)
                try {
                    AppTools.clearCache(a)
                } catch (t: Throwable) {
                    App.logThrowable("Pre-launch clear cache failed: ${a.pkg}", t)
                }
            }
            5 -> {
                AppTools.list().filter { it.key != a.key }.forEach {
                    try {
                        BlackBoxCore.get().stopPackage(it.pkg, it.userId)
                    } catch (t: Throwable) {
                        App.logThrowable("Low-RAM stop failed: ${it.pkg}", t)
                    }
                }
            }
            4 -> {
                for (u in 0 until AppTools.SPACES) {
                    try {
                        BlackBoxCore.get().stopPackage(a.pkg, u)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }
}

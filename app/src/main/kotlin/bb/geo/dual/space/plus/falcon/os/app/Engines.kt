package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.content.SharedPreferences
import top.niunaijun.blackbox.BlackBoxCore

/**
 * GEO-Space ships one virtual engine (NewBlackbox). Two app-virtualization engines cannot
 * hook the same process, so per-app choice is a launch mode on top of that engine.
 */
object Engines {
    val MODES = arrayOf(
        "NewBlackbox: Standard",
        "NewBlackbox: Clean start (stop the app first)",
        "NewBlackbox: Refresh from phone, then start"
    )

    fun mode(sp: SharedPreferences, key: String) = sp.getInt("mode_$key", 0).coerceIn(0, MODES.lastIndex)

    /** Runs off the UI thread, before the app is launched. App data is kept. */
    fun prepare(c: Context, a: VApp, mode: Int) {
        if (mode == 1) BlackBoxCore.get().stopPackage(a.pkg, a.userId)
        if (mode == 2) {
            try {
                c.packageManager.getPackageInfo(a.pkg, 0)
                BlackBoxCore.get().stopPackage(a.pkg, a.userId)
                val r = BlackBoxCore.get().installPackageAsUser(a.pkg, a.userId)
                if (!r.success) App.log("Refresh failed for ${a.pkg}: ${r.msg}")
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                App.log("${a.pkg} is not installed on the phone; starting the imported copy")
            }
        }
    }

    /** Status of every engine name on the requested list (work-profile ones removed). */
    val CATALOG = listOf(
        "ACTIVE (built in)" to "NewBlackbox / BlackBox, with its own virtual environment, PackageManager, " +
            "ActivityManager and Binder hooks, and process virtualization.",
        "NOT BUNDLED: other virtual or plugin engines" to "VirtualApp, VirtualXposed, VirtualCore, VAExposed, " +
            "DroidPlugin, RePlugin, Small, Atlas, DynamicAPK, PluginFramework. They conflict with the active " +
            "engine, are plugin frameworks, or are unmaintained.",
        "NOT BUNDLED: closed or generic engines" to "Parallel Space, Dual Space, MultiApp, Clone App, GBox, MetaCore.",
        "NOT BUNDLED: hook and injection tools" to "ART hook, Xposed, LSPosed, EdXposed, TaiChi, SandHook, Epic, " +
            "Frida, Substrate, Whale, Pine, YAHFA, Dexposed. They modify other apps' code and are not needed to clone.",
        "NOT POSSIBLE inside a normal app" to "VMOS, F1VM, virtual Android / emulator engines, QEMU, KVM. " +
            "They need a full system image or kernel / root access.",
        "REMOVED (work profile)" to "UserManager service, DevicePolicyManager, Cross-Profile Apps."
    )
}

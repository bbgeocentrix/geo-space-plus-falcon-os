package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.content.SharedPreferences
import top.niunaijun.blackbox.BlackBoxCore

/**
 * GEO-Space + Falcon OS virtualization layer.
 *
 * Only ONE app-virtualization engine can own a process at a time.
 * This build ships NewBlackbox (BlackBox fork) as the ACTIVE engine.
 * Other engines listed below are documented for multi-engine mode UI;
 * they cannot be loaded side-by-side without conflicting hooks.
 *
 * Per-app choice = launch MODE on top of the active NewBlackbox engine.
 * Work Profile is intentionally NOT used.
 */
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

    /**
     * Full engine catalog (requested list + research).
     * ACTIVE = bundled and used. Others are documented so the UI can show status.
     */
    val CATALOG = listOf(
        "ACTIVE — NewBlackbox" to
            "Primary engine (ALEX5402/NewBlackbox). Android 5.0–14+, ARM64 / ARMv7. " +
            "Own virtual PackageManager, ActivityManager, Binder hooks, process isolation. " +
            "No Work Profile. Used by CloneX-style Kotlin hosts.",
        "ACTIVE (compat) — BlackBox / Blacks-BlackBox" to
            "Original FBlackBox and Black00Z Android 14/15/16 fixes. Same family as NewBlackbox; " +
            "this build follows the NewBlackbox Bcore path at compile time.",
        "NOT BUNDLED — VirtualApp" to
            "asLody / ServenScorpion VirtualApp. Full multi-app container. Conflicts with BlackBox hooks " +
            "in the same process; would require a separate host binary.",
        "NOT BUNDLED — VirtualXposed" to
            "android-hacker VirtualXposed (VirtualApp + Xposed). Plugin + virtualization. " +
            "Cannot share process with NewBlackbox.",
        "NOT BUNDLED — Dual Space / MultiApp / GBox" to
            "Closed or commercial multi-instance engines. No open Bcore to embed; not used.",
        "NOT BUNDLED — Xposed / LSPosed / EdXposed / Dexposed" to
            "System-wide or zygote hook frameworks. Not app-virtualization engines; " +
            "require root or special install and are out of scope for a normal Play-free host APK.",
        "NOT BUNDLED — VAExposed" to
            "VirtualApp + Xposed variant. Same conflict class as VirtualXposed.",
        "NOT POSSIBLE in a normal app" to
            "Full system VMs (VMOS, QEMU, KVM). Need system image / kernel privileges."
    )

    val ENGINE_NAMES = listOf(
        "NewBlackbox (ACTIVE)",
        "BlackBox / Blacks-BlackBox (compat)",
        "VirtualApp",
        "VirtualXposed",
        "Dual Space Engine",
        "MultiApp Engine",
        "GBox Engine",
        "Xposed Framework",
        "LSPosed",
        "EdXposed",
        "Dexposed",
        "VAExposed"
    )

    fun catalogText(): String = buildString {
        appendLine("Falcon OS multi-engine status")
        appendLine("(Work Profile is never used.)")
        appendLine()
        for ((title, body) in CATALOG) {
            appendLine("• $title")
            appendLine("  $body")
            appendLine()
        }
        appendLine("Git references (research):")
        appendLine("  NewBlackbox  https://github.com/ALEX5402/NewBlackbox")
        appendLine("  BlackBox     https://github.com/FBlackBox/BlackBox")
        appendLine("  Blacks-BB    https://github.com/Black00Z/Blacks-BlackBox")
        appendLine("  CloneX       https://github.com/XyronixDev/clonex-android")
        appendLine("  VirtualApp   https://github.com/asLody/VirtualApp")
        appendLine("  VirtualXposed https://github.com/android-hacker/VirtualXposed")
    }
}

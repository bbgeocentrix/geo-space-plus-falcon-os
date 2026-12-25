package bb.geo.dual.space.plus.falcon.os.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import java.io.File

/**
 * Optional add-on engines / tools.
 * DualSpace-style = bundled BlackBox (already).
 * Winlator / Vectras / Shizuku are detected if installed and launched with GEO-Space files.
 */
object Modules {

    data class Addon(
        val id: String,
        val title: String,
        val packages: List<String>,
        val role: String,
        val folder: String
    )

    val ADDONS = listOf(
        Addon("blackbox", "NewBlackbox / DualSpace-style (built-in)", emptyList(), "apk_clone", "Apps"),
        Addon("winlator", "Winlator (EXE / Windows)", listOf("com.winlator", "com.winlator.cmod"), "exe", "Apps/EXE"),
        Addon("vectras", "Vectras VM / QEMU (ISO)", listOf("com.vectras.vm", "com.vectras.qemu"), "iso", "Apps/ISO"),
        Addon("shizuku", "Shizuku (wireless debug / elevated)", listOf("moe.shizuku.privileged.api", "moe.shizuku.manager"), "debug", "")
    )

    fun installed(c: Context, a: Addon): String? {
        for (p in a.packages) {
            try {
                c.packageManager.getPackageInfo(p, 0)
                return p
            } catch (_: PackageManager.NameNotFoundException) {}
        }
        return null
    }

    fun statusLines(c: Context): String = buildString {
        for (a in ADDONS) {
            val pkg = if (a.packages.isEmpty()) "built-in" else (installed(c, a) ?: "not installed")
            appendLine("• ${a.title}: $pkg")
        }
        appendLine()
        appendLine("Place files in GEO-Space/${ADDONS.find { it.id == "winlator" }?.folder} or Apps/ISO")
        appendLine("Shizuku: pair wireless debugging, then grant GEO-Space if prompted.")
    }

    fun openAddon(c: Context, id: String) {
        val a = ADDONS.find { it.id == id } ?: return
        when (id) {
            "blackbox" -> Toast.makeText(c, "Built-in engine is NewBlackbox (DualSpace-style)", Toast.LENGTH_LONG).show()
            "winlator", "vectras" -> {
                val pkg = installed(c, a)
                if (pkg == null) {
                    Toast.makeText(c, "${a.title} not installed. Install the APK add-on, then open again.", Toast.LENGTH_LONG).show()
                    // Open folder so user can drop files
                    try {
                        val dir = Store.dir(c, a.folder)
                        Toast.makeText(c, "Folder ready: ${dir.path}", Toast.LENGTH_LONG).show()
                    } catch (_: Throwable) {}
                } else {
                    try {
                        val launch = c.packageManager.getLaunchIntentForPackage(pkg)
                        if (launch != null) c.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        else Toast.makeText(c, "Cannot launch $pkg", Toast.LENGTH_SHORT).show()
                    } catch (t: Throwable) {
                        Toast.makeText(c, t.message ?: "Launch failed", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            "shizuku" -> {
                val pkg = installed(c, a)
                if (pkg == null) {
                    Toast.makeText(c, "Install Shizuku, enable wireless debugging, start Shizuku.", Toast.LENGTH_LONG).show()
                    try {
                        c.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: Throwable) {}
                } else {
                    try {
                        c.startActivity(c.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: Throwable) {
                        Toast.makeText(c, "Open Shizuku manually", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun wirelessDebug(c: Context) {
        try {
            c.startActivity(Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
            try {
                c.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) {}
        }
        Toast.makeText(c, "Enable Developer options → Wireless debugging. Pair Shizuku if installed.", Toast.LENGTH_LONG).show()
    }
}

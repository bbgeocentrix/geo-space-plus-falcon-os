package bb.geo.dual.space.plus.falcon.os.app

import android.app.Activity
import android.app.AppOpsManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.Settings

object Permissions {
    private fun allowed(a: Activity, p: String): Boolean = try {
        when (p.substringAfterLast('.')) {
            "SYSTEM_ALERT_WINDOW" -> Settings.canDrawOverlays(a)
            "MANAGE_EXTERNAL_STORAGE" -> Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
            "REQUEST_INSTALL_PACKAGES" -> Build.VERSION.SDK_INT < 26 || a.packageManager.canRequestPackageInstalls()
            "PACKAGE_USAGE_STATS" -> @Suppress("DEPRECATION") (a.getSystemService(AppOpsManager::class.java)
                .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), a.packageName) == AppOpsManager.MODE_ALLOWED)
            else -> a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        }
    } catch (_: Throwable) { false }

    private fun usedFor(n: String) = when {
        "CAMERA" in n -> "Camera in cloned apps"
        "AUDIO" in n -> "Microphone, sound and media in cloned apps and screen recording"
        "LOCATION" in n -> "Maps and location in cloned apps"
        "CONTACTS" in n || "ACCOUNTS" in n -> "Contacts and accounts in cloned apps"
        "CALL" in n || "PHONE" in n -> "Calls and phone state in cloned apps"
        "STORAGE" in n || "MEDIA" in n -> "Importing and sharing files"
        "OVERLAY" in n || "ALERT_WINDOW" in n -> "Float button and status overlay"
        "BLUETOOTH" in n || "NFC" in n || "WIFI" in n || "NETWORK" in n || "INTERNET" in n -> "Network and device connections"
        else -> "Declared for cloned-app compatibility"
    }

    fun show(a: Activity) {
        val pm = a.packageManager
        @Suppress("DEPRECATION")
        val all = pm.getPackageInfo(a.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.toList().orEmpty().sortedBy { it.substringAfterLast('.') }
        val state = all.map { allowed(a, it) }
        val rows = all.mapIndexed { i, p -> (if (state[i]) "✓ " else "✗ ") + p.substringAfterLast('.').replace('_', ' ') }
        FalconTheme.showModern(a) { b ->
            b.setTitle("Permissions: ${state.count { it }} of ${all.size} allowed")
                .setItems(rows.toTypedArray()) { _, i -> detail(a, all[i], state[i]) }
                .setNegativeButton("Close", null)
        }
    }

    private fun detail(a: Activity, p: String, ok: Boolean) {
        val info = try {
            a.packageManager.getPermissionInfo(p, 0).loadDescription(a.packageManager)?.toString()
        } catch (_: Throwable) { null } ?: "No system description on this device."
        FalconTheme.showModern(a) { b ->
            b.setTitle(p.substringAfterLast('.').replace('_', ' '))
                .setMessage("Status: ${if (ok) "Allowed" else "Not allowed"}\n\nUsed for: ${usedFor(p)}\n\n$info")
                .setPositiveButton("Open app settings") { _, _ ->
                    try {
                        a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
                    } catch (t: Throwable) { App.logThrowable("App settings", t) }
                }
                .setNegativeButton("Back") { _, _ -> show(a) }
        }
    }
}

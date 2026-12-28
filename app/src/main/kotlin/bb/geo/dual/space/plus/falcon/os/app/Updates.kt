package bb.geo.dual.space.plus.falcon.os.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Checks this repository's latest GitHub release. Never downloads or installs by itself. */
object Updates {
    private var checked = false

    fun enabled(a: Activity) = a.getSharedPreferences("s", 0).getBoolean("update_reminder", true)

    fun toggle(a: Activity) {
        val on = !enabled(a)
        a.getSharedPreferences("s", 0).edit().putBoolean("update_reminder", on).apply()
        FalconTheme.toast(a, if (on) "Update reminder on" else "Update reminder off", false)
    }

    fun check(a: Activity, manual: Boolean) {
        if (!manual && (checked || !enabled(a))) return
        checked = true
        Thread {
            try {
                val repo = a.assets.open("update_repo.txt").bufferedReader().use { it.readText().trim() }
                if (repo.isEmpty()) throw java.io.IOException("No repository in this build")
                val c = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 8000
                val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val latest = json.getString("tag_name").removePrefix("v")
                val mine = a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: ""
                val page = json.getString("html_url")
                a.runOnUiThread {
                    if (a.isFinishing) return@runOnUiThread
                    if (newer(latest, mine)) AlertDialog.Builder(a)
                        .setTitle("Update available")
                        .setMessage("Version $latest is ready. You have $mine.")
                        .setPositiveButton("Open download") { _, _ ->
                            try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }
                            catch (t: Throwable) { App.logThrowable("Open release", t) }
                        }
                        .setNegativeButton("Later", null).show()
                    else if (manual) FalconTheme.toast(a, "You have the latest version", false)
                }
            } catch (t: Throwable) {
                App.logThrowable("Update check", t)
                if (manual) a.runOnUiThread { FalconTheme.toast(a, "Could not check for updates", true) }
            }
        }.start()
    }

    private fun newer(a: String, b: String): Boolean {
        val x = a.split(".").map { it.toIntOrNull() ?: 0 }
        val y = b.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }
}

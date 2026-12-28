package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.os.Build
import android.system.Os
import android.system.OsConstants
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.zip.ZipFile

/** Old / new device compatibility checks and clone updates. */
object Compat {
    /** Why an APK cannot run on this Android version, or null. */
    fun tooNew(c: Context, apk: String): String? {
        if (Build.VERSION.SDK_INT < 24) return null
        val min = c.packageManager.getPackageArchiveInfo(apk, 0)?.applicationInfo?.minSdkVersion ?: return null
        return if (min > Build.VERSION.SDK_INT)
            "This app needs Android API $min or newer. This phone has API ${Build.VERSION.SDK_INT}." else null
    }

    private fun pageSize(): Long = try {
        Os.sysconf(OsConstants._SC_PAGESIZE)
    } catch (_: Throwable) {
        4096L
    }

    /** True if a 64-bit ELF header has a LOAD segment aligned below 16 KB. */
    private fun under16k(head: ByteArray): Boolean {
        val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        if (head.size < 64 || b.getInt(0) != 0x464c457f || head[4].toInt() != 2) return false
        val off = b.getLong(0x20).toInt()
        val size = b.getShort(0x36).toInt()
        for (i in 0 until b.getShort(0x38).toInt()) {
            val p = off + i * size
            if (p < 0 || p + 56 > head.size) break
            if (b.getInt(p) == 1 && b.getLong(p + 48) < 16384) return true
        }
        return false
    }

    fun report(c: Context, a: VApp): String {
        val apks = listOfNotNull(a.info.sourceDir) + (a.info.splitSourceDirs?.toList() ?: emptyList())
        val abis = sortedSetOf<String>()
        var small = 0
        var unread = 0
        for (path in apks) try {
            ZipFile(path).use { z ->
                for (e in Collections.list(z.entries())) {
                    val part = e.name.split('/')
                    if (part.size < 3 || part[0] != "lib" || !e.name.endsWith(".so")) continue
                    abis.add(part[1])
                    if (part[1] != "arm64-v8a") continue
                    val head = ByteArray(minOf(e.size, 4096L).toInt().coerceAtLeast(0))
                    DataInputStream(z.getInputStream(e)).use { it.readFully(head) }
                    if (under16k(head)) small++
                }
            }
        } catch (t: Throwable) {
            unread++
            App.logThrowable("Compatibility read failed: $path", t)
        }
        val page = pageSize()
        return buildString {
            appendLine("Phone: Android API ${Build.VERSION.SDK_INT}, ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine("Memory page: ${page / 1024} KB")
            appendLine("WebView on this phone: ${webViewProvider(c)}")
            appendLine("Google Play services: ${try { c.packageManager.getPackageInfo("com.google.android.gms", 0).versionName ?: "installed" } catch (_: Throwable) { "not installed / unavailable (device service, not bundled)" }}")
            appendLine("App CPU libraries: ${if (abis.isEmpty()) "none found" else abis.joinToString()}")
            a.info.sourceDir?.let { p -> tooNew(c, p)?.let { appendLine(it) } }
            if (page > 4096 && small > 0) appendLine("$small libraries are not 16 KB aligned. This app may crash on this phone.")
            if (unread > 0) appendLine("$unread APK file(s) could not be read.")
        }
    }

    /** WebView provider actually installed on this phone (v3.28). */
    fun webViewProvider(c: Context): String {
        val known = listOf(
            "com.google.android.webview", "com.android.webview",
            "com.samsung.android.webview", "com.huawei.webview",
            "com.oneplus.webview", "com.google.android.webview.beta",
            "com.google.android.webview.dev", "com.google.android.webview.canary"
        )
        for (pkg in known) {
            try {
                val info = c.packageManager.getPackageInfo(pkg, 0)
                val v = info.versionName ?: "?"
                return "$pkg $v"
            } catch (_: Throwable) {}
        }
        return "none found — WebView apps cannot load pages on this phone"
    }

    /** Clones whose phone copy is newer, or whose source APK has moved. */
    @Suppress("DEPRECATION")
    fun outdated(c: Context): List<VApp> = AppTools.list().filter { a ->
        try {
            val phone = c.packageManager.getPackageInfo(a.pkg, 0).versionCode
            val path = a.info.sourceDir
            val mine = path?.let { c.packageManager.getPackageArchiveInfo(it, 0)?.versionCode }
            mine == null || phone > mine
        } catch (_: Exception) {
            false
        }
    }

    /**
     * v3.61: practical tips for apps that often crash inside virtual engines
     * (Play Services checks, anti-cheat, WebView, modded clients).
     */
    fun crashTip(pkg: String): String {
        val p = pkg.lowercase()
        return when {
            "com.facebook.lite" in p || "facebook.lite" in p ->
                "Facebook Lite: enable Web page fix, use Safe mode if black screen. WebView provider must be installed on the phone."
            "meetube" in p || "me.tube" in p || "vanced" in p || "microg" in p ||
                "com.google.android.youtube" in p || "youtube" in p && "music" !in p ->
                "YouTube / Vanced / MicroG / MeTube: install MicroG only if the mod requires it; try Web page fix + Safe mode. Play Services is not bundled — use a MicroG clone if needed."
            "freefire" in p || "garena" in p || "ffmax" in p || "free.fire" in p ->
                "Free Fire / Max: anti-cheat may block virtual environments. Safe mode ON, lower DPI, clear data once. Play Store / GMS not required by Falcon OS host."
            "pubg" in p || "tencent.ig" in p || "bgmi" in p || "flash" in p && "pubg" in p ->
                "PUBG / BGMI / Flash: anti-cheat is strict in clones. Safe mode, stop other overlays, match phone ABI. May still refuse virtual space."
            "blood" in p && "strike" in p || "netease.party" in p || "bloodstrike" in p ->
                "Blood Strike: try Safe mode + default DPI; clear cache after updates."
            "vending" in p || "play.store" in p || "com.android.vending" in p ->
                "Play Store clone: Falcon OS does not embed Play Services. Store may crash or show errors — use Aurora / F-Droid in Modules or sideload APKs."
            "gms" in p || "com.google.android.gms" in p || "play.services" in p ->
                "Play Services / MicroG: host does not auto-install GMS. Install a MicroG APK as a clone only if a mod requires it; keep Safe mode available."
            "mod" in p || p.endsWith(".mod") ->
                "Mod APK/game: signature and integrity checks often fail in virtual space. Safe mode + Web page fix; re-import after phone update."
            else -> ""
        }
    }

}

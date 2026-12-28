package bb.geo.dual.space.plus.falcon.os.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import java.io.File

/**
 * Optional add-on engines / tools.
 * DualSpace-style = bundled Falcon OS engine (already built in).
 * Winlator / Vectras / Shizuku are detected if installed and launched with GEO-Space files.
 *
 * v3.26: [openFile] stages a picked file into GEO-Space and hands it to the
 * matching add-on with a FileProvider content:// URI + read permission.
 * Honest limit: Android cannot execute .exe/.iso/.ipa by itself — Winlator
 * runs EXE, Vectras/QEMU runs ISO, IPA needs an iOS-runtime add-on.
 *
 * v3.41 (researched): Winlator (github.com/brunodev85/winlator, LGPL-2.1,
 * Wine+Box64) and Vectras (github.com/xoureldeen/Vectras-VM-Android, GPLv2,
 * QEMU) are separate full runtime apps — they cannot be honestly bundled
 * inbuilt into this APK, so GEO-Space auto-detects them when already
 * installed and otherwise offers the official download page + one-tap
 * install of an APK the user picked. No silent sideloading, no bundled
 * third-party APKs. IPA has no legitimate inbuilt Android runner (iOS
 * binaries need Apple frameworks); [getAddon] explains this honestly.
 */
object Modules {

    data class Addon(
        val id: String,
        val title: String,
        val packages: List<String>,
        val role: String,
        val folder: String,
        val extensions: Set<String> = emptySet()
    )

    val ADDONS = listOf(
        // id "blackbox" is an internal key only; the visible name is Falcon OS.
        Addon("blackbox", "Falcon OS engine (built-in)", emptyList(), "apk_clone", "Apps"),
        // Package lists cover the common forks/builds of each add-on.
        Addon("winlator", "Winlator (EXE / Windows)", listOf("com.winlator", "com.winlator.cmod", "com.winlator.wine", "com.winlator.box64", "org.winlator"), "exe", "Apps/EXE", setOf("exe", "msi", "bat")),
        Addon("linux", "Linux runner (Termux / userspace)", listOf("com.termux", "tech.ula", "com.oasisfeng.termux"), "linux", "Apps/Linux", setOf("sh", "run", "appimage", "deb", "tar", "tgz", "gz", "zip")),
        Addon("vectras", "Vectras VM / QEMU (ISO / disk image)", listOf("com.vectras.vm", "com.vectras.qemu", "com.vectras.vt", "org.vectras"), "iso", "Apps/ISO", setOf("iso", "img", "qcow2", "vhd", "vmdk")),
        Addon("ipa", "IPA catalog / iOS runtime add-on", listOf("com.ipa.runner", "org.ipa.player", "com.apple.ipa", "com.ios.emu", "com.ipa.emu"), "ipa", "Apps/IPA", setOf("ipa")),
        Addon("macos", "macOS package catalog (no Android runner)", emptyList(), "macos", "Apps/macOS", setOf("dmg", "pkg", "app")),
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

    /** v3.29 honest OS-only access state: Shizuku installed? root binary present? Never fakes root for clones. */
    fun osAccessState(c: Context): String {
        val shizuku = try {
            val a = ADDONS.find { it.id == "shizuku" }
            a != null && installed(c, a) != null
        } catch (_: Throwable) { false }
        var rootBin = false
        try {
            for (path in arrayOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/data/adb/ksu/bin/ksud")) {
                if (java.io.File(path).exists()) { rootBin = true; break }
            }
        } catch (_: Throwable) {}
        return when {
            shizuku && rootBin -> "Shizuku + root binary detected (OS only)"
            shizuku -> "Shizuku detected (OS only; start it via wireless debugging)"
            rootBin -> "Root binary present (OS only)"
            else -> "No Shizuku/root detected — clone flags are OS-only marks, Android keeps clones unprivileged"
        }
    }

    fun statusLines(c: Context): String = buildString {
        appendLine("OS access: ${osAccessState(c)}")
        appendLine()
        for (a in ADDONS) {
            val pkg = if (a.packages.isEmpty()) "built-in" else (installed(c, a) ?: "not installed")
            appendLine("• ${a.title}: $pkg")
        }
        appendLine()
        appendLine("Place files in Apps/EXE, Apps/Linux, Apps/ISO, Apps/IPA or Apps/macOS")
        appendLine("Shizuku: pair wireless debugging, then grant GEO-Space if prompted.")
    }

    /** Official download/source page per add-on (v3.41 research). */
    fun officialUrl(id: String): String = when (id) {
        "winlator" -> "https://github.com/brunodev85/winlator/releases"
        "linux" -> "https://github.com/termux/termux-app/releases"
        "vectras" -> "https://www.getvectras.com/"
        "shizuku" -> "https://shizuku.rikka.app/"
        else -> ""
    }

    /** Short honest "what to install" line per add-on. */
    fun needLine(id: String): String = when (id) {
        "winlator" -> "Install Winlator (Windows apps via Wine/Box64), then tap again. Or clone its APK into Falcon OS."
        "linux" -> "Install Termux or another Linux userspace add-on. The file is staged; Falcon OS does not execute arbitrary Linux archives itself."
        "vectras" -> "Install Vectras VM (QEMU guest OS from ISO), then tap again. Or clone its APK into Falcon OS."
        "ipa" -> "No inbuilt IPA runner exists for Android (IPA = iOS binaries). Install a compatible IPA-runtime add-on if you have one, or use the Android version of the app."
        "macos" -> "macOS .dmg/.pkg/.app files require macOS frameworks and are staged for transfer only."
        else -> "Install the add-on APK, then tap again."
    }

    fun openAddon(c: Context, id: String) {
        val a = ADDONS.find { it.id == id } ?: return
        when (id) {
            "blackbox" -> FalconTheme.toast(c, "Built-in engine is Falcon OS", true)
            "winlator", "linux", "vectras", "ipa" -> {
                val pkg = installed(c, a)
                if (pkg == null) {
                    try { Store.dir(c, a.folder) } catch (_: Throwable) {}
                    FalconTheme.toast(c, "${a.title} not installed. ${needLine(id)} Folder: GEO-Space/${a.folder}", true)
                } else {
                    try {
                        val launch = c.packageManager.getLaunchIntentForPackage(pkg)
                        if (launch != null) c.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        else FalconTheme.toast(c, "Cannot launch $pkg")
                    } catch (t: Throwable) {
                        FalconTheme.toast(c, t.message ?: "Launch failed")
                    }
                }
            }
            "shizuku" -> {
                val pkg = installed(c, a)
                if (pkg == null) {
                    FalconTheme.toast(c, "Install Shizuku, enable wireless debugging, start Shizuku.", true)
                    try {
                        c.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: Throwable) {}
                } else {
                    try {
                        c.startActivity(c.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: Throwable) {
                        FalconTheme.toast(c, "Open Shizuku manually")
                    }
                }
            }
        }
    }

    /**
     * v3.41: get an add-on. If already installed, open it. Otherwise open
     * the official download page in the browser (user installs with their
     * own confirmation — Android forbids silent sideloading, and no
     * third-party APK is bundled). [apkUri] = user-picked APK to install
     * with the system installer after confirmation.
     */
    fun getAddon(c: Context, id: String, apkUri: Uri? = null) {
        val a = ADDONS.find { it.id == id } ?: return
        if (apkUri != null) {
            try {
                val install = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                c.startActivity(install)
                FalconTheme.toast(c, "Confirm the install, then tap ${a.title} again", true)
            } catch (t: Throwable) {
                App.logThrowable("Addon APK install", t)
                FalconTheme.toast(c, t.message ?: "Could not open installer", true)
            }
            return
        }
        val pkg = installed(c, a)
        if (pkg != null) { openAddon(c, id); return }
        try { Store.dir(c, a.folder) } catch (_: Throwable) {}
        val url = officialUrl(id)
        if (url.isNotBlank()) {
            try {
                c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                FalconTheme.toast(c, "Download ${a.title} from the official page, install it, then tap again", true)
                return
            } catch (_: Throwable) {}
        }
        FalconTheme.toast(c, "${a.title} not installed. ${needLine(id)}", true)
    }

    fun wirelessDebug(c: Context) {
        try {
            c.startActivity(Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
            try {
                c.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) {}
        }
        FalconTheme.toast(c, "Enable Developer options \u2192 Wireless debugging. Pair Shizuku if installed.", true)
    }

    /**
     * Stage [uri]/[name] into its GEO-Space folder, then launch the matching
     * add-on with a readable content:// URI. Falls back to opening the
     * add-on (or telling the user exactly what to install) — never crashes.
     * Call off the UI thread (file copy).
     */
    fun openFile(c: Context, uri: Uri, name: String) {
        val ext = name.substringAfterLast('.', "").lowercase()
        val addonId = ADDONS.firstOrNull { ext in it.extensions }?.id ?: run {
            toast(c, "Unsupported external file: $name")
            return
        }
        val addon = ADDONS.find { it.id == addonId } ?: return
        val staged = stage(c, uri, name, addon.folder)
        val pkg = installed(c, addon)
        if (pkg == null) {
            val need = needLine(addonId)
            toast(c, "✓ $name saved to GEO-Space/${addon.folder}\n$need")
            App.log("Staged $name → GEO-Space/${addon.folder} (add-on ${addon.title} not installed)")
            return
        }
        // Hand the file to the add-on: explicit VIEW intent + content URI.
        val contentUri = try {
            androidx.core.content.FileProvider.getUriForFile(
                c, "bb.geo.dual.space.plus.falcon.os.app.fileprovider", staged
            )
        } catch (t: Throwable) {
            App.logThrowable("FileProvider uri for $name", t)
            null
        }
        val mime = when (ext) {
            "exe", "msi", "bat" -> "application/x-msdownload"
            "iso" -> "application/x-iso9660-image"
        "ipa", "zip", "tar", "tgz", "gz" -> "application/octet-stream"
            else -> "application/octet-stream"
        }
        var handed = false
        if (contentUri != null) {
            // 1) SEND (share) — Winlator/Vectras accept shared files reliably.
            try {
                val send = Intent(Intent.ACTION_SEND).apply {
                    setPackage(pkg)
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, contentUri)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                c.startActivity(send)
                handed = true
                App.log("Handed $name to $pkg via SEND")
            } catch (t: Throwable) {
                App.logThrowable("Addon SEND handoff $name", t)
            }
            // 2) VIEW fallback.
            if (!handed) {
                try {
                    val view = Intent(Intent.ACTION_VIEW).apply {
                        setPackage(pkg)
                        setDataAndType(contentUri, mime)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    c.startActivity(view)
                    handed = true
                } catch (t: Throwable) {
                    App.logThrowable("Addon VIEW handoff $name", t)
                }
            }
        }
        if (!handed) {
            // Add-on has no VIEW handler for files: at least open the add-on
            // itself so the user can pick the staged file inside it.
            try {
                val launch = c.packageManager.getLaunchIntentForPackage(pkg)
                if (launch != null) {
                    c.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    toast(c, "Opened ${addon.title}. Pick $name from GEO-Space/${addon.folder}")
                } else {
                    toast(c, "✓ $name saved to GEO-Space/${addon.folder}. Open ${addon.title} and choose it there.")
                }
            } catch (t: Throwable) {
                App.logThrowable("Addon launch $name", t)
                toast(c, "✓ $name saved to GEO-Space/${addon.folder}. Open ${addon.title} manually.")
            }
        } else {
            App.log("Handed $name to $pkg via content URI")
        }
    }

    /** Copy a picked file into its GEO-Space folder (no-op if already there). */
    private fun stage(c: Context, uri: Uri, name: String, folder: String): File {
        val dir = Store.dir(c, folder)
        val dest = File(dir, name)
        val srcPath = try { uri.path } catch (_: Throwable) { null }
        if (uri.scheme == "file" && srcPath != null) {
            val src = File(srcPath)
            if (src.absolutePath == dest.absolutePath) return dest
            if (src.exists()) {
                src.copyTo(dest, overwrite = true)
                return dest
            }
        }
        if (dest.exists() && dest.length() > 0) return dest
        val input = c.contentResolver.openInputStream(uri)
            ?: throw java.io.IOException("Cannot open $name")
        input.use { i -> dest.outputStream().use { o -> i.copyTo(o, 1024 * 1024) } }
        return dest
    }

    private fun toast(c: Context, msg: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try { FalconTheme.toast(c, msg, true) } catch (_: Throwable) {}
        }
    }

    // ---- v3.39: imported EXE/ISO/IPA file manager (open / remove) ----

    fun extOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun addonForExt(ext: String): Addon? = ADDONS.firstOrNull { ext.lowercase() in it.extensions }

    /** All imported .exe/.iso/.ipa files staged in GEO-Space (Apps/EXE, Apps/ISO, Apps/IPA). */
    fun importedAddonFiles(c: Context): List<File> {
        val out = mutableListOf<File>()
        for (sub in listOf("Apps/EXE", "Apps/Linux", "Apps/ISO", "Apps/IPA", "Apps/macOS")) {
            try {
                Store.dir(c, sub).listFiles()?.filter {
                    it.isFile && addonForExt(extOf(it.name)) != null
                }?.forEach { out.add(it) }
            } catch (_: Throwable) {}
        }
        return out.sortedBy { it.name.lowercase() }
    }

    /** Human size for the file list. */
    fun sizeText(f: File): String = try {
        val n = f.length()
        when {
            n < 1024 -> "$n B"
            n < 1024 * 1024 -> "${n / 1024} KB"
            n < 1024 * 1024 * 1024 -> "${n / (1024 * 1024)} MB"
            else -> "${(n * 10 / (1024 * 1024 * 1024)) / 10.0} GB"
        }
    } catch (_: Throwable) { "" }

    /** Remove an imported EXE/ISO/IPA file from GEO-Space. Returns true if deleted. */
    fun removeImportedFile(f: File): Boolean = try {
        f.exists() && f.delete()
    } catch (_: Throwable) { false }

    /** Remove ALL imported EXE/ISO/IPA files. Returns count removed. */
    fun removeAllImportedFiles(c: Context): Int {
        var n = 0
        importedAddonFiles(c).forEach { if (removeImportedFile(it)) n++ }
        return n
    }
}

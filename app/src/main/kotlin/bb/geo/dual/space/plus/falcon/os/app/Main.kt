package bb.geo.dual.space.plus.falcon.os.app

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.Dialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.Manifest
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.Window
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.entity.pm.InstallResult
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Collections
import java.util.zip.ZipFile

/** GEO-Space + Falcon OS host (Kotlin). BlackBox virtual space — no work profile. */
class Main : Activity() {
    private val BG = 0xff080808.toInt()
    private val NEON = 0xff00bfff.toInt()
    private lateinit var sp: SharedPreferences
    private var ready = false
    private var cloneLaunchPending = false
    private var cloneLaunchPaused = false
    private var launchToken = 0
    private var permissionPromptedThisRun = false
    private var permissionFlowActive = false
    private var permissionFlowStage = 0
    private var permissionSettingsReturnPending = false
    private var pendingBootEnable = false

    private val requestNotificationsCode = 4101
    private val requestRuntimeAccessCode = 4102

    companion object {
        private val STYLES = arrayOf("Falcon", "Gaming", "Windows-like", "Ubuntu-like", "Apple-like")
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        sp = getSharedPreferences("s", 0)
        ensureNotificationChannels()
        applyPrefs()
        splash()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun full() {
        window.decorView.systemUiVisibility = 5894
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            full()
            if (ready) {
                if (cloneLaunchPending && cloneLaunchPaused) {
                    cloneLaunchPending = false
                    cloneLaunchPaused = false
                }
                home()
            }
        }
    }

    private fun applyPrefs() {
        requestedOrientation = sp.getInt("rot", 10)
        val perf = sp.getBoolean("perf", false)
        val p = window.attributes
        if (perf) window.addFlags(128) else window.clearFlags(128)
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                Window::class.java.getMethod("setSustainedPerformanceMode", Boolean::class.javaPrimitiveType)
                    .invoke(window, perf)
            } catch (_: Exception) {
            }
        }
        window.attributes = p
    }

    private fun text(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        gravity = android.view.Gravity.CENTER
        setPadding(dp(4), dp(4), dp(4), dp(4))
    }

    private fun glass(): Drawable {
        val g = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0x404169e1, 0x14ffffff, 0x2000bfff)
        )
        g.cornerRadius = dp(if (sp.getInt("style", 0) == 2) 4 else 18).toFloat()
        g.setStroke(dp(1), NEON)
        return g
    }

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        setBackgroundColor(BG)
    }

    private fun splash() {
        val l = column().apply { gravity = android.view.Gravity.CENTER }
        // The host startup splash is GEO-Space only. Falcon OS is shown when
        // opening a cloned app, not on the host application's own splash.
        l.addView(ImageView(this).apply {
            setImageResource(R.drawable.geo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "GEO-Space"
        }, dp(190), dp(190))
        setContentView(l)
        Handler(Looper.getMainLooper()).postDelayed({
            ready = true
            home()
            checkStartupAccess()
            if (!App.engineReady) {
                msg(
                    "Virtual engine not ready",
                    App.engineError ?: "BlackBox initialization did not complete. Open Falcon Menu → Crash log for details."
                )
            }
            if (intent.getBooleanExtra("menu", false)) menu()
        }, 1400)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.getBooleanExtra("menu", false)) menu()
    }

    override fun onPause() {
        if (cloneLaunchPending) cloneLaunchPaused = true
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (permissionSettingsReturnPending && permissionFlowActive) {
            permissionSettingsReturnPending = false
            Handler(Looper.getMainLooper()).post { advanceStartupAccessFlow() }
        }
        if (pendingBootEnable) {
            pendingBootEnable = false
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) {
                sp.edit().putBoolean("auto_start_bubble", true).apply()
                Toast.makeText(this, "Falcon Menu will start after reboot", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Floating window access was not granted; auto-start remains off", Toast.LENGTH_LONG).show()
            }
        }
        if (ready && !permissionFlowActive && !permissionPromptedThisRun) {
            Handler(Looper.getMainLooper()).post { checkStartupAccess() }
        }
        // A virtual app normally pauses this host Activity while it is visible.
        // When the user returns, restore the Falcon OS app grid.
        if (cloneLaunchPending && cloneLaunchPaused) {
            Handler(Looper.getMainLooper()).postDelayed({
                if (!isFinishing && !isDestroyed && cloneLaunchPending) {
                    cloneLaunchPending = false
                    cloneLaunchPaused = false
                    home()
                }
            }, 350)
        }
    }

    private fun sizeOf(f: File?): Long {
        if (f == null) return 0
        if (f.isFile) return f.length()
        var n = 0L
        f.listFiles()?.forEach { x ->
            try {
                if (x.canonicalPath == x.absolutePath) n += sizeOf(x)
            } catch (_: Exception) {
            }
        }
        return n
    }

    private fun used() = sizeOf(File(applicationInfo.dataDir))
    private fun limit() = sp.getInt("quota", 1024) * 1048576L

    private fun apps(): List<ApplicationInfo> {
        if (!App.engineReady) return emptyList()
        return try {
            BlackBoxCore.get().getInstalledApplications(0, 0)
        } catch (t: Throwable) {
            App.logThrowable("List virtual apps failed", t)
            emptyList()
        }
    }

    private fun home() {
        val l = column()
        val st = sp.getInt("style", 0)
        l.addView(text("FALCON OS", if (st == 1) 32f else 26f, -1))
        val u = used() / 1048576
        val q = sp.getInt("quota", 1024)
        l.addView(text("GEO-Space  •  $u / $q MB", 13f, if (used() > limit()) 0xffff5555.toInt() else NEON))
        l.addView(button("add", "Add app • App එකක් දාන්න") { add() })
        val cols = maxOf(3, resources.displayMetrics.widthPixels / dp(if (st == 1) 110 else 88))
        val installedApps = apps()
        val g = GridLayout(this).apply { columnCount = cols }
        val pm = packageManager
        for (a in installedApps) {
            val pkg = a.packageName
            var name: CharSequence = pkg
            var icon: Drawable = getDrawable(R.drawable.apps)!!
            try {
                name = a.loadLabel(pm)
                icon = a.loadIcon(pm)
            } catch (t: Throwable) {
                App.logThrowable("Load cloned-app icon failed: $pkg", t)
            }
            val label = name.toString()
            val cell = text(label, 11f, NEON).apply {
                maxLines = 2
                icon.setBounds(0, 0, dp(48), dp(48))
                setCompoundDrawables(null, icon, null, null)
                setOnClickListener { launch(pkg) }
                setOnLongClickListener { appMenu(pkg, label); true }
            }
            g.addView(cell, (resources.displayMetrics.widthPixels - dp(32)) / cols, dp(96))
        }
        if (installedApps.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                setPadding(dp(20), dp(32), dp(20), dp(32))
                addView(text(
                    if (App.engineReady) "No cloned apps found" else "Virtual engine is not ready",
                    18f, -1
                ))
                addView(text(
                    if (App.engineReady) "Tap Add app to clone an installed app or import an APK / APKS / XAPK file."
                    else (App.engineError ?: "Open Crash log for engine diagnostics."),
                    13f, NEON
                ))
                addView(button("rotate", "Refresh app list") { home() })
            }
            l.addView(empty, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            l.addView(ScrollView(this).apply { addView(g) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        l.addView(
            button("bubble", "Falcon Menu") { menu() },
            LinearLayout.LayoutParams(if (st == 4) -2 else -1, dp(56))
        )
        setContentView(l)
    }

    private fun launch(pkg: String) {
        if (!App.engineReady) {
            msg("Virtual engine unavailable", App.engineError ?: "Restart GEO-Space and check Falcon Menu → Crash log.")
            return
        }
        if (used() > limit()) {
            msg("Storage limit", "Over the limit. Remove an app or raise it.\nසීමාව ඉක්මවා ඇත.")
            return
        }
        if (cloneLaunchPending) return

        // Verify that the requested package is actually installed in BlackBox.
        val virtualApp = try {
            apps().firstOrNull { it.packageName == pkg }
        } catch (t: Throwable) {
            App.logThrowable("Verify cloned app before launch: $pkg", t)
            null
        }
        if (virtualApp == null) {
            home()
            msg("Cloned app unavailable", "$pkg is not present in the virtual app list. Refresh the list or install the app again.")
            return
        }

        cloneLaunchPending = true
        cloneLaunchPaused = false
        val token = ++launchToken
        val appLabel = try { virtualApp.loadLabel(packageManager).toString() } catch (_: Throwable) { pkg }
        val status = text("Checking virtual engine…", 13f, NEON)
        val loading = column().apply {
            gravity = android.view.Gravity.CENTER
            addView(ImageView(this@Main).apply {
                setImageResource(R.drawable.falcon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "Falcon OS"
            }, dp(160), dp(160))
            addView(text("FALCON OS", 22f, -1))
            addView(text("Launching $appLabel", 14f, NEON))
            addView(status)
            addView(ProgressBar(this@Main, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = true
                max = 100
                contentDescription = "Cloned app launch progress"
            }, LinearLayout.LayoutParams(dp(230), dp(8)).apply {
                topMargin = dp(18)
            })
            addView(text("Preparing virtual app environment", 11f, 0xffaaaaaa.toInt()))
        }
        setContentView(loading)

        // launchApk exposes only a success/failure result, not byte/task progress.
        // Keep the bar indeterminate rather than showing a fabricated percentage.
        Handler(Looper.getMainLooper()).post {
            if (token != launchToken || isFinishing || isDestroyed) return@post
            try {
                status.text = "Starting $appLabel…"
                App.log("Launch started: package=$pkg")
                val launched = BlackBoxCore.get().launchApk(pkg, 0)
                if (!launched) {
                    cloneLaunchPending = false
                    cloneLaunchPaused = false
                    home()
                    msg("Launch failed", "BlackBox did not find a launchable activity for $appLabel ($pkg). Reinstall the clone and check Crash log.")
                    return@post
                }
                status.text = "Waiting for $appLabel to open…"
                App.log("Launch request accepted: package=$pkg")

                // If the virtual Activity never takes the host away, recover the UI.
                Handler(Looper.getMainLooper()).postDelayed({
                    if (token == launchToken && cloneLaunchPending && !cloneLaunchPaused &&
                        !isFinishing && !isDestroyed && hasWindowFocus()) {
                        cloneLaunchPending = false
                        home()
                        msg(
                            "App did not open",
                            "$appLabel launch was accepted, but GEO-Space remained in the foreground. This can indicate a virtual Activity or native-library crash. Open Falcon Menu → Crash log and export diagnostics."
                        )
                    }
                }, 12_000)
            } catch (t: Throwable) {
                cloneLaunchPending = false
                cloneLaunchPaused = false
                App.logThrowable("Launch cloned app failed: $pkg", t)
                home()
                msg("Launch error", t.cause?.message ?: t.message ?: t.javaClass.name)
            }
        }
    }

    private fun appMenu(pkg: String, label: String) {
        val on = GameTools.enabled(pkg)
        pick(
            label,
            arrayOf(
                "Game controls: " + if (on) "ON → turn off" else "OFF → turn on",
                "Force stop",
                "Remove"
            )
        ) { w ->
            try {
                when (w) {
                    0 -> {
                        if (on) GameTools.cfg(pkg, "on").delete()
                        else App.write(GameTools.cfg(pkg, "on"), "1")
                        BlackBoxCore.get().stopPackage(pkg, 0)
                    }
                    1 -> BlackBoxCore.get().stopPackage(pkg, 0)
                    else -> {
                        BlackBoxCore.get().uninstallPackageAsUser(pkg, 0)
                        home()
                    }
                }
            } catch (t: Throwable) {
                App.logThrowable("Virtual app menu failed: $pkg", t)
                home()
            }
        }
    }

    private fun add() {
        pick("Add app", arrayOf("Clone installed app", "APK / APKS / XAPK file")) { w ->
            if (w == 0) installed() else startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), 2
            )
        }
    }

    private fun installed() {
        if (!App.engineReady) {
            msg("Virtual engine unavailable", App.engineError ?: "Check Crash log and restart GEO-Space.")
            return
        }
        val pm = packageManager
        val list = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).filter { it.activityInfo.packageName != packageName }.toMutableList()
        Collections.sort(list, ResolveInfo.DisplayNameComparator(pm))
        if (list.isEmpty()) {
            msg("No apps found", "No launchable installed apps are available to clone on this device.")
            return
        }
        val names = Array(list.size) { list[it].loadLabel(pm).toString() }
        pick("Clone app", names) { w ->
            val a = list[w].activityInfo.applicationInfo
            var need = File(a.sourceDir).length()
            a.splitSourceDirs?.forEach { need += File(it).length() }
            if (fits(need)) work("Clone app") { BlackBoxCore.get().installPackageAsUser(a.packageName, 0) }
        }
    }

    private fun fits(n: Long): Boolean {
        if (used() + n <= limit()) return true
        msg("Storage limit", "Not enough room. Raise the limit in Storage.")
        return false
    }

    private fun work(label: String = "Background task", job: () -> InstallResult) {
        if (!App.engineReady) {
            msg("Virtual engine unavailable", App.engineError ?: "Restart GEO-Space and check Crash log.")
            return
        }
        Toast.makeText(this, "$label… ⏳", Toast.LENGTH_SHORT).show()
        Thread {
            val out = try {
                val result = job()
                if (result.success) "$label complete ✅" else "$label failed ❌ ${result.msg}"
            } catch (t: Throwable) {
                App.logThrowable("$label failed", t)
                "$label failed ❌ ${t.cause?.message ?: t.message ?: t.javaClass.simpleName}"
            }
            App.log(out)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(this, out, Toast.LENGTH_LONG).show()
                home()
            }
        }.start()
    }

    private fun copy(input: InputStream, f: File) {
        FileOutputStream(f).use { o ->
            val b = ByteArray(65536)
            while (true) {
                val n = input.read(b)
                if (n <= 0) break
                o.write(b, 0, n)
            }
        }
    }

    private fun deleteTree(f: File?) {
        if (f == null || !f.exists()) return
        if (f.isDirectory) f.listFiles()?.forEach { deleteTree(it) }
        f.delete()
    }

    private fun importFile(u: Uri) {
        work("Import app") {
            val pkg = File(cacheDir, "in.pkg")
            val dir = File(cacheDir, "split_in")
            deleteTree(dir)
            dir.mkdirs()
            try {
                contentResolver.openInputStream(u)!!.use { copy(it, pkg) }
                val apks = mutableListOf<File>()
                try {
                    ZipFile(pkg).use { z ->
                        val isZipApk = z.getEntry("AndroidManifest.xml") != null
                        if (isZipApk) apks.add(pkg)
                        else {
                            for (e in Collections.list(z.entries())) {
                                val n = e.name
                                if (n.endsWith(".apk") && !n.contains("../")) {
                                    val out = File(dir, File(n).name)
                                    z.getInputStream(e).use { copy(it, out) }
                                    apks.add(out)
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                    apks.clear(); apks.add(pkg)
                }
                if (apks.isEmpty()) throw java.io.IOException("No APK found in package")
                var base: File? = apks.firstOrNull { it.name.equals("base.apk", true) }
                if (base == null) base = apks.firstOrNull {
                    packageManager.getPackageArchiveInfo(it.absolutePath, 0) != null
                }
                if (base == null) base = apks[0]
                val total = apks.sumOf { it.length() }
                if (used() + total > limit()) throw java.io.IOException("Storage limit reached")
                val r = BlackBoxCore.get().installPackageAsUser(base, 0)
                if (!r.success) return@work r
                if (apks.size > 1 && r.packageName != null) {
                    val vdir = File(cacheDir.parentFile, "blackbox/data/app/${r.packageName}")
                    vdir.mkdirs()
                    for (a in apks) {
                        if (a == base) continue
                        val name = if (a.name.lowercase().startsWith("split")) a.name else "split_${a.name}"
                        val dest = File(vdir, name)
                        try {
                            FileInputStream(a).use { copy(it, dest) }
                            dest.setReadOnly()
                        } catch (e: Exception) {
                            App.logThrowable("Split APK copy failed: ${a.name}", e)
                        }
                    }
                }
                r
            } finally {
                pkg.delete()
                deleteTree(dir)
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            2 -> data.data?.let { importFile(it) }
            3 -> {
                val i = Intent(this, Recorder::class.java)
                    .putExtra("code", resultCode)
                    .putExtra("data", data)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                moveTaskToBack(true)
            }
        }
    }

    private fun button(icon: String, label: String, action: () -> Unit): TextView {
        val t = text(label, 13f, NEON).apply {
            background = glass()
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val id = resources.getIdentifier(icon, "drawable", packageName)
        if (id != 0) {
            val d = getDrawable(id)!!
            d.setBounds(0, 0, dp(24), dp(24))
            t.setCompoundDrawables(d, null, null, null)
            t.compoundDrawablePadding = dp(10)
        }
        t.setOnClickListener { v ->
            v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(60).withEndAction { action() }
        }
        return t
    }

    private fun pick(title: String, items: Array<String>, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(items) { _, w -> onPick(w) }.show()
    }

    private fun msg(t: String, m: String) {
        AlertDialog.Builder(this).setTitle(t).setMessage(m).setPositiveButton("OK", null).show()
    }

    private fun go(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: Exception) {
            Toast.makeText(this, "Not available on this device", Toast.LENGTH_SHORT).show()
        }
    }

    private fun menu() {
        val d = Dialog(this, android.R.style.Theme_Material_NoActionBar)
        val box = column()
        box.addView(text("FALCON CONTROL CENTER", 20f, -1))
        val m = arrayOf(
            arrayOf("apps", "Clone installed app"),
            arrayOf("file", "Import APK / APKS / XAPK"),
            arrayOf("google", "Google / Huawei services"),
            arrayOf("style", "OS style (5 layouts)"),
            arrayOf("bolt", "Performance / Eco"),
            arrayOf("rotate", "Orientation"),
            arrayOf("sound", "Volume & mute"),
            arrayOf("disk", "Storage limit"),
            arrayOf("net", "Wi-Fi • Data • VPN • DNS"),
            arrayOf("gear", "Device settings"),
            arrayOf("chip", "Task & memory info"),
            arrayOf("shot", "Screenshot"),
            arrayOf("file", "Screen recording"),
            arrayOf("bubble", "Floating button on/off"),
            arrayOf("log", "Crash log (30 lines)"),
            arrayOf("chip", "Engine health check"),
            arrayOf("file", "Export diagnostics"),
            arrayOf("gear", "Permissions & background access"),
            arrayOf("gear", "Auto-start Falcon Menu after reboot"),
            arrayOf("off", "Minimize / Exit")
        )
        m.forEachIndexed { n, row ->
            val v = button(row[0], row[1]) {
                d.dismiss()
                act(n)
            }
            box.addView(v, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
        }
        val s = ScrollView(this).apply {
            setBackgroundColor(BG)
            addView(box)
        }
        d.setContentView(s)
        d.window?.decorView?.systemUiVisibility = 5894
        d.show()
    }

    private fun ensureNotificationChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel("rec", "Recording", NotificationManager.IMPORTANCE_LOW)
            )
            manager.createNotificationChannel(
                NotificationChannel("bubble", "Falcon bubble", NotificationManager.IMPORTANCE_LOW)
            )
        } catch (t: Throwable) {
            App.logThrowable("Create notification channels failed", t)
        }
    }

    private fun notificationAccessGranted(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun overlayAccessGranted(): Boolean =
        Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)

    private fun batteryOptimizationIgnored(): Boolean = try {
        Build.VERSION.SDK_INT < 23 ||
            (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
    } catch (_: Throwable) {
        false
    }

    @Suppress("DEPRECATION")
    private fun declaredHostPermissions(): Set<String> = try {
        packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.toSet() ?: emptySet()
    } catch (_: Throwable) {
        emptySet()
    }

    private fun missingBlackBoxRuntimePermissions(): List<String> {
        if (Build.VERSION.SDK_INT < 23) return emptyList()
        val declared = declaredHostPermissions()
        val candidates = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.CALL_PHONE
        )
        if (Build.VERSION.SDK_INT >= 26) candidates.add(Manifest.permission.READ_PHONE_NUMBERS)
        if (Build.VERSION.SDK_INT < 30) {
            candidates.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            candidates.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        return candidates.distinct().filter { permission ->
            permission in declared && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        }
    }

    private fun allFilesAccessDeclared(): Boolean =
        "android.permission.MANAGE_EXTERNAL_STORAGE" in declaredHostPermissions()

    private fun fullStorageAccessGranted(): Boolean =
        Build.VERSION.SDK_INT < 30 || !allFilesAccessDeclared() || Environment.isExternalStorageManager()

    private fun notificationPromptManagedByAndroid(): Boolean =
        Build.VERSION.SDK_INT >= 33 && applicationInfo.targetSdkVersion < 33

    private fun missingStartupAccess(): List<String> = buildList {
        if (!notificationAccessGranted() && !notificationPromptManagedByAndroid()) {
            add("Notifications (foreground-service status)")
        }
        if (missingBlackBoxRuntimePermissions().isNotEmpty()) add("Phone / call-log and legacy storage permissions for compatible cloned apps")
        if (!fullStorageAccessGranted()) add("All-files access (Android 11+ shared storage compatibility)")
        if (!overlayAccessGranted()) add("Floating window (Falcon floating menu)")
        if (!batteryOptimizationIgnored()) add("Battery optimization exemption (optional background reliability)")
    }

    /** Ask once per app process; after grant, the corresponding item disappears from this check. */
    private fun checkStartupAccess(force: Boolean = false) {
        if (!ready || permissionFlowActive || (!force && permissionPromptedThisRun)) return
        val missing = missingStartupAccess()
        if (missing.isEmpty()) return
        permissionPromptedThisRun = true
        val details = buildString {
            append("The following access is not enabled:\n\n")
            missing.forEach { append("• ").append(it).append('\n') }
            append("\nPhone/call-log access is for cloned apps that use those Android APIs. ")
            append("All-files access is a separate Android setting and exposes shared files. Grant only if you trust the apps you clone.")
        }
        AlertDialog.Builder(this)
            .setTitle("GEO-Space permissions")
            .setMessage(details)
            .setPositiveButton("Review missing access") { _, _ ->
                permissionFlowActive = true
                permissionFlowStage = 0
                advanceStartupAccessFlow()
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun advanceStartupAccessFlow() {
        if (!permissionFlowActive || isFinishing || isDestroyed) return
        when (permissionFlowStage) {
            0 -> {
                permissionFlowStage = 1
                // This project pins BlackBox at targetSdkVersion 28. Android owns
                // the first POST_NOTIFICATIONS prompt for targets <=32 after a
                // channel is created; this route is for a prior denial.
                if (Build.VERSION.SDK_INT >= 33 && !notificationAccessGranted()) {
                    if (applicationInfo.targetSdkVersion >= 33) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), requestNotificationsCode)
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle("Notifications are disabled")
                            .setMessage("Android controls the first notification prompt for this build. If it was already declined, open GEO-Space notification settings to enable foreground-service notifications.")
                            .setPositiveButton("Open notification settings") { _, _ ->
                                permissionSettingsReturnPending = true
                                try {
                                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                                    })
                                } catch (t: Throwable) {
                                    permissionSettingsReturnPending = false
                                    App.logThrowable("Open notification settings failed", t)
                                    advanceStartupAccessFlow()
                                }
                            }
                            .setNegativeButton("Skip") { _, _ -> advanceStartupAccessFlow() }
                            .show()
                    }
                    return
                }
                advanceStartupAccessFlow()
            }
            1 -> {
                permissionFlowStage = 2
                val missing = missingBlackBoxRuntimePermissions()
                if (missing.isNotEmpty()) {
                    AlertDialog.Builder(this)
                        .setTitle("BlackBox app compatibility permissions")
                        .setMessage("Some cloned apps use phone, call-log or shared-storage APIs. Only grant these permissions if you trust the apps you clone. Call-log access can expose call history and phone numbers.")
                        .setPositiveButton("Request missing permissions") { _, _ ->
                            try {
                                requestPermissions(missing.toTypedArray(), requestRuntimeAccessCode)
                            } catch (t: Throwable) {
                                App.logThrowable("Request BlackBox runtime permissions failed", t)
                                advanceStartupAccessFlow()
                            }
                        }
                        .setNegativeButton("Skip") { _, _ -> advanceStartupAccessFlow() }
                        .show()
                    return
                }
                advanceStartupAccessFlow()
            }
            2 -> {
                permissionFlowStage = 3
                if (Build.VERSION.SDK_INT >= 30 && allFilesAccessDeclared() && !fullStorageAccessGranted()) {
                    AlertDialog.Builder(this)
                        .setTitle("Allow all-files access")
                        .setMessage("The BlackBox engine declares all-files access for cloned-app shared-storage compatibility. This grants broad access to shared files. Allow it only if you trust your cloned apps; APK import itself continues to work with the file picker.")
                        .setPositiveButton("Open storage settings") { _, _ ->
                            permissionSettingsReturnPending = true
                            try {
                                startActivity(Intent(
                                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                    Uri.parse("package:$packageName")
                                ))
                            } catch (t: Throwable) {
                                permissionSettingsReturnPending = false
                                App.logThrowable("Open all-files settings failed", t)
                                advanceStartupAccessFlow()
                            }
                        }
                        .setNegativeButton("Skip") { _, _ -> advanceStartupAccessFlow() }
                        .show()
                    return
                }
                advanceStartupAccessFlow()
            }
            3 -> {
                permissionFlowStage = 4
                if (!overlayAccessGranted()) {
                    AlertDialog.Builder(this)
                        .setTitle("Allow floating window")
                        .setMessage("Falcon's floating menu needs the Android 'Display over other apps' setting. GEO-Space will not enable it without your approval.")
                        .setPositiveButton("Open settings") { _, _ ->
                            permissionSettingsReturnPending = true
                            try {
                                startActivity(Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:$packageName")
                                ))
                            } catch (t: Throwable) {
                                permissionSettingsReturnPending = false
                                App.logThrowable("Open overlay permission settings failed", t)
                                advanceStartupAccessFlow()
                            }
                        }
                        .setNegativeButton("Skip") { _, _ -> advanceStartupAccessFlow() }
                        .show()
                    return
                }
                advanceStartupAccessFlow()
            }
            4 -> {
                permissionFlowStage = 5
                if (Build.VERSION.SDK_INT >= 23 && !batteryOptimizationIgnored()) {
                    AlertDialog.Builder(this)
                        .setTitle("Background reliability (optional)")
                        .setMessage("You can allow GEO-Space to be excluded from battery optimization. This is optional and may increase battery use. Choose Allow only if you need the floating menu to keep running in the background.")
                        .setPositiveButton("Open battery settings") { _, _ ->
                            permissionSettingsReturnPending = true
                            try {
                                startActivity(Intent(
                                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:$packageName")
                                ))
                            } catch (t: Throwable) {
                                permissionSettingsReturnPending = false
                                App.logThrowable("Open battery optimization settings failed", t)
                                advanceStartupAccessFlow()
                            }
                        }
                        .setNegativeButton("Skip") { _, _ -> advanceStartupAccessFlow() }
                        .show()
                    return
                }
                advanceStartupAccessFlow()
            }
            else -> {
                permissionFlowActive = false
                permissionFlowStage = 0
                App.log("Startup permission review completed: notifications=${notificationAccessGranted()}, runtimeMissing=${missingBlackBoxRuntimePermissions()}, allFiles=${fullStorageAccessGranted()}, overlay=${overlayAccessGranted()}, batteryExempt=${batteryOptimizationIgnored()}")
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (permissionFlowActive && requestCode == requestNotificationsCode) {
            App.log("Notification permission result: ${grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED}")
            advanceStartupAccessFlow()
        } else if (permissionFlowActive && requestCode == requestRuntimeAccessCode) {
            App.log("BlackBox runtime permission results: ${permissions.zip(grantResults.toList()).joinToString { (name, result) -> "$name=${result == PackageManager.PERMISSION_GRANTED}" }}")
            advanceStartupAccessFlow()
        }
    }

    private fun openNotificationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            })
        } catch (t: Throwable) {
            App.logThrowable("Open notification settings failed", t)
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            } catch (nested: Throwable) {
                App.logThrowable("Open app settings fallback failed", nested)
            }
        }
    }

    private fun accessSummary() {
        val state = buildString {
            append("Notifications: ").append(if (notificationAccessGranted()) "allowed" else "not allowed / Android system controlled").append('\n')
            append("Floating window: ").append(if (overlayAccessGranted()) "allowed" else "not allowed").append('\n')
            append("Battery optimization: ").append(if (batteryOptimizationIgnored()) "exempted" else "optimized (default)").append('\n')
            append("Phone / call-log / legacy storage permissions missing: ").append(missingBlackBoxRuntimePermissions().joinToString().ifBlank { "none" }).append('\n')
            append("All-files access: ").append(if (fullStorageAccessGranted()) "granted / not required on this Android version" else "not granted").append('\n')
            append("Wake lock: declared; held only during screen recording\n")
            append("Boot receiver: ").append(if (sp.getBoolean("auto_start_bubble", false)) "auto-start enabled" else "auto-start disabled")
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Permissions & background access")
            .setMessage(state)
            .setPositiveButton("Review missing access") { _, _ ->
                permissionPromptedThisRun = false
                checkStartupAccess(force = true)
            }
            .setNeutralButton("Close", null)
        if (!notificationAccessGranted()) {
            dialog.setNegativeButton("Notification settings") { _, _ -> openNotificationSettings() }
        }
        dialog.show()
    }

    private fun toggleBootAutoStart() {
        val enabled = sp.getBoolean("auto_start_bubble", false)
        if (enabled) {
            sp.edit().putBoolean("auto_start_bubble", false).apply()
            Toast.makeText(this, "Falcon Menu auto-start disabled", Toast.LENGTH_SHORT).show()
            return
        }
        if (!overlayAccessGranted()) {
            AlertDialog.Builder(this)
                .setTitle("Floating window required")
                .setMessage("Allow Display over other apps first. Then enable boot auto-start from Permissions & background access.")
                .setPositiveButton("Open settings") { _, _ ->
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    } catch (t: Throwable) {
                        App.logThrowable("Open overlay settings for boot start failed", t)
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        sp.edit().putBoolean("auto_start_bubble", true).apply()
        Toast.makeText(this, "Falcon Menu will start after reboot", Toast.LENGTH_LONG).show()
    }

    private fun setupGoogleServices() {
        if (!App.engineReady) {
            msg("Virtual engine unavailable", App.engineError ?: "Restart GEO-Space and check Crash log.")
            return
        }
        try {
            val core = BlackBoxCore.get()
            if (!core.isSupportGms()) {
                App.log("GMS setup unavailable: this BlackBox engine build reports no GMS support")
                msg(
                    "Google services unavailable",
                    "The current BlackBox engine reports that Google Mobile Services are not supported on this build. This is an engine capability issue, not a Play Store installation issue."
                )
                return
            }
            if (core.isInstallGms(0)) {
                msg("Google services", "Google Mobile Services are already installed in the virtual space.")
                return
            }
            work("Google Play services setup") { core.installGms(0) }
        } catch (t: Throwable) {
            App.logThrowable("Google Play services setup failed", t)
            msg("Google services error", t.message ?: t.javaClass.name)
        }
    }

    private fun act(n: Int) {
        when (n) {
            0 -> installed()
            1 -> startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), 2
            )
            2 -> setupGoogleServices()
            3 -> pick("OS style", STYLES) { w ->
                sp.edit().putInt("style", w).commit()
                home()
            }
            4 -> pick("Mode", arrayOf("Performance (screen on, sustained)", "Eco / Normal")) { w ->
                sp.edit().putBoolean("perf", w == 0).commit()
                applyPrefs()
            }
            5 -> pick("Orientation", arrayOf("Auto", "Sensor", "Portrait", "Landscape")) { w ->
                sp.edit().putInt("rot", intArrayOf(-1, 10, 1, 0)[w]).commit()
                applyPrefs()
            }
            6 -> {
                val a = getSystemService(AUDIO_SERVICE) as AudioManager
                pick("Media volume", arrayOf("Volume slider", "Mute", "Unmute")) { w ->
                    a.adjustStreamVolume(3, if (w == 0) 0 else if (w == 1) -100 else 100, 1)
                }
            }
            7 -> pick("Storage limit", arrayOf("500 MB", "1 GB (default)", "2 GB", "4 GB", "Custom")) { w ->
                if (w < 4) {
                    sp.edit().putInt("quota", intArrayOf(500, 1024, 2048, 4096)[w]).commit()
                    home()
                    return@pick
                }
                val e = EditText(this).apply {
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                    hint = "MB"
                }
                AlertDialog.Builder(this).setTitle("Custom MB").setView(e)
                    .setPositiveButton("OK") { _, _ ->
                        try {
                            sp.edit().putInt("quota", e.text.toString().toInt()).commit()
                            home()
                        } catch (_: Exception) {
                        }
                    }.show()
            }
            8 -> pick(
                "Network",
                arrayOf("Wi-Fi", "Mobile data", "VPN", "Private DNS / Network", "Location")
            ) { w ->
                go(
                    arrayOf(
                        Settings.ACTION_WIFI_SETTINGS,
                        Settings.ACTION_DATA_ROAMING_SETTINGS,
                        "android.settings.VPN_SETTINGS",
                        Settings.ACTION_WIRELESS_SETTINGS,
                        Settings.ACTION_LOCATION_SOURCE_SETTINGS
                    )[w]
                )
            }
            9 -> go(Settings.ACTION_SETTINGS)
            10 -> {
                val mem = ActivityManager.MemoryInfo()
                (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mem)
                msg(
                    "System",
                    "RAM free: ${mem.availMem / 1048576} / ${mem.totalMem / 1048576} MB\n" +
                        "Android ${Build.VERSION.RELEASE} • ${Build.MODEL}\n" +
                        "Space apps: ${apps().size}\n" +
                        "Long-press an app for Game controls / stop / remove."
                )
            }
            11 -> shot()
            12 -> {
                if (Recorder.running) {
                    stopService(Intent(this, Recorder::class.java))
                    Toast.makeText(this, "Recording stopped", Toast.LENGTH_SHORT).show()
                } else {
                    val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    startActivityForResult(mpm.createScreenCaptureIntent(), 3)
                }
            }
            13 -> {
                if (!Settings.canDrawOverlays(this)) {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                } else {
                    val i = Intent(this, Bubble::class.java)
                    if (!stopService(i)) startService(i)
                }
            }
            14 -> msg("Last 30 logs", App.read(File(App.dir, "log.txt")))
            15 -> engineHealth()
            16 -> shareDiagnostics()
            17 -> accessSummary()
            18 -> toggleBootAutoStart()
            else -> moveTaskToBack(true)
        }
    }

    private fun engineHealth() {
        val mem = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mem)
        val installed = if (App.engineReady) apps().size.toString() else "unavailable"
        val state = when {
            App.engineReady -> "READY"
            App.engineAttached -> "ATTACHED, NOT READY"
            else -> "NOT ATTACHED"
        }
        val report = buildString {
            append("Virtual engine: ").append(state).append('\n')
            append("Engine error: ").append(App.engineError ?: "none").append('\n')
            append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("Virtual apps: ").append(installed).append('\n')
            append("RAM available: ").append(mem.availMem / 1048576).append(" / ").append(mem.totalMem / 1048576).append(" MB\n")
            append("Storage used: ").append(used() / 1048576).append(" MB / ").append(sp.getInt("quota", 1024)).append(" MB\n")
            append("Crash log: ").append(if (File(App.dir, "log.txt").exists()) "available" else "empty")
        }
        App.log("Engine health checked: $state")
        msg("GEO-Space engine health", report)
    }

    private fun shareDiagnostics() {
        AlertDialog.Builder(this)
            .setTitle("Export diagnostics?")
            .setMessage("The report includes Android/device details, virtual-engine status, installed virtual-app count and local crash logs. Review it before sharing; logs may contain app package names and file paths.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ ->
                try {
                    val mem = ActivityManager.MemoryInfo()
                    (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mem)
                    val report = buildString {
                        appendLine("GEO-Space diagnostic report")
                        appendLine("Generated: ").appendLine(java.util.Date())
                        appendLine("Package: ").appendLine(packageName)
                        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                        appendLine("Engine attached: ${App.engineAttached}")
                        appendLine("Engine ready: ${App.engineReady}")
                        appendLine("Engine error: ${App.engineError ?: "none"}")
                        appendLine("Virtual apps: ${if (App.engineReady) apps().size else "unavailable"}")
                        appendLine("RAM available: ${mem.availMem / 1048576} / ${mem.totalMem / 1048576} MB")
                        appendLine("\n--- Local crash log ---\n")
                        appendLine(App.read(File(App.dir, "log.txt")))
                    }
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "GEO-Space diagnostics")
                        putExtra(Intent.EXTRA_TEXT, report)
                    }
                    startActivity(Intent.createChooser(send, "Share GEO-Space diagnostics"))
                } catch (t: Throwable) {
                    App.logThrowable("Diagnostics export failed", t)
                    msg("Export failed", t.message ?: t.javaClass.simpleName)
                }
            }.show()
    }

    private fun shot() {
        Handler(Looper.getMainLooper()).postDelayed({
            val v = window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(b))
            try {
                val f = File(getExternalFilesDir("Pictures"), "falcon-${System.currentTimeMillis()}.png")
                FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                msg("Saved", f.path)
            } catch (e: Exception) {
                App.logThrowable("Screenshot save failed", e)
            }
        }, 400)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // block accidental exit of virtual host
    }
}

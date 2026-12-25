package bb.geo.dual.space.plus.falcon.os.app

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.Dialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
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
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.SeekBar
import android.widget.Toast
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.entity.pm.InstallResult
import java.io.File
import java.io.FileOutputStream

/** GEO-Space + Falcon OS host (Kotlin). BlackBox virtual space — no work profile. */
open class Main : Activity() {
    protected open val isPanel = false

    private val BG = 0xff080808.toInt()          // black 2.0
    private val NEON = 0xff00bfff.toInt()        // neon blue
    private val ROYAL = 0xff1a237e.toInt()       // royal blue
    private val GLASS = 0xcc0a0a1a.toInt()       // translucent glass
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
    private var iconTarget: String? = null
    private var used = 0L
    private var query = ""
    @Volatile private var cache: List<Triple<VApp, String, Drawable>> = emptyList()
    private var homeLoad = 0

    private val requestNotificationsCode = 4101
    private val requestRuntimeAccessCode = 4102

    companion object {
        private val STYLES = arrayOf("Falcon", "Gaming", "Windows-like", "Ubuntu-like", "Apple-like")
        private const val OPEN = "bb.geo.OPEN_CLONE"
        /** Titles of menuItems(), shown in the floating button list. */
        val SETTINGS = arrayOf("Clone apps", "Import files", "Multi run", "Update clones", "Task manager", "GEO folder", "Storage", "OS style", "Sort apps", "Power mode", "Rotate", "Sound", "Network", "Display", "Device settings", "Record", "Permissions", "Boot start", "Engine", "Device info", "Crash log", "Export report", "App lock", "Kill all apps", "Clear all cache", "Clear all data", "Status", "Minimize")
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        sp = getSharedPreferences("s", 0)
        ensureNotificationChannels()
        if (isPanel) {
            ready = true
            setContentView(panelBackground())
            runExtra(intent)
            return
        }
        applyPrefs()
        if (intent.action == OPEN) {
            ready = true
            home()
            Lock.gate(this) { openShortcut(intent) }
        } else splash()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun full() {
        window.decorView.systemUiVisibility = 5894
        // Use the whole screen on notch / punch-hole phones.
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = 1 }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isPanel) full()
    }

    private fun panelBackground() = LinearLayout(this).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        setBackgroundColor(0x66000000)
        setPadding(0, 0, 0, dp(32))
        addView(text("✕  Back to app", 15f, -1).apply {
            background = glass()
            setPadding(dp(20), dp(12), dp(20), dp(12))
        })
        setOnClickListener { finish() }
    }

    private fun applyPrefs() {
        // A see-through screen must not change orientation (crashes on Android 8.0).
        if (isPanel) return
        requestedOrientation = sp.getInt("rot", 10)
        val mode = sp.getInt("power_mode", if (sp.getBoolean("perf", false)) 0 else 1)
        val perf = mode == 0
        val light = mode == 2
        sp.edit().putBoolean("perf", perf).putBoolean("light", light).apply()
        if (perf) window.addFlags(128) else window.clearFlags(128)
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                Window::class.java.getMethod("setSustainedPerformanceMode", Boolean::class.javaPrimitiveType)
                    .invoke(window, perf)
            } catch (_: Exception) {
            }
        }
        // Light mode: disable transition animations where possible
        if (light) {
            try {
                window.setWindowAnimations(0)
            } catch (_: Exception) {
            }
        }
    }

    private fun text(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        setPadding(dp(4), dp(4), dp(4), dp(4))
    }

    private fun glass(): Drawable {
        val g = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0x661a237e, 0x2200bfff, 0x330a0a1a)
        )
        g.cornerRadius = dp(20).toFloat()
        g.setStroke(dp(1), 0x6600bfff)
        return g
    }

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(16), dp(12), dp(12))
        setBackgroundColor(BG)
        // Keep content clear of the camera cut-out.
        if (Build.VERSION.SDK_INT >= 28) setOnApplyWindowInsetsListener { v, insets ->
            val c = insets.displayCutout
            v.setPadding(
                dp(12) + (c?.safeInsetLeft ?: 0), dp(16) + (c?.safeInsetTop ?: 0),
                dp(12) + (c?.safeInsetRight ?: 0), dp(12) + (c?.safeInsetBottom ?: 0)
            )
            insets
        }
    }

    private fun splash() {
        val l = column().apply { gravity = Gravity.CENTER }
        // The host startup splash shows the GEO-Space logo only.
        l.addView(ImageView(this).apply {
            setImageResource(R.drawable.geo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "GEO-Space"
            alpha = 0f
            animate().alpha(1f).setDuration(600)
        }, dp(190), dp(190))
        l.addView(text("GEO Space", 26f, -1))
        l.addView(text("GEOCENTRIX-LK  •  BIG BOSS", 13f, NEON))
        l.addView(text("Loading…", 12f, NEON).apply {
            startAnimation(android.view.animation.AlphaAnimation(1f, 0.25f).apply {
                duration = 600
                repeatCount = -1
                repeatMode = 2
            })
        })
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        l.addView(bar, LinearLayout.LayoutParams(dp(230), dp(8)).apply { topMargin = dp(16) })
        setContentView(l)
        android.animation.ObjectAnimator.ofInt(bar, "progress", 0, 1000).setDuration(1500).start()
        // Warm the app list while the splash is visible so home opens at once.
        Thread { cache = loadTiles() }.start()
        Handler(Looper.getMainLooper()).postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            ready = true
            try { Store.ensureFolders(this) } catch (_: Throwable) {}
            if (!cloneLaunchPending) home()
            checkStartupAccess()
            if (!App.engineReady) {
                msg(
                    "Virtual engine not ready",
                    App.engineError ?: "BlackBox initialization did not complete. Open Menu → Crash log."
                )
            }
            runExtra(intent)
        }, 1500)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        if (i.action == OPEN) Lock.gate(this) { openShortcut(i) } else runExtra(i)
    }

    private fun openShortcut(i: Intent) {
        val pkg = i.getStringExtra("pkg") ?: return
        val uid = i.getIntExtra("uid", 0)
        val a = AppTools.list().firstOrNull { it.pkg == pkg && it.userId == uid }
        if (a == null) msg("Cloned app unavailable", "This clone was removed.") else launch(a)
    }

    override fun onPause() {
        if (cloneLaunchPending) cloneLaunchPaused = true
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        Lock.left()
    }

    override fun onResume() {
        super.onResume()
        Lock.gate(this)
        // Auto-import APK/APKS/XAPK/… dropped into GEO-Space folders
        try { AutoImport.scan(this) } catch (t: Throwable) { App.logThrowable("AutoImport", t) }
        if (permissionSettingsReturnPending && permissionFlowActive) {
            permissionSettingsReturnPending = false
            Handler(Looper.getMainLooper()).post { advanceStartupAccessFlow() }
        }
        if (cloneLaunchPending && cloneLaunchPaused) {
            cloneLaunchPending = false
            cloneLaunchPaused = false
        }
        if (ready && !cloneLaunchPending && !isPanel) {
            home()
            if (!permissionFlowActive && !permissionPromptedThisRun) {
                Handler(Looper.getMainLooper()).post { checkStartupAccess() }
            }
        }
    }

    private fun version(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (_: Exception) {
        "?"
    }

    private fun limit() = sp.getInt("quota", 65536) * 1048576L

    // ---------- names, icons ----------
    private fun label(a: VApp): String {
        sp.getString("name_${a.key}", null)?.let { return it }
        return try {
            a.info.loadLabel(packageManager).toString()
        } catch (_: Throwable) {
            a.pkg
        }
    }

    private fun iconFile(key: String) = File(filesDir, "icons/$key.png")

    private fun icon(a: VApp): Drawable {
        val f = iconFile(a.key)
        if (f.isFile) BitmapFactory.decodeFile(f.path)?.let { return BitmapDrawable(resources, it) }
        return try {
            a.info.loadIcon(packageManager)
        } catch (t: Throwable) {
            App.logThrowable("Load cloned-app icon failed: ${a.pkg}", t)
            getDrawable(R.drawable.apps)!!
        }
    }

    private fun toBitmap(d: Drawable): Bitmap {
        val b = Bitmap.createBitmap(dp(64), dp(64), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val old = d.copyBounds()
        d.setBounds(0, 0, b.width, b.height)
        d.draw(c)
        d.bounds = old
        return b
    }

    // ---------- home: 4-column card grid ----------
    private fun card(title: String, icon: Drawable, iconDp: Int, click: () -> Unit) =
        text(title, 11f, NEON).apply {
            maxLines = 2
            background = glass()
            icon.setBounds(0, 0, dp(iconDp), dp(iconDp))
            setCompoundDrawables(null, icon, null, null)
            compoundDrawablePadding = dp(4)
            setPadding(dp(4), dp(10), dp(4), dp(6))
            setOnClickListener { click() }
        }

    private fun grid(cards: List<View>): GridLayout {
        val g = GridLayout(this).apply { columnCount = 4 }
        val w = (resources.displayMetrics.widthPixels - dp(24)) / 4
        for (v in cards) {
            val p = GridLayout.LayoutParams().apply {
                width = w - dp(8)
                height = dp(100)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            g.addView(v, p)
        }
        return g
    }

    private fun loadTiles(): List<Triple<VApp, String, Drawable>> =
        AppTools.list()
            .filter { !sp.getBoolean("hide_${it.key}", false) }
            .map { Triple(it, label(it), icon(it)) }
            .sortedWith(order())

    /** Pinned apps first, then by name or by last use. */
    private fun order(): Comparator<Triple<VApp, String, Drawable>> =
        compareByDescending<Triple<VApp, String, Drawable>> { sp.getBoolean("pin_${it.first.key}", false) }
            .thenByDescending { if (sp.getBoolean("sort_recent", false)) sp.getLong("used_${it.first.key}", 0L) else 0L }
            .thenBy { it.second.lowercase() }

    private fun sortApps() = pick("Sort apps", arrayOf("By name", "Recently used")) {
        sp.edit().putBoolean("sort_recent", it == 1).apply()
        cache = cache.sortedWith(order())
        home()
    }

    private var openFolder: String? = null

    private fun folderOf(a: VApp) = sp.getString("folder_${a.key}", "").orEmpty()

    private fun moveToFolder(a: VApp) {
        val names = cache.map { folderOf(it.first) }.filter { it.isNotEmpty() }.distinct().sorted()
        val items = (listOf("＋ New folder", "Main screen") + names).toTypedArray()
        fun move(folder: String) {
            sp.edit().putString("folder_${a.key}", folder).apply()
            home()
        }
        pick("Move to folder", items) { w ->
            if (w == 0) {
                val e = EditText(this).apply { hint = "Folder name" }
                AlertDialog.Builder(this).setTitle("New folder").setView(e)
                    .setPositiveButton("Create") { _, _ ->
                        val n = e.text.toString().trim()
                        if (n.isNotEmpty()) move(n)
                    }.setNegativeButton("Cancel", null).show()
            } else move(if (w == 1) "" else items[w])
        }
    }

    private fun fill(holder: ScrollView) {
        val tiles = cache.filter { it.second.contains(query, true) }
        if (tiles.isEmpty() && cache.isEmpty()) {
            holder.removeAllViews()
            holder.addView(column().apply {
                gravity = Gravity.CENTER
                addView(text(if (App.engineReady) "No cloned apps yet" else "Virtual engine is not ready", 18f, -1))
                addView(text(
                    if (App.engineReady) "Tap Add to clone installed apps or import APK / APKS / XAPK files."
                    else (App.engineError ?: "Open Menu → Crash log."), 13f, NEON
                ))
            })
            return
        }
        holder.removeAllViews()
        // Searching looks through every folder.
        if (tiles.none { folderOf(it.first) == openFolder }) openFolder = null
        val folder = openFolder
        val shown = if (query.isNotEmpty()) tiles else tiles.filter { folderOf(it.first) == folder.orEmpty() }
        val folders = mutableListOf<View>()
        if (query.isEmpty()) {
            val icon = { getDrawable(R.drawable.file)!!.mutate() }
            if (folder != null) folders.add(card("◂ $folder", icon(), 44) { openFolder = null; fill(holder) })
            else tiles.map { folderOf(it.first) }.filter { it.isNotEmpty() }.distinct().sorted().forEach { n ->
                folders.add(card(n, icon(), 44) { openFolder = n; fill(holder) })
            }
        }
        holder.addView(grid(folders + shown.map { (a, name, pic) ->
            card(if (a.userId > 0) "$name (${a.userId + 1})" else name, pic, 44) { launch(a) }.apply {
                setOnLongClickListener { appMenu(a); true }
            }
        }))
    }

    private fun home() {
        try { AppTools.invalidateList() } catch (_: Throwable) {}
        if (isPanel) return
        val l = column()
        val top = android.widget.FrameLayout(this)
        top.addView(text("FALCON OS", if (sp.getInt("style", 0) == 1) 32f else 26f, -1),
            android.widget.FrameLayout.LayoutParams(-1, -2))
        top.addView(text("⋮", 24f, NEON).apply {
            background = glass()
            contentDescription = "Quick menu"
            setOnClickListener { quickMenu(it) }
        }, android.widget.FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END or Gravity.CENTER_VERTICAL))
        l.addView(top)
        l.addView(TextClock(this).apply {
            format24Hour = "yyyy:MM:dd   HH:mm:ss"
            format12Hour = "yyyy:MM:dd   HH:mm:ss"
            textSize = 16f
            setTextColor(-1)
            gravity = Gravity.CENTER
        })
        val q = sp.getInt("quota", 65536)
        val status = text("GEO-Space  •  ${used / 1048576} / $q MB", 13f, if (used > limit()) 0xffff5555.toInt() else NEON)
        l.addView(status)
        val holder = ScrollView(this).apply { isFillViewport = true }
        // Keeps the keyboard closed until the search box is tapped.
        l.isFocusableInTouchMode = true
        l.addView(EditText(this).apply {
            hint = "Search apps"
            isSingleLine = true
            setText(query)
            setTextColor(-1)
            setHintTextColor(NEON)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    query = s.toString().trim()
                    fill(holder)
                }
            })
        })
        l.addView(holder, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = LinearLayout(this)
        fun tool(i: String, s: String, f: () -> Unit) = bar.addView(
            button(i, s, f), LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(3), dp(6), dp(3), 0) }
        )
        tool("add", "Add") { add() }
        tool("apps", "Multi run") { multiRun() }
        tool("bubble", "Menu") { menu() }
        l.addView(bar)
        setContentView(l)
        // Draw the cached list at once, then refresh off the UI thread.
        if (cache.isNotEmpty()) fill(holder)
        val load = ++homeLoad
        Thread {
            val tiles = loadTiles()
            runOnUiThread {
                if (load == homeLoad && !isDestroyed) {
                    cache = tiles
                    fill(holder)
                }
            }
            used = AppTools.totalUsed(this)
            runOnUiThread { status.text = "GEO-Space  •  ${used / 1048576} / $q MB" }
        }.start()
    }

    // ---------- launch ----------
    private fun loadingScreen(name: String, info: String, status: TextView) = column().apply {
        gravity = Gravity.CENTER
        addView(ImageView(this@Main).apply {
            setImageResource(R.drawable.falcon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Falcon OS"
        }, dp(160), dp(160))
        addView(text("GEO-Space", 28f, NEON))
        addView(text("FALCON OS", 22f, -1))
        addView(text(name, 16f, -1))
        addView(text(info, 12f, NEON))
        addView(status)
        addView(ProgressBar(this@Main, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }, LinearLayout.LayoutParams(dp(230), dp(8)).apply { topMargin = dp(18) })
    }

    private fun launch(a: VApp) {
        if (!App.engineReady) {
            msg("Virtual engine unavailable", App.engineError ?: "Restart GEO-Space and check the Crash log.")
            return
        }
        if (used > limit()) {
            msg("Storage limit", "Over the limit. Remove an app or raise the limit.")
            return
        }
        val phoneApp = try { packageManager.getApplicationInfo(a.pkg, 0) } catch (_: Exception) { null }
        if (android.os.Process.is64Bit() && phoneApp?.nativeLibraryDir?.endsWith("/arm") == true) {
            msg("32-bit app", "${label(a)} has only 32-bit code, so it cannot run in 64-bit GEO-Space on this phone.")
            return
        }
        if (cloneLaunchPending) return
        cloneLaunchPending = true
        sp.edit().putLong("used_${a.key}", System.currentTimeMillis()).apply()
        cloneLaunchPaused = false
        val token = ++launchToken
        val name = label(a)
        val status = text("Preparing…", 13f, NEON)
        val mode = Engines.mode(sp, a.key)
        val info = "${a.pkg}\nSpace ${a.userId + 1}  •  ${Engines.MODES[mode]}\nFalcon OS ${version()}  •  GEOCENTRIX-LK"
        setContentView(loadingScreen(name, info, status))

        fun fail(title: String, detail: String) {
            cloneLaunchPending = false
            cloneLaunchPaused = false
            home()
            msg(title, detail)
        }
        // Short delay so the Falcon OS screen is drawn before the app covers it.
        Handler(Looper.getMainLooper()).postDelayed({
            Thread {
                try {
                    try {
                        Store.ensureFolders(this)
                    } catch (t: Throwable) {
                        App.logThrowable("Create GEO-Space folders failed", t)
                    }
                    AppTools.repairIfStale(a)
                    // OBB source of truth = GEO-Space; push into engine before run
                    try { Store.syncObbToEngine(this, a.pkg, a.userId) } catch (t: Throwable) {
                        App.logThrowable("OBB sync before launch", t)
                    }
                    Engines.prepare(this, a, mode)
                    runOnUiThread {
                        if (token != launchToken || isFinishing || isDestroyed) return@runOnUiThread
                        try {
                            status.text = "Starting $name…"
                            App.log("Launch: ${a.pkg} space=${a.userId + 1}")
                            try { Notify.launch(this, label(a)) } catch (_: Throwable) {}
                            var started = BlackBoxCore.get().launchApk(a.pkg, a.userId)
                            if (!started) {
                                App.log("Launch retry: ${a.pkg}")
                                BlackBoxCore.get().stopPackage(a.pkg, a.userId)
                                started = BlackBoxCore.get().launchApk(a.pkg, a.userId)
                            }
                            if (!started) {
                                fail("Launch failed", "No launchable screen found for $name. Remove it and add it again.")
                                return@runOnUiThread
                            }
                            val isGame = listOfNotNull(phoneApp, a.info).any {
                                (Build.VERSION.SDK_INT >= 26 && it.category == android.content.pm.ApplicationInfo.CATEGORY_GAME) ||
                                    it.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME != 0
                            }
                            // Respects a status line that was switched off by hand.
                            if (isGame && overlayAccessGranted() && sp.getBoolean("stats", true)) {
                                val i = Intent(this, Bubble::class.java).putExtra("game", true)
                                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                            }
                            Handler(Looper.getMainLooper()).postDelayed({
                                if (token == launchToken && cloneLaunchPending && !cloneLaunchPaused &&
                                    !isFinishing && !isDestroyed && hasWindowFocus()) {
                                    fail("App did not open", "$name did not open. Check Menu → Crash log.")
                                }
                            }, 12_000)
                        } catch (t: Throwable) {
                            App.logThrowable("Launch failed: ${a.pkg}", t)
                            fail("Launch error", t.cause?.message ?: t.message ?: t.javaClass.name)
                        }
                    }
                } catch (t: Throwable) {
                    App.logThrowable("Launch prepare failed: ${a.pkg}", t)
                    runOnUiThread { fail("Launch error", t.message ?: t.javaClass.name) }
                }
            }.start()
        }, 300)
    }

    private fun multiRun() {
        val apps = AppTools.list()
        if (apps.isEmpty()) return msg("Multi run", "Add apps first.")
        if (!overlayAccessGranted()) return msg("Multi run", "Allow the floating window permission first (Menu → Permissions).")
        multi("Run together", Array(apps.size) { "${label(apps[it])} • Space ${apps[it].userId + 1}" }) { picked ->
            picked.forEachIndexed { n, i ->
                Handler(Looper.getMainLooper()).postDelayed({
                    try {
                        BlackBoxCore.get().launchApk(apps[i].pkg, apps[i].userId)
                    } catch (t: Throwable) {
                        App.logThrowable("Multi run failed: ${apps[i].pkg}", t)
                    }
                }, n * 3000L)
            }
        }
    }

    // ---------- long press ----------
    private fun appMenu(a: VApp) {
        val name = label(a)
        val netBlocked = sp.getBoolean("netblock_${a.key}", false)
        val rootOn = sp.getBoolean("root_${a.key}", false)
        val devOn = sp.getBoolean("devopts_${a.key}", false)
        val hidden = sp.getBoolean("hide_${a.key}", false)
        val items = arrayOf(
            "Open",
            "App info (storage, data, CPU, RAM, network)",
            "Permissions manager",
            "Internet block: " + if (netBlocked) "ON" else "OFF",
            "Root access (OS only): " + if (rootOn) "ON" else "OFF",
            "Developer options: " + if (devOn) "ON" else "OFF",
            "Engine / launch mode",
            "Game controls: " + if (GameTools.enabled(a.pkg)) "ON" else "OFF",
            "App hide / show: " + if (hidden) "HIDDEN" else "VISIBLE",
            "Add home screen shortcut",
            "Rename",
            "Change icon",
            "Reset name and icon",
            "Force stop",
            "Clear data",
            "Clear cache",
            "Remove",
            if (GameTools.cfg(a.pkg, "nowebfix").exists()) "Web page fix: OFF" else "Web page fix: ON",
            if (sp.getBoolean("pin_${a.key}", false)) "Unpin from top" else "Pin to top",
            "Compatibility check",
            "Move to folder"
        )
        appSheet(a, items) { w ->
            try {
                when (w) {
                    0 -> launch(a)
                    1 -> appInfo(a)
                    2 -> permissionsManager(a)
                    3 -> {
                        sp.edit().putBoolean("netblock_${a.key}", !netBlocked).apply()
                        Toast.makeText(this, if (!netBlocked) "Internet blocked for $name" else "Internet allowed for $name", Toast.LENGTH_SHORT).show()
                    }
                    4 -> {
                        sp.edit().putBoolean("root_${a.key}", !rootOn).apply()
                        Toast.makeText(this, if (!rootOn) "Root access flagged ON (Falcon OS only)" else "Root access OFF", Toast.LENGTH_SHORT).show()
                    }
                    5 -> {
                        sp.edit().putBoolean("devopts_${a.key}", !devOn).apply()
                        Toast.makeText(this, if (!devOn) "Developer options ON for clone" else "Developer options OFF", Toast.LENGTH_SHORT).show()
                    }
                    6 -> chooseMode(listOf(a))
                    7 -> {
                        if (GameTools.enabled(a.pkg)) GameTools.cfg(a.pkg, "on").delete()
                        else App.write(GameTools.cfg(a.pkg, "on"), "1")
                        BlackBoxCore.get().stopPackage(a.pkg, a.userId)
                        try {
                            val i = Intent(this, Bubble::class.java).putExtra("game", true)
                            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                        } catch (t: Throwable) {
                            App.logThrowable("Start bubble for game controls", t)
                        }
                        Toast.makeText(this, "Game controls updated — use floating 🎮 icon", Toast.LENGTH_LONG).show()
                    }
                    8 -> {
                        // App hide / show (password-protected list uses hide_ flags)
                        val nowHidden = !sp.getBoolean("hide_${a.key}", false)
                        if (nowHidden && Lock.isOn(this)) {
                            Lock.gate(this) {
                                sp.edit().putBoolean("hide_${a.key}", true).apply()
                                Toast.makeText(this, "$name hidden", Toast.LENGTH_SHORT).show()
                                home()
                            }
                        } else {
                            sp.edit().putBoolean("hide_${a.key}", nowHidden).apply()
                            Toast.makeText(this, if (nowHidden) "$name hidden" else "$name visible", Toast.LENGTH_SHORT).show()
                            home()
                        }
                    }
                    9 -> shortcut(a)
                    10 -> rename(a)
                    11 -> {
                        iconTarget = a.key
                        startActivityForResult(
                            Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 4
                        )
                    }
                    12 -> {
                        sp.edit().remove("name_${a.key}").apply()
                        iconFile(a.key).delete()
                        home()
                    }
                    13 -> BlackBoxCore.get().stopPackage(a.pkg, a.userId)
                    14 -> confirm("Clear all data of $name?") {
                        BlackBoxCore.get().clearPackage(a.pkg, a.userId)
                        home()
                    }
                    15 -> Thread {
                        AppTools.clearCache(a)
                        runOnUiThread { Toast.makeText(this, "Cache cleared", Toast.LENGTH_SHORT).show() }
                    }.start()
                    16 -> confirm("Remove $name from Falcon OS?") {
                        BlackBoxCore.get().uninstallPackageAsUser(a.pkg, a.userId)
                        sp.edit().remove("name_${a.key}").remove("folder_${a.key}")
                            .remove("netblock_${a.key}").remove("root_${a.key}").remove("devopts_${a.key}")
                            .remove("hide_${a.key}").apply()
                        iconFile(a.key).delete()
                        home()
                    }
                    17 -> {
                        val off = GameTools.cfg(a.pkg, "nowebfix")
                        if (off.exists()) off.delete() else App.write(off, "1")
                        BlackBoxCore.get().stopPackage(a.pkg, a.userId)
                    }
                    18 -> {
                        sp.edit().putBoolean("pin_${a.key}", !sp.getBoolean("pin_${a.key}", false)).apply()
                        cache = cache.sortedByDescending { sp.getBoolean("pin_${it.first.key}", false) }
                        home()
                    }
                    19 -> Thread {
                        val r = Compat.report(this, a)
                        runOnUiThread { if (!isFinishing) msg(name, r) }
                    }.start()
                    20 -> moveToFolder(a)
                }
            } catch (t: Throwable) {
                App.logThrowable("App menu failed: ${a.pkg}", t)
                msg("Error", t.message ?: t.javaClass.simpleName)
            }
        }
    }

    /** Per-clone permission on/off list (prefs + engine where available). */
    private fun permissionsManager(a: VApp) {
        val known = arrayOf(
            "INTERNET", "CAMERA", "RECORD_AUDIO", "ACCESS_FINE_LOCATION",
            "READ_CONTACTS", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE",
            "POST_NOTIFICATIONS", "BLUETOOTH", "ACCESS_WIFI_STATE"
        )
        val d = Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(appHeader(a))
            addView(text("Toggle permissions for this clone (Falcon OS).", 13f, NEON))
            known.forEach { perm ->
                val key = "perm_${a.key}_$perm"
                val on = sp.getBoolean(key, true)
                val row = text("${if (on) "✓" else "○"}  $perm", 14f, -1).apply {
                    background = glass()
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    setOnClickListener {
                        val now = !sp.getBoolean(key, true)
                        sp.edit().putBoolean(key, now).apply()
                        text = "${if (now) "✓" else "○"}  $perm"
                    }
                }
                addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            }
        }
        showGlass(d, box)
    }

    /** App name above the logo; package, version and ABI below it. */
    private fun appHeader(a: VApp) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(12), dp(8), dp(12), dp(8))
        addView(text(label(a), 18f, -1))
        addView(ImageView(this@Main).apply { setImageDrawable(icon(a)) }, dp(64), dp(64))
        addView(text(a.pkg, 12f, NEON))
        val meta = text("Version …", 12f, -1)
        addView(meta)
        Thread {
            val line = appMeta(a)
            runOnUiThread { meta.text = line }
        }.start()
    }

    private fun appMeta(a: VApp): String = try {
        val apk = a.info.sourceDir
        val ver = packageManager.getPackageArchiveInfo(apk, 0)?.versionName ?: "?"
        val abis = sortedSetOf<String>()
        val files = File(apk).parentFile?.listFiles()?.filter { it.name.endsWith(".apk") } ?: listOf(File(apk))
        files.forEach { f ->
            java.util.zip.ZipFile(f).use { z ->
                for (e in z.entries()) {
                    val p = e.name.split('/')
                    if (p.size > 2 && p[0] == "lib" && e.name.endsWith(".so")) abis.add(p[1])
                }
            }
        }
        "Version $ver  •  ${if (abis.isEmpty()) "No native code" else abis.joinToString()}"
    } catch (t: Throwable) {
        App.logThrowable("Read app version failed: ${a.pkg}", t)
        "Version / ABI not available"
    }

    private fun appSheet(a: VApp, items: Array<String>, onPick: (Int) -> Unit) {
        val d = Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(appHeader(a))
            items.forEachIndexed { n, s ->
                addView(text(s, 15f, -1).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = glass()
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    setOnClickListener { d.dismiss(); onPick(n) }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            }
        }
        showGlass(d, box)
    }

    private fun showGlass(d: Dialog, content: View) {
        d.setContentView(ScrollView(this).apply {
            background = GradientDrawable().apply {
                setColor(0xf2080808.toInt())
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), NEON)
            }
            addView(content)
        })
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
        d.show()
    }

    private fun appInfo(a: VApp) {
        val d = Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar)
        val stats = text("Measuring…", 14f, -1)
        fun measure() = Thread {
            val report = try {
                val mb = { n: Long -> "%.1f MB".format(n / 1048576.0) }
                "Package: ${a.pkg}\n" +
                    "App files: ${mb(AppTools.codeSize(a))}\nData: ${mb(AppTools.dataSize(a))}\n" +
                    "Cache: ${mb(AppTools.cacheSize(a))}\nShared / OBB: ${mb(AppTools.externalSize(a))}\n" +
                    "Internet block: ${if (sp.getBoolean("netblock_${a.key}", false)) "ON" else "OFF"}\n" +
                    "Root flag: ${if (sp.getBoolean("root_${a.key}", false)) "ON" else "OFF"}\n" +
                    AppTools.usage(a.pkg)
            } catch (t: Throwable) {
                App.logThrowable("App info failed", t)
                "Could not read app info."
            }
            runOnUiThread { stats.text = report }
        }.start()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(appHeader(a))
            addView(stats)
            addView(button("disk", "Clear cache") {
                Thread { AppTools.clearCache(a); measure() }.start()
            })
            addView(button("off", "Clear data") {
                confirm("Clear all data of ${label(a)}?") {
                    BlackBoxCore.get().clearPackage(a.pkg, a.userId)
                    measure()
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        showGlass(d, box)
        measure()
    }

    // ---------- top-right quick menu ----------
    private fun quickMenu(anchor: View) {
        val m = android.widget.PopupMenu(this, anchor)
        listOf("Restart Falcon OS", "Clear Falcon OS cache", "Restart app")
            .forEachIndexed { n, s -> m.menu.add(0, n, n, s) }
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                0 -> busy("Restart Falcon OS") {
                    AppTools.killAll(this)
                    cache = loadTiles()
                    "All cloned apps stopped and Falcon OS reloaded."
                }
                1 -> clearAllCache()
                2 -> confirm("Restart GEO Space? Running cloned apps will close.") { restartApp() }
            }
            true
        }
        m.show()
    }

    private fun restartApp() {
        Thread {
            try {
                AppTools.killAll(this)
            } catch (t: Throwable) {
                App.logThrowable("Stop before restart failed", t)
            }
            runOnUiThread {
                startActivity(Intent(this, Main::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }.start()
    }

    // ---------- install from GEO-Space/Apps ----------
    private fun geoApps() {
        Store.prepare(this)
        val files = listOf("Apps/APK", "Apps/APKS", "Apps/XAPK", "Downloads")
            .flatMap { Store.dir(this, it).listFiles()?.toList() ?: emptyList() }
            .filter { it.isFile && it.extension.lowercase() in setOf("apk", "apks", "xapk", "apkm") }
            .sortedBy { it.name.lowercase() }
        if (files.isEmpty()) return msg(
            "GEO-Space/Apps",
            "No files found. Put them in:\n${Store.root(this).path}/Apps/APK, APKS or XAPK"
        )
        pick("Falcon OS installer", Array(files.size) { "${files[it].name}  (${files[it].length() / 1048576} MB)" }) { i ->
            val f = files[i]
            confirm("Install ${f.name} inside Falcon OS?\nIt is not installed on your phone.") {
                work(f.name) { Importer.install(this, Uri.fromFile(f), 0, limit() - AppTools.totalUsed(this)) }
            }
        }
    }

    private fun rename(a: VApp) {
        val e = EditText(this).apply { setText(label(a)) }
        AlertDialog.Builder(this).setTitle("Rename").setView(e)
            .setPositiveButton("Save") { _, _ ->
                val n = e.text.toString().trim()
                if (n.isNotEmpty()) sp.edit().putString("name_${a.key}", n).apply()
                home()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun shortcut(a: VApp) {
        val open = Intent(this, Main::class.java).setAction(OPEN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("pkg", a.pkg).putExtra("uid", a.userId)
        val bmp = toBitmap(icon(a))
        if (Build.VERSION.SDK_INT >= 26) {
            val m = getSystemService(ShortcutManager::class.java)
            if (!m.isRequestPinShortcutSupported) return msg("Shortcut", "Your launcher does not support pinned shortcuts.")
            val s = ShortcutInfo.Builder(this, a.key).setShortLabel(label(a))
                .setIcon(Icon.createWithBitmap(bmp)).setIntent(open).build()
            m.requestPinShortcut(s, null)
        } else {
            sendBroadcast(Intent("com.android.launcher.action.INSTALL_SHORTCUT")
                .putExtra(Intent.EXTRA_SHORTCUT_INTENT, open)
                .putExtra(Intent.EXTRA_SHORTCUT_NAME, label(a))
                .putExtra(Intent.EXTRA_SHORTCUT_ICON, bmp))
        }
    }

    // ---------- add / import ----------
    private fun add() {
        pick("Add app", arrayOf("Clone installed apps", "Import APK / APKS / XAPK files", "Install from GEO-Space/Apps", "ⓘ  Folder info & setup guide")) { w ->
            when (w) {
                0 -> installed()
                1 -> chooseFiles()
                2 -> geoApps()
                else -> setupGuide()
            }
        }
    }

    private fun chooseFiles() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 2
        )
    }

    /** New apps always go into the single main space. Older clones in other spaces still show. */
    private fun chooseSpace(then: (Int) -> Unit) = then(0)

    private fun installed() {
        if (!App.engineReady) return msg("Virtual engine unavailable", App.engineError ?: "Check the Crash log.")
        AppPicker.show(this) { picked ->
            if (picked.isEmpty()) return@show
            chooseSpace { space ->
                batch("Clone", picked.map { app ->
                    val job: () -> InstallResult = {
                        var need = File(app.info.sourceDir).length()
                        app.info.splitSourceDirs?.forEach { need += File(it).length() }
                        if (AppTools.totalUsed(this) + need > limit()) throw java.io.IOException("Storage limit reached")
                        BlackBoxCore.get().installPackageAsUser(app.info.packageName, space)
                    }
                    app.label to job
                })
            }
        }
    }

    /** The one bundled engine; its launch modes are chosen here. */
    private fun engines() {
        val state = if (App.engineReady) "ready" else "not ready"
        AlertDialog.Builder(this)
            .setTitle("NewBlackbox engine: $state")
            .setItems(arrayOf("Launch mode for one app", "Launch mode for all apps", "Engine health check")) { _, w ->
                val apps = AppTools.list()
                when {
                    w == 2 -> engineHealth()
                    apps.isEmpty() -> msg("Engine", "Add apps first.")
                    w == 0 -> pick("Choose app", Array(apps.size) { "${label(apps[it])} • Space ${apps[it].userId + 1}" }) {
                        chooseMode(listOf(apps[it]))
                    }
                    else -> chooseMode(apps)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun chooseMode(apps: List<VApp>) = pick("Launch mode", Engines.MODES) { m ->
        val edit = sp.edit()
        apps.forEach { edit.putInt("mode_${it.key}", m) }
        edit.apply()
        Toast.makeText(this, Engines.MODES[m], Toast.LENGTH_SHORT).show()
    }


    private fun work(label: String, job: () -> InstallResult) = batch(label, listOf(label to job))

    /** Runs installs one after another and shows one summary. */
    private fun batch(title: String, jobs: List<Pair<String, () -> InstallResult>>) {
        if (!App.engineReady) return msg("Virtual engine unavailable", App.engineError ?: "Check the Crash log.")
        if (jobs.isEmpty()) return
        val progress = AlertDialog.Builder(this).setTitle(title).setMessage("Working…").setCancelable(false).show()
        Thread {
            val report = StringBuilder()
            jobs.forEachIndexed { n, (name, job) ->
                runOnUiThread { progress.setMessage("${n + 1} / ${jobs.size}: $name") }
                val line = try {
                    val r = job()
                    if (r.success) "✅ $name" else "❌ $name: ${r.msg}"
                } catch (t: Throwable) {
                    App.logThrowable("$title failed: $name", t)
                    "❌ $name: ${t.cause?.message ?: t.message ?: t.javaClass.simpleName}"
                }
                App.log(line)
                report.appendLine(line)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.dismiss()
                home()
                val ok = report.lines().count { it.startsWith("✅") }
                val fail = report.lines().count { it.startsWith("❌") }
                if (ok > 0) Toast.makeText(this, "✓ $ok installed to Falcon OS", Toast.LENGTH_LONG).show()
                if (fail > 0 && ok == 0) Toast.makeText(this, "✗ Install failed", Toast.LENGTH_LONG).show()
                msg(title, report.toString())
            }
        }.start()
    }

    private fun importFiles(uris: List<Uri>) {
        chooseSpace { space ->
            val names = uris.mapIndexed { n, u -> fileName(u, n) }
            if (uris.size > 1 && names.all { it.endsWith(".apk", true) } && names.any { Importer.isSplitName(it) }) {
                work("Split APK set") { Importer.installSet(this, uris.zip(names), space, limit() - AppTools.totalUsed(this)) }
                return@chooseSpace
            }
            batch("Import", uris.mapIndexed { n, u ->
                val job: () -> InstallResult = { Importer.install(this, u, space, limit() - AppTools.totalUsed(this)) }
                fileName(u, n) to job
            })
        }
    }

    private fun fileName(u: Uri, n: Int): String = try {
        contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "File ${n + 1}"
    } catch (_: Exception) {
        "File ${n + 1}"
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) return
        // The screen-lock check returns no data.
        if (requestCode == 5) return eraseAllData()
        if (data == null) return
        when (requestCode) {
            2 -> {
                val clip = data.clipData
                val uris = if (clip != null) List(clip.itemCount) { clip.getItemAt(it).uri } else listOfNotNull(data.data)
                if (uris.isNotEmpty()) importFiles(uris)
            }
            3 -> {
                val i = Intent(this, Recorder::class.java).putExtra("code", resultCode).putExtra("data", data)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                if (isPanel) finish() else moveTaskToBack(true)
            }
            6 -> {
                val i = Intent(this, Recorder::class.java)
                    .putExtra("code", resultCode).putExtra("data", data).putExtra("shot", true)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                if (isPanel) finish()
            }
            7 -> {
                val clip = data.clipData
                val uris = if (clip != null) List(clip.itemCount) { clip.getItemAt(it).uri } else listOfNotNull(data.data)
                var n = 0
                for (u in uris) {
                    val name = fileName(u, n++)
                    if (ShareBridge.importToShared(this, u, name) != null) n++
                }
                Toast.makeText(this, "Imported to Shared Folder", Toast.LENGTH_SHORT).show()
            }
            4 -> {
                val key = iconTarget ?: return
                val uri = data.data ?: return
                try {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
                    val o = BitmapFactory.Options().apply {
                        inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 256)
                    }
                    val b = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }!!
                    val f = iconFile(key)
                    f.parentFile!!.mkdirs()
                    FileOutputStream(f).use { Bitmap.createScaledBitmap(b, 192, 192, true).compress(Bitmap.CompressFormat.PNG, 100, it) }
                    home()
                } catch (t: Throwable) {
                    App.logThrowable("Set custom icon failed", t)
                    msg("Icon", "That image could not be used.")
                }
            }
        }
    }

    // ---------- widgets ----------
    private fun button(icon: String, label: String, action: () -> Unit): TextView {
        val t = text(label, 13f, NEON).apply {
            background = glass()
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val id = resources.getIdentifier(icon, "drawable", packageName)
        if (id != 0) {
            val d = getDrawable(id)!!
            d.setBounds(0, 0, dp(22), dp(22))
            t.setCompoundDrawables(d, null, null, null)
            t.compoundDrawablePadding = dp(6)
        }
        t.setOnClickListener { v ->
            v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(60).withEndAction {
                v.scaleX = 1f
                v.scaleY = 1f
                action()
            }
        }
        return t
    }

    private fun pick(title: String, items: Array<String>, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(items) { _, w -> onPick(w) }.show()
    }

    private fun multi(title: String, items: Array<String>, onDone: (List<Int>) -> Unit) {
        val on = BooleanArray(items.size)
        AlertDialog.Builder(this).setTitle(title)
            .setMultiChoiceItems(items, on) { _, i, c -> on[i] = c }
            .setPositiveButton("OK") { _, _ -> onDone(items.indices.filter { on[it] }) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun confirm(q: String, yes: () -> Unit) {
        AlertDialog.Builder(this).setMessage(q).setPositiveButton("Yes") { _, _ -> yes() }
            .setNegativeButton("Cancel", null).show()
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

    // ---------- Falcon menu: 4-column cards + close ----------
    private fun menuItems(): List<Triple<String, String, () -> Unit>> = listOf(
            Triple("apps", "Clone apps", { installed() }),
            Triple("file", "Import files", { chooseFiles() }),
            Triple("file", "Auto import GEO-Space", { AutoImport.scan(this); Toast.makeText(this, "Scanning GEO-Space folders…", Toast.LENGTH_SHORT).show() }),
            Triple("apps", "Multi run", { multiRun() }),
            Triple("apps", "Update clones", { updateClones() }),
            Triple("chip", "Task manager", { taskManager() }),
            // Google Play removed fully — installs use engine / APK import only
            Triple("disk", "GEO folder", { folder() }),
            Triple("disk", "Storage", { storage() }),
            Triple("style", "OS style", { styles() }),
            Triple("apps", "Sort apps", { sortApps() }),
            Triple("bolt", "Power mode", { mode() }),
            Triple("rotate", "Rotate", { orientation() }),
            Triple("sound", "Sound", { sound() }),
            Triple("net", "Network", { network() }),
            Triple("style", "Display", { go(Settings.ACTION_DISPLAY_SETTINGS) }),
            Triple("gear", "Device settings", { go(Settings.ACTION_SETTINGS) }),
            Triple("bubble", "Float button", { floating() }),
            Triple("shot", "Screenshot", { shot() }),
            Triple("file", "Record", { record() }),
            Triple("gear", "Permissions", { accessSummary() }),
            Triple("bolt", "Boot start", { toggleBootAutoStart() }),
            Triple("chip", "Engine", { engines() }),
            Triple("chip", "Device info", { deviceInfo() }),
            Triple("log", "Crash log", { msg("Last 30 lines", App.read(File(App.dir, "log.txt"))) }),
            Triple("file", "Export report", { shareDiagnostics() }),
            Triple("disk", "Shared Folder", { openSharedFolder() }),
            Triple("disk", "Private Storage", { openPrivateStorage() }),
            Triple("apps", "Hidden apps", { showHiddenApps() }),
            Triple("gear", "App lock", { Lock.setup(this) }),
            Triple("off", "Kill all apps", { killAllApps() }),
            Triple("disk", "Clear all cache", { clearAllCache() }),
            Triple("off", "Clear all data", { clearAllData() }),
            Triple("chip", "Status", { showStatus() }),
            Triple("chip", "Status overlay settings", { statusOverlaySettings() }),
            Triple("gear", "Add-on modules", { modulesMenu() }),
            Triple("gear", "Wireless debug / Shizuku", { Modules.wirelessDebug(this) }),
            Triple("off", "Minimize", { if (isPanel) finish() else moveTaskToBack(true); Unit })
        )

    private fun menu() {
        val d = Dialog(this, android.R.style.Theme_Material_NoActionBar)
        val items = menuItems()
        val box = column()
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(text("FALCON CONTROL CENTER", 18f, -1), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text("✕", 24f, -1).apply {
            background = glass()
            contentDescription = "Close"
            setOnClickListener { d.dismiss() }
        }, dp(44), dp(44))
        box.addView(header)
        box.addView(grid(items.map { (i, s, f) ->
            val id = resources.getIdentifier(i, "drawable", packageName)
            card(s, getDrawable(if (id != 0) id else R.drawable.apps)!!, 30) { d.dismiss(); f() }
        }))
        d.setContentView(ScrollView(this).apply {
            setBackgroundColor(BG)
            addView(box)
        })
        d.window?.decorView?.systemUiVisibility = 5894
        d.show()
    }

    private fun updateClones() {
        Thread {
            val old = Compat.outdated(this)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (old.isEmpty()) msg("Update clones", "All clones match the apps on this phone.")
                else batch("Update clones", old.map { a ->
                    val job: () -> InstallResult = {
                        BlackBoxCore.get().stopPackage(a.pkg, a.userId)
                        BlackBoxCore.get().installPackageAsUser(a.pkg, a.userId)
                    }
                    "${label(a)} (Space ${a.userId + 1})" to job
                })
            }
        }.start()
    }

    private fun taskManager() {
        Thread {
            val running = AppTools.list().distinctBy { it.pkg }
                .map { it to AppTools.usage(it.pkg) }.filter { it.second != "Not running" }
            val ram = AppTools.deviceRam(this)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (running.isEmpty()) msg("Task manager", "No cloned apps running.\nRAM: $ram")
                else pick("Tap to stop • RAM $ram", Array(running.size) { "${label(running[it].first)}\n${running[it].second}" }) { i ->
                    val pkg = running[i].first.pkg
                    AppTools.list().filter { it.pkg == pkg }.forEach { BlackBoxCore.get().stopPackage(pkg, it.userId) }
                }
            }
        }.start()
    }

    private fun busy(title: String, job: () -> String) {
        val progress = AlertDialog.Builder(this).setTitle(title).setMessage("Working…").setCancelable(false).show()
        Thread {
            val result = try {
                job()
            } catch (t: Throwable) {
                App.logThrowable("$title failed", t)
                "Failed: ${t.message ?: t.javaClass.simpleName}"
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.dismiss()
                home()
                msg(title, result)
            }
        }.start()
    }

    private fun killAllApps() = busy("Kill all apps") {
        AppTools.killAll(this)
        "All cloned apps stopped."
    }

    private fun clearAllCache() = busy("Clear all cache") {
        AppTools.clearAllCache(this)
        "Cache cleared. Logins and data are kept."
    }

    private fun clearAllData() = confirm("Erase ALL data and logins of EVERY cloned app? This cannot be undone.") {
        val guard = getSystemService(android.app.KeyguardManager::class.java)
        @Suppress("DEPRECATION")
        val ask = guard.createConfirmDeviceCredentialIntent("Clear all data", "Confirm your screen lock")
        if (ask != null) startActivityForResult(ask, 5)
        else msg("Screen lock needed", "Set a PIN, pattern or password on this phone first.")
    }

    private fun eraseAllData() = busy("Clear all data") {
        val failed = AppTools.clearAllData(this)
        if (failed.isEmpty()) "All app data cleared." else "Failed: ${failed.joinToString()}"
    }

    private fun showStatus() = busy("Falcon-Os status") { AppTools.status(this) }

    private fun statusOverlaySettings() {
        val lines = App.read(File(App.dir, "status_lines.txt")).toIntOrNull()?.coerceIn(2, 4) ?: 3
        val alpha = App.read(File(App.dir, "status_alpha_default.txt")).toIntOrNull()?.coerceIn(15, 95) ?: 55
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
        val lineLabel = TextView(this).apply { text = "Lines: $lines (2–4)"; setTextColor(0xffffffff.toInt()) }
        val lineBar = SeekBar(this).apply {
            max = 2; progress = lines - 2
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    lineLabel.text = "Lines: ${p + 2} (2–4)"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val alphaLabel = TextView(this).apply { text = "Background transparency: $alpha% (25 mid / 75 solid)"; setTextColor(0xffffffff.toInt()) }
        val alphaBar = SeekBar(this).apply {
            max = 80; progress = (alpha - 15).coerceIn(0, 80)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    alphaLabel.text = "Background transparency: ${p + 15}% (25 mid / 75 solid)"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        box.addView(lineLabel); box.addView(lineBar); box.addView(alphaLabel); box.addView(alphaBar)
        box.addView(TextView(this).apply {
            text = "\n• Drag overlay to move (position saved per app)\n• Tap overlay = full black / mid transparent\n• Shows FPS, ↓↑ KB/s, ping, CPU/GPU temp, power, app data"
            setTextColor(0xff00bfff.toInt()); textSize = 12f
        })
        AlertDialog.Builder(this).setTitle("Status overlay settings")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                App.write(File(App.dir, "status_lines.txt"), (lineBar.progress + 2).toString())
                App.write(File(App.dir, "status_alpha_default.txt"), (alphaBar.progress + 15).toString())
                // also as package-agnostic default key used when cfg missing
                Toast.makeText(this, "Saved — reopen game / overlay to apply", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("Reset position") { _, _ ->
                Toast.makeText(this, "Per-app position clears when that app's status_x/y files are removed", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Close", null).show()
    }

    private fun modulesMenu() {
        val lines = Modules.statusLines(this)
        val titles = Modules.ADDONS.map { it.title }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Add-on modules")
            .setMessage(lines)
            .setItems(titles) { _, w -> Modules.openAddon(this, Modules.ADDONS[w].id) }
            .setNegativeButton("Close", null).show()
    }

    private fun runExtra(i: Intent) {
        val action = i.getStringExtra("action")
        val status = i.getBooleanExtra("status", false)
        val openMenu = i.getBooleanExtra("menu", false)
        i.removeExtra("action")
        i.removeExtra("status")
        i.removeExtra("menu")
        if (action == null && !status && !openMenu) return
        // Actions from the floating button still respect the app lock.
        Lock.gate(this) {
            when {
                action != null -> menuItems().firstOrNull { it.second == action }?.third?.invoke()
                status -> showStatus()
                else -> menu()
            }
        }
    }

    private fun deviceInfo() = msg(
        "Device info",
        "${Build.MANUFACTURER} ${Build.MODEL}\nAndroid ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "CPU: ${Build.SUPPORTED_ABIS.joinToString()}\n" +
            "GEO-Space build: ${if (android.os.Process.is64Bit()) "64-bit" else "32-bit"}\n" +
            "RAM: ${AppTools.deviceRam(this)}\nVersion: ${version()}"
    )

    private fun setupGuide() {
        Store.prepare(this)
        val found = Store.dir(this, "Imports").listFiles()?.count {
            it.extension.lowercase() in listOf("apk", "apks", "xapk", "apkm")
        } ?: 0
        AlertDialog.Builder(this)
            .setTitle("Folder info & setup guide")
            .setMessage(
                "Folder:\n${Store.root(this).path}\n\nFiles waiting in Imports: $found\n\n" +
                    "1. Copy your APK / APKS / XAPK files into the Imports folder.\n" +
                    "2. Tap Open folder below, then Import from folder.\n" +
                    "3. Choose a Space.\n4. Tap the app on the home page to run it.\n\n" +
                    "Split APKs: use Add → Import and select the base APK and all its splits together.\n\n" +
                    "32-bit only apps cannot run on a 64-bit phone."
            )
            .setPositiveButton("Open folder") { _, _ -> folder() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun folder() {
        Store.prepare(this)
        val root = Store.root(this)
        val apks = Store.dir(this, "Imports").listFiles()?.filter {
            it.isFile && it.extension.lowercase() in listOf("apk", "apks", "xapk", "apkm")
        }.orEmpty()
        val obbCount = try {
            Store.obbRoot(this).walkTopDown().count { it.isFile && it.name.endsWith(".obb", true) }
        } catch (_: Throwable) { 0 }
        val msg = buildString {
            appendLine(root.path)
            appendLine()
            appendLine("Android/data/  – app data")
            appendLine("Android/obb/   – OBB files ($obbCount)")
            appendLine("Apps/APK|APKS|XAPK|APKM|IPA|EXE|ISO")
            appendLine("Downloads/  Shared/  Private/  Hides/")
            appendLine()
            appendLine("Put APK / APKS / XAPK in Imports (${apks.size} found).")
        }
        val dialog = AlertDialog.Builder(this).setTitle("GEO-Space folder")
            .setMessage(msg)
            .setNegativeButton("Close", null)
        if (apks.isNotEmpty()) dialog.setPositiveButton("Import from folder") { _, _ ->
            multi("Imports", Array(apks.size) { apks[it].name }) { picked -> importFiles(picked.map { Uri.fromFile(apks[it]) }) }
        }
        dialog.show()
    }

    private fun openSharedFolder() {
        Store.prepare(this)
        val dir = Store.shared(this)
        val open = {
            val files = dir.listFiles()?.sortedBy { it.name.lowercase() }.orEmpty()
            val labels = mutableListOf("📥 Import from primary (file picker)", "📂 Open folder path")
            val acts = mutableListOf<() -> Unit>(
                {
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 7
                    )
                },
                { msg("Shared path", dir.path) }
            )
            for (f in files) {
                labels.add(f.name + if (f.isDirectory) "/" else "")
                acts.add {
                    AlertDialog.Builder(this).setTitle(f.name)
                        .setItems(arrayOf("Open / view", "Share to primary apps", "Export to Downloads", "Delete")) { _, c ->
                            when (c) {
                                0 -> try {
                                    startActivity(Intent.createChooser(
                                        Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(f), "*/*")
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), f.name))
                                } catch (t: Throwable) { Toast.makeText(this, t.message, Toast.LENGTH_SHORT).show() }
                                1 -> ShareBridge.shareOut(this, f)
                                2 -> {
                                    val d = ShareBridge.exportToPrimaryDownloads(this, f)
                                    Toast.makeText(this, if (d != null) "→ ${d.path}" else "Export failed", Toast.LENGTH_LONG).show()
                                }
                                3 -> { f.delete(); Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show() }
                            }
                        }.show()
                }
            }
            AlertDialog.Builder(this).setTitle("Shared Folder")
                .setMessage("Primary ↔ Falcon OS\n${dir.path}")
                .setItems(labels.toTypedArray()) { _, w -> acts[w]() }
                .setNegativeButton("Close", null).show()
        }
        if (Lock.isOn(this)) Lock.gate(this) { open() } else open()
    }

    private fun openPrivateStorage() {
        Store.prepare(this)
        val dir = Store.privateStorage(this)
        val run = {
            val vaults = PrivateVault.listVaults(this)
            val plain = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".vault") && !it.name.startsWith(".") }?.sortedBy { it.name.lowercase() }.orEmpty()
            val labels = mutableListOf<String>()
            val actions = mutableListOf<() -> Unit>()
            labels.add("🔐 Encrypt a file from Shared…")
            actions.add {
                val shared = Store.shared(this).listFiles()?.filter { it.isFile }.orEmpty()
                if (shared.isEmpty()) msg("Encrypt", "Put a file in Shared Folder first.")
                else AlertDialog.Builder(this).setTitle("Encrypt from Shared")
                    .setItems(Array(shared.size) { shared[it].name }) { _, w ->
                        try {
                            val out = PrivateVault.encryptFile(this, shared[w])
                            Toast.makeText(this, "Encrypted → ${out.name}", Toast.LENGTH_LONG).show()
                        } catch (t: Throwable) {
                            msg("Encrypt failed", t.message ?: "?")
                        }
                    }.setNegativeButton("Cancel", null).show()
            }
            for (v in vaults) {
                labels.add("🔓 ${v.name}")
                actions.add {
                    try {
                        val dest = File(cacheDir, v.name.removeSuffix(".vault"))
                        PrivateVault.decryptFile(this, v, dest)
                        ShareBridge.shareOut(this, dest)
                        Toast.makeText(this, "Decrypted (share sheet)", Toast.LENGTH_SHORT).show()
                    } catch (t: Throwable) {
                        msg("Decrypt failed", t.message ?: "Wrong lock / corrupt")
                    }
                }
            }
            for (p in plain) {
                labels.add("📄 ${p.name}")
                actions.add {
                    AlertDialog.Builder(this).setTitle(p.name)
                        .setItems(arrayOf("Encrypt to vault", "Share out", "Delete")) { _, c ->
                            when (c) {
                                0 -> try {
                                    PrivateVault.encryptFile(this, p); p.delete()
                                    Toast.makeText(this, "Encrypted", Toast.LENGTH_SHORT).show()
                                } catch (t: Throwable) { msg("Error", t.message ?: "?") }
                                1 -> ShareBridge.shareOut(this, p)
                                2 -> { p.delete(); Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show() }
                            }
                        }.show()
                }
            }
            if (labels.size == 1) labels.add("(no vault files yet)")
            AlertDialog.Builder(this).setTitle("Private Storage (AES vault)")
                .setMessage("${dir.path}\nFingerprint: ${PrivateVault.fingerprint(this)}")
                .setItems(labels.toTypedArray()) { _, w -> if (w < actions.size) actions[w]() }
                .setNegativeButton("Close", null).show()
        }
        if (Lock.isOn(this)) Lock.gate(this) { run() }
        else {
            msg("Private Storage", "Set an App lock first (Menu → App lock). Vault uses your lock PIN as the key.\n\n${dir.path}")
        }
    }

    private fun showHiddenApps() {
        val all = AppTools.list().filter { sp.getBoolean("hide_${it.key}", false) }
        if (all.isEmpty()) return msg("Hidden apps", "No hidden apps.")
        val run = {
            val labels = Array(all.size) { label(all[it]) }
            AlertDialog.Builder(this).setTitle("Hidden apps (${all.size})")
                .setItems(labels) { _, w ->
                    val a = all[w]
                    AlertDialog.Builder(this).setTitle(label(a))
                        .setItems(arrayOf("Show (unhide)", "Open", "Remove hide + open menu")) { _, c ->
                            when (c) {
                                0 -> {
                                    sp.edit().putBoolean("hide_${a.key}", false).apply()
                                    Thread { cache = loadTiles(); runOnUiThread { home() } }.start()
                                    Toast.makeText(this, "Visible again", Toast.LENGTH_SHORT).show()
                                }
                                1 -> launch(a)
                                2 -> {
                                    sp.edit().putBoolean("hide_${a.key}", false).apply()
                                    Thread { cache = loadTiles(); runOnUiThread { home(); appMenu(a) } }.start()
                                }
                            }
                        }.setNegativeButton("Close", null).show()
                }.setNegativeButton("Close", null).show()
        }
        if (Lock.isOn(this)) Lock.gate(this) { run() } else run()
    }

    private fun styles() = pick("OS style", STYLES) { sp.edit().putInt("style", it).apply(); home() }

    private fun mode() = pick(
        "Falcon power mode",
        arrayOf(
            "Performance (Always-on display / sustained perf)",
            "Eco / Normal",
            "Light (battery save, no animations)"
        )
    ) {
        sp.edit()
            .putInt("power_mode", it)
            .putBoolean("perf", it == 0)
            .putBoolean("light", it == 2)
            .apply()
        applyPrefs()
        msg(
            "Mode set",
            when (it) {
                0 -> "Performance: sustained performance + screen preference"
                2 -> "Light: battery save, animations reduced"
                else -> "Eco: normal balanced mode"
            }
        )
    }

    private fun orientation() = pick("Orientation", arrayOf("Auto", "Sensor", "Portrait", "Landscape")) {
        sp.edit().putInt("rot", intArrayOf(-1, 10, 1, 0)[it]).apply()
        applyPrefs()
    }

    private fun sound() {
        val a = getSystemService(AUDIO_SERVICE) as AudioManager
        pick("Media volume", arrayOf("Volume slider", "Mute", "Unmute")) { w ->
            try {
                a.adjustStreamVolume(3, if (w == 0) 0 else if (w == 1) -100 else 100, 1)
            } catch (t: SecurityException) {
                App.logThrowable("Volume change blocked", t)
                Toast.makeText(this, "Blocked by Do Not Disturb", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun storage() = pick("Storage limit", arrayOf("500 MB", "1 GB", "2 GB", "4 GB", "Custom")) { w ->
        if (w < 4) {
            sp.edit().putInt("quota", intArrayOf(500, 1024, 2048, 4096)[w]).apply()
            home()
            return@pick
        }
        val e = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            hint = "MB"
        }
        AlertDialog.Builder(this).setTitle("Custom MB").setView(e)
            .setPositiveButton("OK") { _, _ ->
                e.text.toString().toIntOrNull()?.takeIf { it > 0 }?.let { sp.edit().putInt("quota", it).apply() }
                home()
            }.show()
    }

    private fun network() = pick("Network", arrayOf("Wi-Fi", "Mobile data", "VPN", "Private DNS / Network", "Location")) { w ->
        go(arrayOf(
            Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_DATA_ROAMING_SETTINGS, "android.settings.VPN_SETTINGS",
            Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_LOCATION_SOURCE_SETTINGS
        )[w])
    }

    private fun record() {
        if (Recorder.running) {
            stopService(Intent(this, Recorder::class.java))
            Toast.makeText(this, "Recording stopped", Toast.LENGTH_SHORT).show()
        } else {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(mpm.createScreenCaptureIntent(), 3)
        }
    }

    private fun floating() {
        // Floating button + game-control icon (overlay)
        if (!overlayAccessGranted()) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } else {
            val i = Intent(this, Bubble::class.java)
            if (!stopService(i)) {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            }
        }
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
            manager.createNotificationChannel(
                NotificationChannel("falcon", "Falcon OS", NotificationManager.IMPORTANCE_DEFAULT)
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

    private fun engineHealth() {
        val mem = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mem)
        val installed = if (App.engineReady) AppTools.list().size.toString() else "unavailable"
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
            append("Storage used: ").append(used / 1048576).append(" MB / ").append(sp.getInt("quota", 65536)).append(" MB\n")
            append("Crash log: ").append(if (File(App.dir, "log.txt").exists()) "available" else "empty")
        }
        App.log("Engine health checked: $state")
        msg("GEO-Space engine health", report)
    }

    private fun shareDiagnostics() {
        AlertDialog.Builder(this)
            .setTitle("Export diagnostics?")
            .setMessage("The report includes Android/device details, virtual-engine status, installed virtual-app count local crash logs and the system log of your cloned apps. Review it before sharing; logs may contain app names, file paths, web addresses or account details.")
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
                        appendLine("Virtual apps: ${if (App.engineReady) AppTools.list().size else "unavailable"}")
                        appendLine("RAM available: ${mem.availMem / 1048576} / ${mem.totalMem / 1048576} MB")
                        appendLine("\n--- Local crash log ---\n")
                        appendLine(App.read(File(App.dir, "log.txt")))
                        appendLine("\n--- System log of GEO-Space and cloned apps ---\n")
                        appendLine(systemLog())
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

    
    /** Android only returns this app's own entries, which include crashes of cloned apps. */
    private fun systemLog(): String = try {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "1500", "*:W"))
        p.inputStream.bufferedReader().use { it.readText() }.takeLast(60_000)
    } catch (t: Throwable) {
        "Not available: ${t.message}"
    }

    private fun about() {
        val body = buildString {
            appendLine("GEO Space  •  Falcon OS")
            appendLine("Version ${version()}")
            appendLine()
            appendLine("Company / community: GEOCENTRIX-LK")
            appendLine("Owner: BIG BOSS")
            appendLine()
            appendLine("Virtual engine: NewBlackbox (BlackBox family)")
            appendLine("Work Profile: not used")
            appendLine("Google Play: removed — APK / engine install only")
            appendLine()
            appendLine("Storage folder: GEO-Space (internal + external)")
            appendLine()
            appendLine("Power modes: Performance · Eco · Light")
            appendLine("Floating button: assistant menu (overlay)")
            appendLine("Privacy: app lock + biometric")
            appendLine()
            appendLine("Package: $packageName")
        }
        val tv = TextView(this).apply {
            text = body
            textSize = 14f
            setTextColor(0xffe8f0ff.toInt())
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = glass()
        }
        AlertDialog.Builder(this)
            .setTitle("About")
            .setView(tv)
            .setPositiveButton("Engine") { _, _ -> engines() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun shot() {
        if (Recorder.running) {
            Toast.makeText(this, "Stop recording first", Toast.LENGTH_SHORT).show()
            return
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(mpm.createScreenCaptureIntent(), 6)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // block accidental exit of virtual host
    }
}

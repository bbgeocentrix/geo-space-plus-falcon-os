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
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.entity.pm.InstallResult
import java.io.File
import java.io.FileOutputStream

/** GEO-Space + Falcon OS host (Kotlin). Falcon OS virtual space — no work profile. */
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
        private const val REQ_ADDON_APK = 8
        /** Titles of menuItems(), shown in the floating button list. */
        val SETTINGS = arrayOf("Clone apps", "Import files", "Multi run", "Task manager", "GEO folder", "Storage", "OS style", "Sort apps", "Power mode", "Performance", "Rotate", "Sound", "Network", "Notifications", "Intents", "Display", "Device settings", "Record", "Permissions", "Boot start", "Engine", "Device info", "Crash log", "Export report", "App lock", "Kill all apps", "Clear all cache", "Clear all data", "Status", "Minimize", "Shared Folder", "Private Storage", "Hidden apps")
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
        } else if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            // Shared into GEO-Space from primary apps: files -> Shared Folder,
            // .apk/.apks/.xapk -> Falcon OS import.
            ready = true
            home()
            handleShareIntent(intent)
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
        // v3.26 modes: 0=Ultra Performance, 1=Balanced, 2=Battery Saver, 3=Light.
        // Old installs used 2=Light; migrate that once to the new Light index.
        val migrated = if (sp.getBoolean("light", false) && mode == 2 && !sp.contains("pm_v326")) 3 else mode
        if (migrated != mode) sp.edit().putInt("power_mode", migrated).apply()
        sp.edit().putBoolean("pm_v326", true).apply()
        val perf = migrated == 0
        val light = migrated == 2 || migrated == 3
        sp.edit().putBoolean("perf", perf).putBoolean("light", light).apply()
        if (perf) window.addFlags(128) else window.clearFlags(128)
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                Window::class.java.getMethod("setSustainedPerformanceMode", Boolean::class.javaPrimitiveType)
                    .invoke(window, perf)
            } catch (_: Exception) {
            }
        }
        // Battery Saver / Light: disable transition animations where possible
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
        if (size >= 18f) {
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            letterSpacing = 0.06f
            setShadowLayer(dp(8).toFloat(), 0f, 0f, 0x8800BFFF.toInt())
            FalconFx.on = sp.getInt("power_mode", 1) < 2
            FalconFx.type(this, s)
        }
    }

    private fun netMenu() = pick("Network", arrayOf(
        "Network tools",
        "Custom DNS / dual DNS (primary + backup)",
        "Custom DNS off"
    )) { w ->
        when (w) {
            0 -> network()
            1 -> askDns()
            else -> startService(Intent(this, DnsVpn::class.java)) // empty → stop
        }
    }

    private fun askDns() {
        val allow = android.net.VpnService.prepare(this)
        if (allow != null) {
            FalconTheme.toast(this, "Allow the VPN request, then open Custom DNS again")
            startActivityForResult(allow, 7711)
            return
        }
        val box = android.widget.EditText(this).apply {
            setText(sp.getString("dns", "1.1.1.1 8.8.8.8"))
            hint = "1.1.1.1 8.8.8.8"
        }
        FalconTheme.showModern(this) { b ->
            b.setTitle("Dual DNS (primary + backup IP)").setView(box)
                .setMessage("Enter 1–2 IPv4 addresses. DNS-only VPN; other traffic and system VPNs stay available.")
                .setPositiveButton("Start dual DNS") { _, _ ->
                    val list = box.text.toString().trim().split(Regex("[ ,]+")).filter { it.isNotEmpty() }.take(2)
                    val ok = list.isNotEmpty() && list.all { ip ->
                        val p = ip.split(".")
                        p.size == 4 && p.all { (it.toIntOrNull() ?: -1) in 0..255 }
                    }
                    if (ok) {
                        sp.edit().putString("dns", list.joinToString(" ")).apply()
                        startService(Intent(this, DnsVpn::class.java).putExtra("dns", list.toTypedArray()))
                        FalconTheme.toast(this, "Dual DNS on: ${list.joinToString(" + ")}")
                    } else FalconTheme.toast(this, "Invalid IP address")
                }.setNegativeButton("Cancel", null)
        }
    }

    private fun glass(): Drawable = FalconFx.surface(resources.displayMetrics.density).also { FalconFx.on = sp.getInt("power_mode", 1) < 2 }

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(16), dp(12), dp(12))
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF0E1838.toInt(), BG, BG)
        )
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
        // v3.29 smooth/fast: Ultra opens fast; Battery/Light skips the bar animation.
        val pm0 = try { sp.getInt("power_mode", 1) } catch (_: Throwable) { 1 }
        val splashMs = when (pm0) { 0 -> 700L; 2, 3 -> 1100L; else -> 1200L }
        if (pm0 == 2 || pm0 == 3) bar.progress = 1000
        else android.animation.ObjectAnimator.ofInt(bar, "progress", 0, 1000).setDuration(splashMs).start()
        // Warm the app list while the splash is visible so home opens at once.
        // Guarded (v3.25.1): a slow/failing engine list must never kill startup;
        // home() loads tiles again off the UI thread when the cache is empty.
        Thread {
            try { cache = loadTiles() } catch (t: Throwable) { App.logThrowable("Splash warm load failed", t) }
        }.start()
        Handler(Looper.getMainLooper()).postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            ready = true
            try { Store.ensureFolders(this) } catch (_: Throwable) {}
            // v3.25.1: home screen must always open even if engine/list fails.
            try { if (!cloneLaunchPending) home() } catch (t: Throwable) {
                App.logThrowable("home() failed at startup", t)
                try { msg("GEO-Space", "Home failed to load (${t.message}). Open Menu → Crash log, then reopen the app.") } catch (_: Throwable) {}
            }
            try { checkStartupAccess() } catch (t: Throwable) { App.logThrowable("checkStartupAccess failed", t) }
            if (!App.engineReady) {
                msg(
                    "Virtual engine not ready",
                    App.engineError ?: "Falcon OS initialization did not complete. Open Menu → Crash log."
                )
            }
            try { runExtra(intent) } catch (t: Throwable) { App.logThrowable("runExtra at startup failed", t) }
        }, splashMs)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        when {
            i.action == OPEN -> Lock.gate(this) { openShortcut(i) }
            i.action == Intent.ACTION_SEND || i.action == Intent.ACTION_SEND_MULTIPLE -> handleShareIntent(i)
            else -> runExtra(i)
        }
    }

    /** Primary -> Falcon OS share: APK bundles import, everything else -> Shared. */
    private fun handleShareIntent(i: Intent) {
        val uris = mutableListOf<Uri>()
        if (i.action == Intent.ACTION_SEND_MULTIPLE) {
            @Suppress("DEPRECATION")
            i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
        } else {
            @Suppress("DEPRECATION")
            (i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris.add(it) }
        }
        if (uris.isEmpty()) return
        val apks = uris.filter { u ->
            val n = fileName(u, 0).lowercase()
            n.endsWith(".apk") || n.endsWith(".apks") || n.endsWith(".xapk") || n.endsWith(".apkm")
        }
        val others = uris - apks.toSet()
        for (u in others) {
            try { ShareBridge.importToShared(this, u, fileName(u, 0)) } catch (t: Throwable) {
                App.logThrowable("Share intent import failed", t)
            }
        }
        if (others.isNotEmpty()) {
            FalconTheme.toast(this, "${others.size} file(s) -> Shared Folder")
        }
        if (apks.isNotEmpty()) importFiles(apks)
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
            Updates.check(this, false)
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

    private fun limit() = sp.getInt("quota", 1024) * 1048576L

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
            val ic = icon.mutate()
            ic.setBounds(0, 0, dp(iconDp), dp(iconDp))
            setCompoundDrawables(null, ic, null, null)
            compoundDrawablePadding = dp(4)
            setPadding(dp(4), dp(10), dp(4), dp(6))
            setOnClickListener { click() }
        }

    private fun grid(cards: List<View>): GridLayout {
        val g = GridLayout(this).apply { columnCount = 4 }
        val w = (resources.displayMetrics.widthPixels - dp(24)) / 4
        for ((n, v) in cards.withIndex()) {
            if (FalconFx.on) v.alpha = 0f
            if (FalconFx.on) v.translationY = dp(18).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(minOf(n, 15) * 35L).setDuration(260).start()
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
                FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("New folder").setView(e)
                    .setPositiveButton("Create") { _, _ ->
                        val n = e.text.toString().trim()
                        if (n.isNotEmpty()) move(n)
                    }.setNegativeButton("Cancel", null).show())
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
            val icon = { getDrawable(R.drawable.folder)!!.mutate() }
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
        top.alpha = 0f
        top.animate().alpha(1f).setDuration(600).start()
        // v3.38: app name + versions directly below the Falcon OS title.
        l.addView(text("GEO Space  •  App v${version()}  •  Falcon OS v${version()}", 12f, NEON))
        l.addView(TextClock(this).apply {
            format24Hour = "yyyy:MM:dd   HH:mm:ss"
            format12Hour = "yyyy:MM:dd   HH:mm:ss"
            textSize = 16f
            setTextColor(-1)
            gravity = Gravity.CENTER
        })
        val q = sp.getInt("quota", 1024)
        val status = text("GEO-Space  •  ${used / 1048576} / $q MB", 13f, if (used > limit()) 0xffff5555.toInt() else NEON)
        l.addView(status)
        val holder = ScrollView(this).apply { isFillViewport = true }
        // Keeps the keyboard closed until the search box is tapped.
        l.isFocusableInTouchMode = true
        l.addView(EditText(this).apply {
            background = glass()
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
        // Lock-row (v3.25): Shared Folder | Hides | Private Storage — all
        // open behind the device/app lock; labels show the lock state.
        val lockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(6), dp(4), dp(2))
        }
        fun lockCard(title: String, locked: Boolean, click: () -> Unit) =
            text(title + if (locked) " 🔒" else "", 11f, NEON).apply {
                background = glass()
                setPadding(dp(6), dp(10), dp(6), dp(10))
                setOnClickListener { click() }
            }
        val lockOn = Lock.isOn(this)
        // v3.25.1: count from the already-loaded cache; never query the engine
        // synchronously on the UI thread while building the home screen.
        val hiddenCount = try { cache.count { sp.getBoolean("hide_${it.first.key}", false) } } catch (_: Throwable) { 0 }
        lockRow.addView(lockCard("Shared Folder", lockOn) { openSharedFolder() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        lockRow.addView(lockCard("Hides${if (hiddenCount > 0) " ($hiddenCount)" else ""}", Lock.isOn(this)) { showHiddenApps() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        lockRow.addView(lockCard("Private Storage", true) { openPrivateStorage() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        l.addView(lockRow)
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
            // v3.34: automatic outdated-clone notice (throttled to 1/hour).
            try {
                val nowMs = System.currentTimeMillis()
                if (App.engineReady && nowMs - sp.getLong("outdated_toast_at", 0) > 3600_000L) {
                    val old = Compat.outdated(this)
                    if (old.isNotEmpty()) {
                        sp.edit().putLong("outdated_toast_at", nowMs).apply()
                        val names = old.take(3).joinToString(", ") { label(it) }
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                FalconTheme.toast(this, "Update available: $names — open clone controls to refresh", true)
                            }
                        }
                    }
                }
            } catch (_: Throwable) {}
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
                    // v3.41: per-clone DPI — engine hook reads dpi_<pkg>.txt
                    // and scales the clone Configuration before it starts.
                    try {
                        val d = sp.getInt("dpi_${a.key}", 0)
                        val f = File(App.dir, "${a.pkg}.dpi")
                        if (d > 0) f.writeText(d.toString()) else f.delete()
                    } catch (_: Throwable) {}
                    // v3.35: scan main GEO-Space folders for APKs added while
                    // away; already-cloned packages get an "Updated" toast.
                    try { AutoImport.scan(this) } catch (t: Throwable) { App.logThrowable("Launch auto-import", t) }
                    // OBB source of truth = GEO-Space; push into engine before run
                    try { Store.syncObbToEngine(this, a.pkg, a.userId) } catch (t: Throwable) {
                        App.logThrowable("OBB sync before launch", t)
                    }
                    // v3.34: GEO-Space/Download <-> clone Download sync.
                    try { Store.syncCloneDownloads(this, a.pkg, a.userId) } catch (t: Throwable) {
                        App.logThrowable("Download sync before launch", t)
                    }
                    // v3.29 Web page fix wired: when ON (nowebfix file absent),
                    // clear the clone cache before launch so a stale/broken
                    // WebView cache (Facebook Lite black screen) is rebuilt.
                    try {
                        if (!GameTools.cfg(a.pkg, "nowebfix").exists()) AppTools.clearCache(a)
                    } catch (t: Throwable) { App.logThrowable("Web page fix cache clear", t) }
                    Engines.prepare(this, a, mode)
                    runOnUiThread {
                        if (token != launchToken || isFinishing || isDestroyed) return@runOnUiThread
                        try {
                            status.text = "Starting $name…"
                            App.log("Launch: ${a.pkg} space=${a.userId + 1}")
                            // v3.29: no launch notification unless the user turned it ON
                            // (Menu -> Notifications). Clone-posted notifications still
                            // arrive in real time via the engine when notifications are ON.
                            try {
                                // v3.61: apply per-clone dual DNS if configured (DNS-only, no primary routes)
                            try {
                                val cdns = sp.getString("clone_dns_${a.key}", null)
                                    ?.trim()?.split(Regex("[ ,]+"))?.filter { it.isNotEmpty() }?.take(2)
                                if (!cdns.isNullOrEmpty()) {
                                    startService(Intent(this, DnsVpn::class.java).putExtra("dns", cdns.toTypedArray()))
                                }
                            } catch (_: Throwable) {}
                            // Always surface launch as clone notification when master switch is on
                            if (sp.getBoolean("launch_notif", true) && Notify.isOn(this))
                                Notify.cloneEvent(this, label(a), a.pkg, "Running", icon(a))
                            } catch (_: Throwable) {}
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
                            // v3.29 auto-detect: games, gamepad-enabled clones and
                            // the auto-pad preference get the overlay at open time.
                            // Respects a status line that was switched off by hand.
                            // v3.31: main status = status overlay. Auto-detect at
                            // open: games always; gamepad clones / pad_auto /
                            // status_auto (every clone) when switched on.
                            // In-game overlay itself installs in attach() for
                            // every clone (unless status_off / safe mode).
                            // v3.33: remember launched app so every overlay shows ITS name.
                            try { App.write(File(App.dir, "last_launched.txt"), "${a.pkg}|${label(a)}") } catch (_: Throwable) {}
                            // v3.41: gamepad removed — only the status overlay
                            // auto-shows (games always; status_auto for every clone).
                            val autoPad = isGame || sp.getBoolean("status_auto", false)
                            if (autoPad && overlayAccessGranted() && sp.getBoolean("stats", true)) {
                                val i = Intent(this, Bubble::class.java).putExtra("game", true)
                                    .putExtra("pkg", a.pkg).putExtra("appname", label(a))
                                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                            }
                            Handler(Looper.getMainLooper()).postDelayed({
                                if (token == launchToken && cloneLaunchPending && !cloneLaunchPaused &&
                                    !isFinishing && !isDestroyed) {
                                    // v3.26: hasWindowFocus() lied whenever the clone
                                    // opened in its own task (Falcon OS lost focus but
                                    // the app was running fine). Check the clone's
                                    // process instead — off the UI thread.
                                    val pkgToCheck = a.pkg
                                    Thread {
                                        val running = try {
                                            AppTools.processes().any { it.name == pkgToCheck || it.name.startsWith("$pkgToCheck:") }
                                        } catch (_: Throwable) { false }
                                        runOnUiThread {
                                            if (!running && token == launchToken && cloneLaunchPending &&
                                                !cloneLaunchPaused && !isFinishing && !isDestroyed && hasWindowFocus()) {
                                                fail("App did not open", "$name did not open. Check Menu → Crash log. If it keeps crashing, long-press the app → Safe mode ON, then Open again.")
                                            } else if (running) {
                                                cloneLaunchPending = false
                                                cloneLaunchPaused = false
                                            }
                                        }
                                    }.start()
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
    // v3.41: per-clone custom DPI (display size for this app only).
    // Stored per clone key; applied in launch() before the clone starts by
    // scaling its Configuration densityDpi (host display is untouched).
    // 0 = default (phone DPI). Honest limit: applies on next open.
    private fun dpiOf(a: VApp): Int = sp.getInt("dpi_${a.key}", 0)

    private fun dpiLabel(a: VApp): String {
        val cur = dpiOf(a)
        return if (cur <= 0) "Display size / DPI: Default (${resources.displayMetrics.densityDpi})"
        else "Display size / DPI: $cur dpi"
    }

    private fun dpiPicker(a: VApp) {
        val name = label(a)
        val phone = resources.displayMetrics.densityDpi
        val presets = intArrayOf(0, 120, 160, 200, 240, 280, 320, 360, 400, 440, 480, 520, 560, 600)
        val labels = Array(presets.size + 2) { i ->
            when {
                i < presets.size -> if (presets[i] <= 0) "Default — phone DPI ($phone)" else "${presets[i]} dpi" + if (presets[i] == dpiOf(a)) "  ✓ current" else ""
                i == presets.size -> "Custom DPI… (type a number 120-640)"
                else -> "Reset to default"
            }
        }
        pick("Display size / DPI — $name", labels) { w ->
            when {
                w < presets.size -> {
                    sp.edit().putInt("dpi_${a.key}", presets[w]).apply()
                    FalconTheme.toast(this, if (presets[w] <= 0) "$name DPI = default (phone $phone)" else "$name DPI set to ${presets[w]} — applies on next open", true)
                }
                w == presets.size -> {
                    val e = EditText(this).apply {
                        hint = "DPI 120-640 (phone: $phone)"
                        inputType = android.text.InputType.TYPE_CLASS_NUMBER
                        setText(if (dpiOf(a) > 0) dpiOf(a).toString() else "")
                    }
                    FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("Custom DPI — $name").setView(e)
                        .setPositiveButton("Set DPI") { _, _ ->
                            val v = (e.text.toString().toIntOrNull() ?: 0).coerceIn(120, 640)
                            sp.edit().putInt("dpi_${a.key}", v).apply()
                            FalconTheme.toast(this, "$name DPI set to $v — applies on next open", true)
                        }
                        .setNegativeButton("Cancel", null).show())
                }
                else -> {
                    sp.edit().putInt("dpi_${a.key}", 0).apply()
                    FalconTheme.toast(this, "$name DPI reset to default", true)
                }
            }
        }
    }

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
            dpiLabel(a),
            "Safe mode (status overlay OFF): " + if (sp.getBoolean("safe_${a.key}", false)) "ON" else "OFF",
            "App hide / show: " + if (hidden) "HIDDEN" else "VISIBLE",
            "Add home screen shortcut",
            "Rename",
            "Change icon",
            "Reset name and icon",
            "Force stop",
            "Clear data",
            "Clear cache",
            "App Remove (keep saved files for re-clone)",
            "App + Data Remove (delete app + its files)",
            if (GameTools.cfg(a.pkg, "nowebfix").exists()) "Web page fix: OFF" else "Web page fix: ON",
            if (sp.getBoolean("pin_${a.key}", false)) "Unpin from top" else "Pin to top",
            "Compatibility check",
            "Move to folder",
            "Refresh / reclone this app"
        )
        appSheet(a, items) { w ->
            try {
                when (w) {
                    0 -> launch(a)
                    1 -> appInfo(a)
                    2 -> permissionsManager(a)
                    3 -> {
                        sp.edit().putBoolean("netblock_${a.key}", !netBlocked).apply()
                        FalconTheme.toast(this, if (!netBlocked) "Internet blocked for $name" else "Internet allowed for $name")
                    }
                    4 -> {
                        sp.edit().putBoolean("root_${a.key}", !rootOn).apply()
                        val det = Modules.osAccessState(this)
                        FalconTheme.toast(this, if (!rootOn) "Root flag ON (OS only — $det). Clones cannot gain root; this only marks the clone for OS-level tools." else "Root flag OFF", true)
                    }
                    5 -> {
                        sp.edit().putBoolean("devopts_${a.key}", !devOn).apply()
                        val det = Modules.osAccessState(this)
                        FalconTheme.toast(this, if (!devOn) "Developer options flag ON for clone (OS only — $det)" else "Developer options OFF", true)
                    }
                    6 -> chooseMode(listOf(a))
                    7 -> dpiPicker(a)
                    8 -> {
                        // v3.26 Safe mode: disable every overlay for a crashing clone.
                        val nowSafe = !sp.getBoolean("safe_${a.key}", false)
                        sp.edit().putBoolean("safe_${a.key}", nowSafe).apply()
                        if (nowSafe) {
                            try { App.write(GameTools.cfg(a.pkg, "status_off"), "1") } catch (_: Throwable) {}
                            try { BlackBoxCore.get().stopPackage(a.pkg, a.userId) } catch (_: Throwable) {}
                            try { Notify.cancelForPackage(this, a.pkg) } catch (_: Throwable) {}
                            FalconTheme.toast(this, "Safe mode ON for $name — status overlay disabled. Tap Open to test the clone clean.", true)
                        } else {
                            try { GameTools.cfg(a.pkg, "status_off").delete() } catch (_: Throwable) {}
                            FalconTheme.toast(this, "Safe mode OFF for $name — status overlay back to default. Open the app to see it.", true)
                        }
                    }
                    9 -> {
                        // App hide / show (password-protected list uses hide_ flags)
                        val nowHidden = !sp.getBoolean("hide_${a.key}", false)
                        if (nowHidden && Lock.isOn(this)) {
                            Lock.gate(this) {
                                sp.edit().putBoolean("hide_${a.key}", true).apply()
                                FalconTheme.toast(this, "$name hidden")
                                home()
                            }
                        } else {
                            sp.edit().putBoolean("hide_${a.key}", nowHidden).apply()
                            FalconTheme.toast(this, if (nowHidden) "$name hidden" else "$name visible")
                            home()
                        }
                    }
                    10 -> shortcut(a)
                    11 -> rename(a)
                    12 -> {
                        iconTarget = a.key
                        startActivityForResult(
                            Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 4
                        )
                    }
                    13 -> {
                        sp.edit().remove("name_${a.key}").apply()
                        iconFile(a.key).delete()
                        home()
                    }
                    14 -> {
                        BlackBoxCore.get().stopPackage(a.pkg, a.userId)
                        try { Notify.cancelForPackage(this, a.pkg) } catch (_: Throwable) {}
                        FalconTheme.toast(this, "$name stopped — its notifications were removed", true)
                    }
                    15 -> confirm("Clear all data of $name?") {
                        BlackBoxCore.get().clearPackage(a.pkg, a.userId)
                        home()
                    }
                    16 -> Thread {
                        AppTools.clearCache(a)
                        runOnUiThread { FalconTheme.toast(this, "Cache cleared") }
                    }.start()
                    17 -> removeClone(a, name, keepFiles = true)
                    18 -> removeClone(a, name, keepFiles = false)
                    19 -> {
                        val off = GameTools.cfg(a.pkg, "nowebfix")
                        if (off.exists()) off.delete() else App.write(off, "1")
                        BlackBoxCore.get().stopPackage(a.pkg, a.userId)
                        try { Notify.cancelForPackage(this, a.pkg) } catch (_: Throwable) {}
                    }
                    20 -> {
                        sp.edit().putBoolean("pin_${a.key}", !sp.getBoolean("pin_${a.key}", false)).apply()
                        cache = cache.sortedByDescending { sp.getBoolean("pin_${it.first.key}", false) }
                        home()
                    }
                    21 -> Thread {
                        val r = Compat.report(this, a)
                        runOnUiThread { if (!isFinishing) msg(name, r) }
                    }.start()
                    22 -> moveToFolder(a)
                    23 -> refreshClone(a, name)
                }
            } catch (t: Throwable) {
                App.logThrowable("App menu failed: ${a.pkg}", t)
                msg("Error", t.message ?: t.javaClass.simpleName)
            }
        }
    }

    /** Refresh only the selected clone; keeps the global update card removed. */
    private fun refreshClone(a: VApp, name: String) {
        if (!App.engineReady) return msg("Virtual engine unavailable", App.engineError ?: "Check the Crash log.")
        batch("Refresh $name", listOf(name to {
            try { BlackBoxCore.get().stopPackage(a.pkg, a.userId) } catch (_: Throwable) {}
            val result = BlackBoxCore.get().installPackageAsUser(a.pkg, a.userId)
            if (result.success) {
                try { Store.syncObbToEngine(this, a.pkg, a.userId) } catch (_: Throwable) {}
                runOnUiThread { FalconTheme.toast(this, "✓ Refreshed: $name", true) }
            }
            result
        }))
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

    private fun showGlass(d: Dialog, content: View, wide: Boolean = false) {
        // v3.61: bigger modern glass popups (app info / sheets / old-UI pages).
        d.setContentView(ScrollView(this).apply {
            background = GradientDrawable().apply {
                setColor(0xf2080808.toInt())
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), NEON)
            }
            isFillViewport = true
            addView(content)
        })
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
        d.show()
        try {
            val dm = resources.displayMetrics
            val w = (dm.widthPixels * if (wide) 0.94f else 0.88f).toInt()
            val h = (dm.heightPixels * if (wide) 0.78f else 0.72f).toInt()
            d.window?.setLayout(w, h)
            d.window?.setGravity(Gravity.CENTER)
        } catch (_: Throwable) {}
        // Entrance animation (respects FalconFx / battery saver).
        try {
            if (FalconFx.on) {
                d.window?.decorView?.let { v ->
                    v.alpha = 0f; v.scaleX = 0.94f; v.scaleY = 0.94f
                    v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
                }
            }
        } catch (_: Throwable) {}
    }

    private fun appInfo(a: VApp) {
        val d = Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar)
        val stats = text("Measuring…", 15f, -1).apply {
            setLineSpacing(0f, 1.25f)
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        fun measure() = Thread {
            val report = try {
                val mb = { n: Long -> "%.1f MB".format(n / 1048576.0) }
                val tip = Compat.crashTip(a.pkg)
                "Package: ${a.pkg}\n" +
                    "Space: ${a.userId + 1}\n" +
                    "App files: ${mb(AppTools.codeSize(a))}\nData: ${mb(AppTools.dataSize(a))}\n" +
                    "Cache: ${mb(AppTools.cacheSize(a))}\nShared / OBB: ${mb(AppTools.externalSize(a))}\n" +
                    "Internet block: ${if (sp.getBoolean("netblock_${a.key}", false)) "ON" else "OFF"}\n" +
                    "Root flag: ${if (sp.getBoolean("root_${a.key}", false)) "ON" else "OFF"}\n" +
                    "Clone DNS: ${sp.getString("clone_dns_${a.key}", "")?.ifBlank { "default (host)" } ?: "default"}\n" +
                    AppTools.usage(a.pkg) +
                    (if (tip.isNotBlank()) "\n\nCompatibility tip:\n$tip" else "")
            } catch (t: Throwable) {
                App.logThrowable("App info failed", t)
                "Could not read app info."
            }
            runOnUiThread { stats.text = report }
        }.start()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            addView(appHeader(a))
            addView(text("App info", 18f, NEON).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(8))
            })
            addView(stats)
            addView(button("cache", "Clear cache") {
                Thread { AppTools.clearCache(a); measure() }.start()
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(button("data", "Clear data") {
                confirm("Clear all data of ${label(a)}?") {
                    BlackBoxCore.get().clearPackage(a.pkg, a.userId)
                    measure()
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(button("dns", "Clone DNS (dual)") {
                askCloneDns(a)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        showGlass(d, box, wide = true)
        measure()
    }

    /** Per-clone dual DNS (primary+backup). DNS-only VPN — no primary traffic routes. */
    private fun askCloneDns(a: VApp) {
        val allow = android.net.VpnService.prepare(this)
        if (allow != null) {
            FalconTheme.toast(this, "Allow VPN once, then open Clone DNS again")
            startActivityForResult(allow, 7711)
            return
        }
        val key = "clone_dns_${a.key}"
        val box = android.widget.EditText(this).apply {
            setText(sp.getString(key, sp.getString("dns", "1.1.1.1 8.8.8.8")))
            hint = "1.1.1.1 8.8.8.8"
        }
        FalconTheme.showModern(this) { b ->
            b.setTitle("Clone DNS — ${label(a)}")
                .setMessage("Dual DNS for this clone session. DNS-only (no traffic redirect on primary device). Leave empty to clear.")
                .setView(box)
                .setPositiveButton("Apply dual DNS") { _, _ ->
                    val list = box.text.toString().trim().split(Regex("[ ,]+")).filter { it.isNotEmpty() }.take(2)
                    if (list.isEmpty()) {
                        sp.edit().remove(key).apply()
                        FalconTheme.toast(this, "Clone DNS cleared")
                        return@setPositiveButton
                    }
                    val ok = list.all { ip ->
                        val p = ip.split(".")
                        p.size == 4 && p.all { (it.toIntOrNull() ?: -1) in 0..255 }
                    }
                    if (!ok) {
                        FalconTheme.toast(this, "Invalid IP")
                        return@setPositiveButton
                    }
                    sp.edit().putString(key, list.joinToString(" ")).apply()
                    startService(Intent(this, DnsVpn::class.java).putExtra("dns", list.toTypedArray()))
                    FalconTheme.toast(this, "Dual DNS on for ${label(a)}: ${list.joinToString(" + ")}")
                }
                .setNeutralButton("Clear") { _, _ ->
                    sp.edit().remove(key).apply()
                    startService(Intent(this, DnsVpn::class.java))
                    FalconTheme.toast(this, "DNS VPN stopped")
                }
                .setNegativeButton("Cancel", null)
        }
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
        val files = listOf("Apps/APK", "Apps/APKS", "Apps/XAPK", "Apps/APKM", "Apps/IPA", "Apps/EXE", "Apps/ISO", "Downloads", "Downloads/Imported")
            .flatMap { Store.dir(this, it).listFiles()?.toList() ?: emptyList() }
            .filter { it.isFile && it.extension.lowercase() in setOf("apk", "apks", "xapk", "apkm", "exe", "iso", "ipa") }
            .sortedBy { it.name.lowercase() }
        if (files.isEmpty()) return msg(
            "GEO-Space/Apps",
            "No files found. Put them in:\n${Store.root(this).path}/Apps/APK, APKS, XAPK, APKM, IPA, EXE or ISO"
        )
        pick("Falcon OS installer", Array(files.size) { "${files[it].name}  (${files[it].length() / 1048576} MB)" }) { i ->
            val f = files[i]
            when (f.extension.lowercase()) {
                "exe", "iso", "ipa" -> Thread {
                    try { Modules.openFile(this, Uri.fromFile(f), f.name) } catch (t: Throwable) {
                        App.logThrowable("geoApps addon open ${f.name}", t)
                        runOnUiThread { FalconTheme.toast(this, "✗ ${f.name}: ${t.message ?: "could not open"}", true) }
                    }
                }.start()
                else -> confirm("Install ${f.name} inside Falcon OS?\nIt is not installed on your phone.") {
                    work(f.name) { Importer.install(this, Uri.fromFile(f), 0, limit() - AppTools.totalUsed(this)) }
                }
            }
        }
    }

    private fun rename(a: VApp) {
        val e = EditText(this).apply { setText(label(a)) }
        FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("Rename").setView(e)
            .setPositiveButton("Save") { _, _ ->
                val n = e.text.toString().trim()
                if (n.isNotEmpty()) sp.edit().putString("name_${a.key}", n).apply()
                home()
            }.setNegativeButton("Cancel", null).show())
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
        pick("Add app", arrayOf("Clone installed apps", "Import .apk / .apks / .xapk / .apkm / .exe / .iso / .ipa", "Install / open from GEO-Space/Apps", "ⓘ  Folder info & setup guide")) { w ->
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
            Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/octet-stream").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                    "application/vnd.android.package-archive", "application/zip",
                    "application/x-msdownload", "application/x-iso9660-image",
                    "application/octet-stream", "*/*"
                ))
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 2
        )
    }

    /** New apps always go into the single main space. Older clones in other spaces still show. */
    private fun chooseSpace(then: (Int) -> Unit) = then(0)

    /** Clone an app store that is already on this phone. Stores may need services the engine cannot provide. */
    private fun appStores() {
        if (!App.engineReady) return msg("Virtual engine unavailable", App.engineError ?: "Check the Crash log.")
        val known = listOf(
            "Google Play Store" to "com.android.vending",
            "Huawei AppGallery" to "com.huawei.appmarket",
            "OPPO App Market" to "com.heytap.market",
            "OPPO App Market (older)" to "com.oppo.market",
            "Xiaomi GetApps" to "com.xiaomi.mipicks",
            "Xiaomi App Store (China)" to "com.xiaomi.market",
            "Samsung Galaxy Store" to "com.sec.android.app.samsungapps",
            "vivo App Store" to "com.vivo.appstore",
            "F-Droid" to "org.fdroid.fdroid",
            "Aurora Store" to "com.aurora.store",
            "Aptoide" to "cm.aptoide.pt"
        )
        val found = known.filter { packageManager.getLaunchIntentForPackage(it.second) != null }
        if (found.isEmpty()) return msg("App stores", "No supported store was found on this phone. Get F-Droid from f-droid.org, then open this again.")
        pick("Clone a store", Array(found.size) { found[it].first }) { i ->
            val (name, pkg) = found[i]
            work(name) { BlackBoxCore.get().installPackageAsUser(pkg, 0) }
        }
    }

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
                        val updating = AppTools.list().any { it.pkg == app.info.packageName }
                        val r = BlackBoxCore.get().installPackageAsUser(app.info.packageName, space)
                        if (r.success) {
                            // v3.34: re-clone links previously saved files/data.
                            try { Store.restorePreservedFiles(this, app.info.packageName, space) } catch (_: Throwable) {}
                            try {
                                runOnUiThread {
                                    FalconTheme.toast(this, if (updating) "✓ ${app.label} updated" else "✓ ${app.label} cloned to Falcon OS", true)
                                }
                            } catch (_: Throwable) {}
                        }
                        r
                    }
                    app.label to job
                })
            }
        }
    }

    /** The one bundled engine; its launch modes are chosen here. */
    private fun engines() {
        val state = if (App.engineReady) "ready" else "not ready"
        val engineDialog = AlertDialog.Builder(this)
            .setTitle("Falcon OS engine: $state")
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
        FalconTheme.styleDialog(engineDialog.show())
    }

    private fun chooseMode(apps: List<VApp>) = pick("Launch mode", Engines.MODES) { m ->
        val edit = sp.edit()
        apps.forEach { edit.putInt("mode_${it.key}", m) }
        edit.apply()
        FalconTheme.toast(this, Engines.MODES[m])
    }


    private fun work(label: String, job: () -> InstallResult) = batch(label, listOf(label to job))

    /** Runs installs one after another and shows one summary. */
    private fun batch(title: String, jobs: List<Pair<String, () -> InstallResult>>) {
        if (!App.engineReady) return msg("Virtual engine unavailable", App.engineError ?: "Check the Crash log.")
        if (jobs.isEmpty()) return
        val progress = AlertDialog.Builder(this).setTitle(title).setMessage("Working…").setCancelable(false).show().also { FalconTheme.styleDialog(it) }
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
                if (ok > 0) FalconTheme.toast(this, "✓ $ok installed to Falcon OS", true)
                if (fail > 0 && ok == 0) FalconTheme.toast(this, "✗ Install failed", true)
                msg(title, report.toString())
            }
        }.start()
    }

    private fun importFiles(uris: List<Uri>) {
        chooseSpace { space ->
            val names = uris.mapIndexed { n, u -> fileName(u, n) }
            // v3.26: route by type — EXE/ISO/IPA go to their add-on engines,
            // APK-family goes to the Falcon OS importer. Nothing is silently dropped.
            val routed = uris.zip(names).partition { (_, n) ->
                val e = n.substringAfterLast('.', "").lowercase()
                e in setOf("apk", "apks", "xapk", "apkm")
            }
            val nonApk = routed.second
            for ((u, n) in nonApk) {
                val ext = n.substringAfterLast('.', "").lowercase()
                when (ext) {
                    "exe", "iso", "ipa" -> Thread {
                        try { Modules.openFile(this, u, n) } catch (t: Throwable) {
                            App.logThrowable("Open addon file $n", t)
                            runOnUiThread { FalconTheme.toast(this, "✗ $n: ${t.message ?: "could not open"}", true) }
                        }
                    }.start()
                    else -> FalconTheme.toast(this, "Unsupported file: $n (use .apk .apks .xapk .apkm .exe .iso .ipa)", true)
                }
            }
            val apkUris = routed.first.map { it.first }
            val apkNames = routed.first.map { it.second }
            if (apkUris.isEmpty()) return@chooseSpace
            val uris2 = apkUris
            val names2 = apkNames
            if (uris2.size > 1 && names2.all { it.endsWith(".apk", true) } && names2.any { Importer.isSplitName(it) }) {
                work("Split APK set") { Importer.installSet(this, uris2.zip(names2), space, limit() - AppTools.totalUsed(this)) }
                return@chooseSpace
            }
            batch("Import", uris2.mapIndexed { n, u ->
                val job: () -> InstallResult = { Importer.install(this, u, space, limit() - AppTools.totalUsed(this)) }
                names2[n] to job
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
                FalconTheme.toast(this, "Imported to Shared Folder")
            }
            8 -> {
                // v3.41: user-picked add-on APK -> system installer (confirmed by user).
                val uri = data.data ?: return
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Throwable) {}
                Modules.getAddon(this, "winlator", uri)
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
            val d = getDrawable(id)!!.mutate()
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

    // v3.38: every host dialog uses the modern Falcon glass style
    // (FalconTheme.showModern) — same behaviour, modern look.
    private fun pick(title: String, items: Array<String>, onPick: (Int) -> Unit) {
        FalconTheme.showModern(this) { b ->
            b.setTitle(title).setItems(items) { _, w -> onPick(w) }
        }
    }

    private fun multi(title: String, items: Array<String>, onDone: (List<Int>) -> Unit) {
        val on = BooleanArray(items.size)
        FalconTheme.showModern(this) { b ->
            b.setTitle(title)
                .setMultiChoiceItems(items, on) { _, i, c -> on[i] = c }
                .setPositiveButton("OK") { _, _ -> onDone(items.indices.filter { on[it] }) }
                .setNegativeButton("Cancel", null)
        }
    }

    private fun confirm(q: String, yes: () -> Unit) {
        FalconTheme.showModern(this) { b ->
            b.setMessage(q).setPositiveButton("Yes") { _, _ -> yes() }
                .setNegativeButton("Cancel", null)
        }
    }

    private fun msg(t: String, m: String) {
        FalconTheme.showModern(this) { b ->
            b.setTitle(t).setMessage(m).setPositiveButton("OK", null)
        }
    }

    private fun go(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: Exception) {
            FalconTheme.toast(this, "Not available on this device")
        }
    }

    // v3.40: modern settings row (icon image + setting name + setting info).
    // Used by the Control Center list view and Controls settings list view.
    private fun settingRow(iconName: String, title: String, info: String, click: () -> Unit): View {
        val id = resources.getIdentifier(iconName, "drawable", packageName)
        val ic = if (id != 0) getDrawable(id) else null
        val tint = when (iconName) {
            "bolt", "perf", "boot" -> 0xffffc107.toInt()
            "kill", "crash", "record" -> 0xffff5252.toInt()
            "lock", "applock", "privatevault", "perm", "access" -> 0xffffd54f.toInt()
            "disk", "storage", "foldergeo", "shared", "cache", "data" -> 0xff69f0ae.toInt()
            "net", "debug", "intent", "export" -> 0xff40c4ff.toInt()
            "sound", "notif", "overlay" -> 0xffb388ff.toInt()
            "off", "minimize" -> 0xff90a4ae.toInt()
            else -> 0xff00bfff.toInt()
        }
        return FalconTheme.settingRow(this, ic, title, info, tint, click).apply {
            if (FalconFx.on) alpha = 0f
            if (FalconFx.on) translationX = dp(24).toFloat()
            animate().alpha(1f).translationX(0f).setDuration(280).start()
            val lp = LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = dp(2); rightMargin = dp(2); topMargin = dp(5); bottomMargin = dp(5)
            }
            layoutParams = lp
        }
    }

    /** Short info line shown under each Control Center setting name. */
    private fun menuInfo(iconName: String, title: String): String = when (iconName) {
        "clone" -> "Clone phone apps into Falcon OS spaces"
        "exeipa" -> "Open or remove imported files"
        "floatsize" -> "Size of the floating button"
        "reminder" -> "Show or hide update prompts"
        "importfile" -> "Import APK / APKS / XAPK / APKM files"
        "autoin" -> "Scan GEO-Space folders and auto-import"
        "multi" -> "Run the same clone in several spaces"
        "gamectrl" -> "Clone tools + status overlay defaults"
        "task" -> "Running clones and device RAM"
        "foldergeo" -> "GEO-Space folders and import counts"
        "storage" -> "Falcon OS storage quota (${sp.getInt("quota", 1024)} MB)"
        "style" -> "Home screen style and colours"
        "sort" -> "Order of apps on the home page"
        "bolt" -> "Power mode: fast / smooth / battery"
        "perf" -> "Performance tuning for clones"
        "intent" -> "Links between Falcon OS and phone apps"
        "rotate" -> "Clone screen orientation"
        "sound" -> "Clone sound controls"
        "net" -> "Network speed-up for clones"
        "notif" -> "Clone notifications without Play Services"
        "display" -> "Open Android display settings"
        "device" -> "Open Android device settings"
        "bubble" -> "Floating menu button position"
        "shot" -> "Screenshot of the running clone"
        "record" -> "Record the running clone"
        "perm" -> "Permissions Falcon OS needs"
        "access" -> "Special access setup"
        "boot" -> "Start Falcon OS automatically at boot"
        "engine" -> "Falcon OS engine state and launch modes"
        "info" -> "Device and Falcon OS version info"
        "crash" -> "Last engine log lines"
        "export" -> "Share a diagnostics report"
        "shared" -> "Files shared with cloned apps"
        "privatevault" -> "Encrypted private storage (App lock)"
        "hidden" -> "Hidden clones (behind App lock)"
        "applock" -> "Lock Falcon OS with a PIN"
        "kill" -> "Stop every running clone"
        "cache" -> "Clear clone caches to free space"
        "data" -> "Clear all clone data (all apps)"
        "status" -> "Live Falcon OS status"
        "overlay" -> "In-game status overlay lines and colours"
        "addon" -> "Winlator / Vectras / Shizuku and imported files"
        "debug" -> "Wireless debugging for Shizuku"
        "translate" -> "English / Sinhala UI preference"
        "tune" -> "Extra performance, live-update and animation controls"
        "minimize" -> "Send Falcon OS to the background"
        else -> title
    }

    // ---------- Falcon menu: 4-column cards + close ----------
    private fun menuItems(): List<Triple<String, String, () -> Unit>> = listOf(
            Triple("clone", "Clone apps", { installed() }),
            Triple("importfile", "Import files", { chooseFiles() }),
            Triple("autoin", "Auto import GEO-Space", { AutoImport.scan(this); FalconTheme.toast(this, "Scanning GEO-Space folders…") }),
            Triple("multi", "Multi run", { multiRun() }),
            // Clone refresh/reclone remains available from per-clone controls.
            // v3.35: host Controls settings (clone update/remove + gamepad defaults).
            Triple("gamectrl", "App controls", { controlsSettings() }),
            Triple("floatsize", "Float button size", {
                pick("Float button size", arrayOf("Small", "Medium", "Large")) {
                    sp.edit().putInt("bubble_size", it).apply()
                    FalconTheme.toast(this, "Turn the float button off and on to apply")
                }
            }),
            Triple("exeipa", "Imported EXE / IPA (open / remove)", { importedAddonFilesMenu() }),
            Triple("task", "Task manager", { taskManager() }),
            // Google Play removed fully — installs use engine / APK import only
            Triple("foldergeo", "GEO folder", { folder() }),
            Triple("storage", "Storage", { storage() }),
            Triple("style", "OS style", { styles() }),
            Triple("sort", "Sort apps", { sortApps() }),
            Triple("bolt", "Power mode", { mode() }),
            Triple("perf", "Performance", { performance() }),
            Triple("intent", "Intents", { intentsScreen() }),
            Triple("rotate", "Rotate", { orientation() }),
            Triple("sound", "Sound", { sound() }),
            Triple("net", "Network", { netMenu() }),
            Triple("notif", "Notifications", { notificationsSettings() }),
            Triple("display", "Display", { go(Settings.ACTION_DISPLAY_SETTINGS) }),
            Triple("device", "Device settings", { go(Settings.ACTION_SETTINGS) }),
            Triple("bubble", "Float button", { floating() }),
            Triple("shot", "Screenshot", { shot() }),
            Triple("record", "Record", { record() }),
            Triple("access", "Special access", { accessSummary() }),
            Triple("boot", "Boot start", { toggleBootAutoStart() }),
            Triple("engine", "Engine", { engines() }),
            Triple("info", "Device info", { deviceInfo() }),
            Triple("store", "App stores", { appStores() }),
            Triple("update", "Check for updates", { Updates.check(this, true) }),
            Triple("reminder", "Update reminder on / off", { Updates.toggle(this) }),
            Triple("crash", "Crash log", { msg("Last 30 lines", App.read(File(App.dir, "log.txt"))) }),
            Triple("export", "Export report", { shareDiagnostics() }),
            Triple("shared", "Shared Folder", { openSharedFolder() }),
            Triple("privatevault", "Private Storage", { openPrivateStorage() }),
            Triple("hidden", "Hidden apps", { showHiddenApps() }),
            Triple("perm", "Permissions", { Permissions.show(this) }),
            Triple("applock", "App lock", { Lock.setup(this) }),
            Triple("kill", "Kill all apps", { killAllApps() }),
            Triple("cache", "Clear all cache", { clearAllCache() }),
            Triple("data", "Clear all data", { clearAllData() }),
            Triple("status", "Status", { showStatus() }),
            Triple("overlay", "Status overlay settings", { statusOverlaySettings() }),
            Triple("addon", "Add-on modules", { modulesMenu() }),
            Triple("debug", "Wireless debug / Shizuku", { Modules.wirelessDebug(this) }),
            Triple("translate", "Language / Translation", { languageSettings() }),
            Triple("tune", "Advanced options", { advancedSettings() }),
            Triple("minimize", "Minimize", { if (isPanel) finish() else moveTaskToBack(true); Unit })
        )

    // v3.30: per-card accent tint for the Falcon Controls Center.
    // Colored SVG-style icons (royal/neon blue family + status colors).
    private fun accentIcon(name: String, d: Drawable): Drawable {
        val m = d.mutate()
        val tint = when (name) {
            "bolt", "perf", "boot" -> 0xffffc107.toInt()
            "kill", "crash", "record" -> 0xffff5252.toInt()
            "lock", "applock", "privatevault", "perm" -> 0xffffd54f.toInt()
            "disk", "storage", "foldergeo", "shared", "cache", "data" -> 0xff69f0ae.toInt()
            "net", "debug", "intent", "export" -> 0xff40c4ff.toInt()
            "sound", "notif", "overlay" -> 0xffb388ff.toInt()
            "off", "minimize" -> 0xff90a4ae.toInt()
            else -> 0xff00bfff.toInt()
        }
        try { m.setTint(tint) } catch (_: Throwable) {}
        return m
    }

    private fun menu() {
        // v3.40: Control Center is now a modern LIST view — each setting is a
        // card row with icon image + setting name + setting info. (Was a
        // 4-column card grid.) Same items, same actions, same order.
        val d = Dialog(this, android.R.style.Theme_Material_NoActionBar)
        val items = menuItems()
        val box = column()
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(text("SETTINGS", 18f, -1), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text("✕", 24f, -1).apply {
            background = glass()
            contentDescription = "Close"
            setOnClickListener { d.dismiss() }
        }, dp(44), dp(44))
        box.addView(header)
        for ((i, s, f) in items) {
            box.addView(settingRow(i, s, menuInfo(i, s)) { d.dismiss(); f() })
        }
        d.setContentView(ScrollView(this).apply {
            setBackgroundColor(BG)
            addView(box)
        })
        try { d.window?.setBackgroundDrawable(FalconTheme.dialogBg()) } catch (_: Throwable) {}
        d.window?.decorView?.systemUiVisibility = 5894
        d.show()
    }

    // v3.35 host Controls settings: clone update/remove + gamepad defaults.
    // (In-game per-game pad editing stays in the 🎮 menu -> Gamepad settings.)
    // v3.35 fix: this MUST be class-level — nested inside updateClones() it
    // was unreachable, so the Controls settings card did nothing.
    private fun controlsSettings() {
            // v3.40: Controls settings is now a modern LIST view — each row is
            // icon image + setting name + setting info (same actions as before).
            // v3.38 note: the "updates cloned" options stay removed from here.
            // v3.41: gamepad fully removed — Controls settings now holds the
            // status-overlay auto toggle + clone tools only.
            val rows = listOf(
                Triple("status", "Auto status overlay",
                    "Every clone open: " + if (sp.getBoolean("status_auto", false)) "ON" else "OFF (games always auto)") to { toggleStatusAuto() },
                Triple("kill", "Remove a clone…",
                    "Choose: app only (files saved) / app + files (deleted)") to { removeClonePicker() },
                Triple("cache", "Clear preserved removed files",
                    "Delete Hides/Removed archives of removed clones") to { clearPreservedFiles() },
                Triple("foldergeo", "GEO-Space download folder",
                    "Where cloned-app downloads are saved") to { showDownloadFolder() }
            )
            val d = Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar)
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
                background = FalconTheme.dialogBg()
            }
            val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            header.addView(text("App controls", 18f, -1), LinearLayout.LayoutParams(0, -2, 1f))
            header.addView(text("✕", 24f, -1).apply {
                background = glass()
                contentDescription = "Close"
                setOnClickListener { d.dismiss() }
            }, dp(44), dp(44))
            box.addView(header)
            box.addView(text("Status overlay + clone tools", 13f, NEON).apply { gravity = Gravity.START })
            for ((row, act) in rows) {
                val (icon, name, info) = row
                box.addView(settingRow(icon, name, info) { d.dismiss(); act() })
            }
            d.setContentView(ScrollView(this).apply {
                background = FalconTheme.dialogBg()
                addView(box)
            })
            try { d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)) } catch (_: Throwable) {}
            d.show()
        }

    private fun toggleStatusAuto() {
        val now = !sp.getBoolean("status_auto", false)
        sp.edit().putBoolean("status_auto", now).apply()
        FalconTheme.toast(this, if (now) "Auto status overlay ON for every clone open" else "Auto status overlay OFF (games still auto)", true)
    }

    private fun removeClonePicker() {
        val clones = AppTools.list()
        if (clones.isEmpty()) { FalconTheme.toast(this, "No clones yet"); return }
        val names = clones.map { "${label(it)} • Space ${it.userId + 1}" } + "Remove ALL clones"
        pick("Remove which clone?", names.toTypedArray()) { i ->
            if (i < clones.size) removeCloneDialog(clones[i], label(clones[i]))
            else confirm("Remove all ${clones.size} clones? Their files are preserved.") {
                val run: () -> Unit = {
                    val targets = clones.map { it to label(it) }
                    // One at a time: parallel uninstalls can race on the engine and saved files.
                    Thread { targets.forEach { (a, n) -> removeClone(a, n, true).join() } }.start()
                }
                if (Lock.isOn(this)) { Lock.relock(); Lock.gate(this) { run() } } else run()
            }
        }
    }

    private fun clearPreservedFiles() {
        confirm("Delete the preserved files of removed clones (GEO-Space/Hides/Removed)? Re-cloning those apps later will start fresh without the old data.") {
            var n = 0
            try {
                Store.removedArchive(this).listFiles()?.forEach {
                    try { if (it.deleteRecursively()) n++ } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {}
            FalconTheme.toast(this, if (n > 0) "Cleared $n preserved item(s) ✓" else "Nothing preserved to clear", true)
        }
    }

    private fun showDownloadFolder() {
        val d = Store.downloadDir(this)
        val n = try { d.listFiles()?.size ?: 0 } catch (_: Throwable) { 0 }
        msg("GEO-Space/Download", "${d.path}\n\n$n item(s). Downloads made inside cloned apps are saved in this folder.")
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
                        val r = BlackBoxCore.get().installPackageAsUser(a.pkg, a.userId)
                        if (r.success) {
                            // v3.34: automatic updated toast + notification.
                            try {
                                runOnUiThread {
                                    FalconTheme.toast(this, "✓ Updated: ${label(a)}", true)
                                }
                                Notify.show(this, "Clone updated", "${label(a)} (${a.pkg}) is now up to date")
                            } catch (_: Throwable) {}
                        }
                        r
                    }
                    "${label(a)} (Space ${a.userId + 1})" to job
                })
            }
        }.start()
    }


    /**
     * v3.38: the actual remove action behind BOTH remove entries.
     * keepFiles=true  -> "App Remove": archive GEO-Space files first
     *                    (Hides/Removed/), then uninstall the clone.
     * keepFiles=false -> "App + Data Remove": uninstall, then delete the
     *                    clone's GEO-Space data/obb/media files + archive.
     * Runs off the UI thread; always shows a result toast + refreshes home.
     */
    private fun removeClone(a: VApp, name: String, keepFiles: Boolean): Thread {
        val worker = Thread {
            try { BlackBoxCore.get().stopPackage(a.pkg, a.userId) } catch (_: Throwable) {}
            try { Notify.cancelForPackage(this, a.pkg) } catch (_: Throwable) {}
            var archPath: String? = null
            if (keepFiles) {
                // Archive FIRST while the folders definitely exist.
                archPath = try { Store.archiveCloneFiles(this, a.pkg)?.path } catch (_: Throwable) { null }
            }
            var resultMsg = ""
            try {
                BlackBoxCore.get().uninstallPackageAsUser(a.pkg, a.userId)
            } catch (t: Throwable) {
                resultMsg = t.message ?: t.javaClass.simpleName
            }
            if (!keepFiles) {
                try { Store.deleteCloneFiles(this, a.pkg) } catch (_: Throwable) {}
            }
            sp.edit().remove("name_${a.key}").remove("folder_${a.key}")
                .remove("netblock_${a.key}").remove("root_${a.key}").remove("devopts_${a.key}")
                .remove("hide_${a.key}").remove("safe_${a.key}")
                .remove("pin_${a.key}").apply()
            try { iconFile(a.key).delete() } catch (_: Throwable) {}
            try { AppTools.invalidateList() } catch (_: Throwable) {}
            val msgText = when {
                resultMsg.isNotBlank() -> "Remove $name: $resultMsg"
                keepFiles && archPath != null -> "✓ App Removed: $name — files saved for re-clone:\n$archPath"
                keepFiles -> "✓ App Removed: $name (no saved files found)"
                else -> "✓ App + Data Removed: $name and its Android files deleted"
            }
            runOnUiThread {
                FalconTheme.toast(this, msgText, true)
                if (!isFinishing && !isDestroyed) home()
            }
        }
        worker.start()
        return worker
    }

    /**
     * v3.37 remove dialog — THE 2 options, shown from EVERY remove path
     * (long-press app menu, Controls settings, Hidden apps):
     *   1) Remove app only — GEO-Space files (Android/data, Android/obb,
     *      Android/media/<pkg>) are SAVED to Hides/Removed/<pkg>_<time>/
     *      and restored automatically when the same app is cloned again.
     *   2) Remove app + files — app AND its files in the GEO-Space
     *      Android folders (plus any saved archive) are DELETED.
     * v3.37 fix: files are archived BEFORE uninstall (old code uninstalled
     * first, so the engine could delete external files before saving),
     * and the result toast always states which option ran.
     */
    private fun removeCloneDialog(a: VApp, name: String) {
        val hasFiles = try { Store.hasPreservedFiles(this, a.pkg) } catch (_: Throwable) { false }
        val liveInfo = try { Store.cloneFilesInfo(this, a.pkg) } catch (_: Throwable) { "" }
        val removeDialog = AlertDialog.Builder(this)
            .setTitle("Remove $name?")
            .setMessage(
                "Choose how to remove this clone:\n\n" +
                    "1) Remove app only — the app is removed, but its files " +
                    "(GEO-Space/Android/data, obb, media) are SAVED. Clone the " +
                    "same app again later and the old files/data are restored." +
                    (if (liveInfo.isNotBlank()) "\n   Files now: $liveInfo" else "") + "\n\n" +
                    "2) Remove app + files — the app AND its files in the " +
                    "GEO-Space Android folders are DELETED (cannot be undone)." +
                    (if (hasFiles) "\n\nSaved files from an earlier removal also exist; option 2 deletes them too, option 1 keeps them for re-clone." else "")
            )
            .setItems(arrayOf(
                "1) Remove app only (save files for re-clone)",
                "2) Remove app + delete its Android files"
            )) { _, w ->
                removeClone(a, name, keepFiles = w == 0)
            }
            .setNegativeButton("Cancel", null)
        FalconTheme.styleDialog(removeDialog.show())
    }

    /** v3.34: after a clone install/update, restore preserved files + toast. */
    private fun afterCloneInstalled(pkg: String, userId: Int, labelText: String) {
        Thread {
            val restored = try { Store.restorePreservedFiles(this, pkg, userId) } catch (_: Throwable) { false }
            if (restored) {
                runOnUiThread {
                    FalconTheme.toast(this, "✓ $labelText updated — old files/data restored", true)
                }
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
        val progress = AlertDialog.Builder(this).setTitle(title).setMessage("Working…").setCancelable(false).show().also { FalconTheme.styleDialog(it) }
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
        // v3.31 full status-overlay customization: 1-40 lines, mid/full
        // transparency, text + background colors, font size, icons on/off,
        // field multi-select, field order, auto-overlay. Nothing removed:
        // gamepad opacity/size and reset-positions stay below.
        val lines0 = StatusMetrics.lines()
        val alpha0 = StatusMetrics.alphaPct()
        val font0 = StatusMetrics.fontSize()
        var textColor = StatusMetrics.textColor()
        var bgColor = StatusMetrics.bgColor()
        var iconsOn = StatusMetrics.iconsOn()
        var fields = StatusMetrics.enabledFields().toMutableList()

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(4)) }
        val scroll = ScrollView(this).apply { addView(box) }
        fun lbl(t: String) = TextView(this).apply { text = t; setTextColor(0xffffffff.toInt()); textSize = 14f }
        fun seek(maxV: Int, prog: Int, onP: (Int) -> Unit) = SeekBar(this).apply {
            max = maxV; progress = prog
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s2: SeekBar?, pr: Int, u: Boolean) { onP(pr) }
                override fun onStartTrackingTouch(s2: SeekBar?) {}
                override fun onStopTrackingTouch(s2: SeekBar?) {}
            })
        }

        // Lines 1-20
        val lineLabel = lbl("Lines: $lines0 (1–40)")
        val lineBar = seek(39, lines0 - 1) { lineLabel.text = "Lines: ${it + 1} (1–40)" }
        box.addView(lineLabel); box.addView(lineBar)

        // Background transparency 5-95 (25 = mid, 55 default, 75 solid-ish, tap = full black)
        val alphaLabel = lbl("Background: $alpha0% (25 mid · 55 default · 75 solid · 100 full black · tap overlay = full black)")
        val alphaBar = seek(95, alpha0 - 5) { alphaLabel.text = "Background: ${it + 5}% (25 mid · 55 default · 75 solid · 100 full black · tap overlay = full black)" }
        box.addView(alphaLabel); box.addView(alphaBar)

        // Font size 8-16 (tenths)
        val fontLabel = lbl("Text size: $font0")
        val fontBar = seek(80, (font0 * 10).toInt() - 80) { fontLabel.text = "Text size: ${((it + 80) / 10.0)}" }
        box.addView(fontLabel); box.addView(fontBar)

        // Icons on/off (colored topic-matched SVG icons, no duplicates)
        val iconSw = android.widget.Switch(this).apply {
            text = if (iconsOn) "Status icons: ON (colored SVG)" else "Status icons: OFF (text only)"
            setTextColor(-1); isChecked = iconsOn
            setOnCheckedChangeListener { _, c ->
                iconsOn = c
                text = if (c) "Status icons: ON (colored SVG)" else "Status icons: OFF (text only)"
            }
        }
        box.addView(iconSw)

        // Auto status overlay for every clone open
        val autoSw = android.widget.Switch(this).apply {
            val on = sp.getBoolean("status_auto", false)
            text = if (on) "Auto status overlay on every open: ON" else "Auto status overlay on every open: OFF (games always auto)"
            setTextColor(-1); isChecked = on
            setOnCheckedChangeListener { _, c ->
                sp.edit().putBoolean("status_auto", c).apply()
                text = if (c) "Auto status overlay on every open: ON" else "Auto status overlay on every open: OFF (games always auto)"
            }
        }
        box.addView(autoSw)

        // Text color presets
        val textColorLabel = lbl("Text color: #%06X".format(textColor and 0xFFFFFF))
        val textColorNames = arrayOf("Neon blue", "White", "Cyan", "Green", "Amber", "Red", "Violet", "Black")
        val textColorVals = intArrayOf(
            0xFF00BFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFF00E5FF.toInt(), 0xFF69F0AE.toInt(),
            0xFFFFC107.toInt(), 0xFFFF5252.toInt(), 0xFFB388FF.toInt(), 0xFF000000.toInt()
        )
        val textColorBtn = android.widget.Button(this).apply {
            text = "Choose text color…"
            setOnClickListener {
                pick("Text color", textColorNames) { w ->
                    textColor = textColorVals[w]
                    textColorLabel.text = "Text color: ${textColorNames[w]} (#%06X)".format(textColor and 0xFFFFFF)
                }
            }
        }
        box.addView(textColorLabel); box.addView(textColorBtn)

        // Background color presets
        val bgColorLabel = lbl("Background color: #%06X".format(bgColor and 0xFFFFFF))
        val bgColorNames = arrayOf("Black 2.0", "Royal blue", "Dark navy", "Pure black", "Dark green", "Dark red", "Dark violet", "Dark grey")
        val bgColorVals = intArrayOf(
            0xFF080808.toInt(), 0xFF1A237E.toInt(), 0xFF0A1428.toInt(), 0xFF000000.toInt(),
            0xFF06231A.toInt(), 0xFF2A0606.toInt(), 0xFF170A2E.toInt(), 0xFF1B1B1B.toInt()
        )
        val bgColorBtn = android.widget.Button(this).apply {
            text = "Choose background color…"
            setOnClickListener {
                pick("Background color", bgColorNames) { w ->
                    bgColor = bgColorVals[w]
                    bgColorLabel.text = "Background color: ${bgColorNames[w]} (#%06X)".format(bgColor and 0xFFFFFF)
                }
            }
        }
        box.addView(bgColorLabel); box.addView(bgColorBtn)

        // Fields: multi-select (which lines show)
        val fieldsLabel = lbl("Shown: ${fields.size} fields")
        val fieldsBtn = android.widget.Button(this).apply {
            text = "Choose fields to show…"
            setOnClickListener {
                val all = StatusMetrics.ALL_FIELDS
                val labels = Array(all.size) { StatusMetrics.FIELD_LABELS[all[it]] ?: all[it] }
                val checked = BooleanArray(all.size) { fields.contains(all[it]) }
                FalconTheme.styleDialog(AlertDialog.Builder(this@Main).setTitle("Status fields")
                    .setMultiChoiceItems(labels, checked) { _, i, c -> checked[i] = c }
                    .setPositiveButton("OK") { _, _ ->
                        val picked = all.indices.filter { checked[it] }.map { all[it] }
                        fields = if (picked.isEmpty()) StatusMetrics.DEFAULT_FIELDS.toMutableList() else picked.toMutableList()
                        fieldsLabel.text = "Shown: ${fields.size} fields — ${fields.joinToString(" · ") { StatusMetrics.FIELD_LABELS[it] ?: it }}"
                    }
                    .setNegativeButton("Cancel", null).show())
            }
        }
        box.addView(fieldsLabel); box.addView(fieldsBtn)

        // Order: tap a field, then tap its new position
        val orderBtn = android.widget.Button(this).apply {
            text = "Change field order…"
            setOnClickListener {
                if (fields.size < 2) { FalconTheme.toast(this@Main, "Enable at least 2 fields first"); return@setOnClickListener }
                val names = Array(fields.size) { "${it + 1}. ${StatusMetrics.FIELD_LABELS[fields[it]] ?: fields[it]}" }
                FalconTheme.styleDialog(AlertDialog.Builder(this@Main).setTitle("1) Tap field to move")
                    .setItems(names) { _, from ->
                        FalconTheme.styleDialog(AlertDialog.Builder(this@Main).setTitle("2) Tap new position")
                            .setItems(names) { _, to ->
                                val f = fields.removeAt(from)
                                fields.add(to.coerceIn(0, fields.size), f)
                                fieldsLabel.text = "Shown: ${fields.size} fields — ${fields.joinToString(" · ") { StatusMetrics.FIELD_LABELS[it] ?: it }}"
                                FalconTheme.toast(this@Main, "Order saved on Save")
                            }
                            .setNegativeButton("Cancel", null).show())
                    }
                    .setNegativeButton("Cancel", null).show())
            }
        }
        box.addView(orderBtn)

        // Preview of current order
        box.addView(TextView(this).apply {
            text = "Now: ${fields.joinToString(" → ") { StatusMetrics.FIELD_LABELS[it] ?: it }}\n" +
                "• Drag overlay to move (position saved per app)\n" +
                "• Tap overlay = full black · tap outside = mid transparent\n" +
                "• Near a side the text shrinks automatically\n" +
                "• Shows FPS · ↓↑ speed · ping · CPU/GPU % + temps · all temps · power · battery · RAM · app data (1s + total) + app name · clock · storage\n" +
                "• “—” means Android blocks that reading on this phone (honest, never faked)"
            setTextColor(0xff00bfff.toInt()); textSize = 12f
        })

        FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("Status overlay settings")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                App.write(File(App.dir, "status_lines.txt"), (lineBar.progress + 1).toString())
                App.write(File(App.dir, "status_alpha_default.txt"), (alphaBar.progress + 5).toString())
                App.write(File(App.dir, "status_font.txt"), ((fontBar.progress + 80) / 10.0).toString())
                App.write(File(App.dir, "status_icons.txt"), if (iconsOn) "1" else "0")
                App.write(File(App.dir, "status_text_color.txt"), textColor.toString())
                App.write(File(App.dir, "status_bg_color.txt"), bgColor.toString())
                StatusMetrics.saveFields(fields)
                FalconTheme.toast(this, "Saved — reopen game / overlay to apply", true)
            }
            .setNeutralButton("Reset positions") { _, _ ->
                // Clear every per-app saved overlay position (status + pad layout).
                AppTools.list().map { it.pkg }.distinct().forEach { pkg ->
                    GameTools.cfg(pkg, "status_x").delete()
                    GameTools.cfg(pkg, "status_y").delete()
                    GameTools.cfg(pkg, "status_alpha").delete()
                }
                sp.edit().remove("stats_x").remove("stats_y").apply()
                FalconTheme.toast(this, "All overlay positions reset", true)
            }
            .setNegativeButton("Close", null).show())
    }

    private fun languageSettings() {
        val current = sp.getString("ui_language", "English") ?: "English"
        val choices = arrayOf("English", "සිංහල (Sinhala)")
        val checked = if (current.startsWith("සි")) 1 else 0
        FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("Language / භාෂාව")
            .setSingleChoiceItems(choices, checked) { d, which ->
                sp.edit().putString("ui_language", choices[which]).apply()
                d.dismiss()
                FalconTheme.toast(this, if (which == 0) "English selected" else "සිංහල තෝරා ඇත — restart GEO Space to apply", true)
            }
            .setMessage("Translation preference is synchronized across the GEO-Space settings screens.")
            .setNegativeButton("Close", null).show())
    }

    private fun advancedSettings() {
        val labels = arrayOf(
            "Live update checks: ${if (sp.getBoolean("live_updates", true)) "ON" else "OFF"}",
            "Smooth animations: ${if (sp.getBoolean("smooth_ui", true)) "ON" else "OFF"}",
            "Battery-aware refresh: ${if (sp.getBoolean("battery_refresh", true)) "ON" else "OFF"}",
            "Status overlay settings",
            "Power mode"
        )
        FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("Advanced options")
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> { val v = !sp.getBoolean("live_updates", true); sp.edit().putBoolean("live_updates", v).apply(); FalconTheme.toast(this, "Live update checks ${if (v) "ON" else "OFF"}") }
                    1 -> { val v = !sp.getBoolean("smooth_ui", true); sp.edit().putBoolean("smooth_ui", v).apply(); FalconTheme.toast(this, "Smooth animations ${if (v) "ON" else "OFF"}") }
                    2 -> { val v = !sp.getBoolean("battery_refresh", true); sp.edit().putBoolean("battery_refresh", v).apply(); FalconTheme.toast(this, "Battery-aware refresh ${if (v) "ON" else "OFF"}") }
                    3 -> statusOverlaySettings()
                    4 -> mode()
                }
            }.setNegativeButton("Close", null).show())
    }

    private fun modulesMenu() {
        val lines = Modules.statusLines(this)
        val titles = Modules.ADDONS.map { a ->
            val pkg = if (a.packages.isEmpty()) null else Modules.installed(this, a)
            a.title + if (a.packages.isEmpty()) " ✓ built-in"
                else if (pkg != null) " ✓ already installed"
                else " — not installed (tap = open, Get add-on below = download)"
        }.toTypedArray() + arrayOf(
            "Imported multi-OS files — open / remove",
            "Get add-on… (official download / install picked APK)"
        )
        val dlg = AlertDialog.Builder(this).setTitle("Add-on modules")
            .setMessage(lines)
            .setItems(titles) { _, w ->
                when {
                    w >= Modules.ADDONS.size + 1 -> getAddonMenu()
                    w >= Modules.ADDONS.size -> importedAddonFilesMenu()
                    else -> Modules.openAddon(this, Modules.ADDONS[w].id)
                }
            }
            .setNegativeButton("Close", null)
        FalconTheme.styleDialog(dlg.show())
    }

    /** v3.41: choose which add-on to get, then official page or picked-APK install. */
    private fun getAddonMenu() {
        val items = arrayOf(
            "Winlator (EXE / Windows) — official download page",
            "Linux runner (Termux / userspace) — official download page",
            "Vectras VM (ISO / disk image) — official download page",
            "IPA / macOS packages — compatibility explanation",
            "Shizuku — official page",
            "Install a picked add-on APK… (system installer confirms)"
        )
        pick("Get add-on", items) { w ->
            when (w) {
                0 -> Modules.getAddon(this, "winlator")
                1 -> Modules.getAddon(this, "linux")
                2 -> Modules.getAddon(this, "vectras")
                3 -> msg("IPA / macOS packages", Modules.needLine("ipa") + "\n\n" + Modules.needLine("macos") + "\n\nGEO-Space stages these files but does not claim to execute Apple frameworks on Android.")
                4 -> Modules.getAddon(this, "shizuku")
                else -> startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/vnd.android.package-archive")
                        .addCategory(Intent.CATEGORY_OPENABLE), REQ_ADDON_APK
                )
            }
        }
    }

    /**
     * v3.39: manager for imported .exe/.iso/.ipa files staged in
     * GEO-Space/Apps/EXE|ISO|IPA. Tap a file -> Open in its add-on / Remove.
     * "Remove all" deletes every imported EXE/ISO/IPA file.
     */
    private fun importedAddonFilesMenu() {
        val files = Modules.importedAddonFiles(this)
        if (files.isEmpty()) {
            msg("Imported files", "No external-OS files yet.\n\nPut files in GEO-Space/Apps/EXE, Apps/Linux, Apps/ISO, Apps/IPA or Apps/macOS, then open this again.")
            return
        }
        val labels = Array(files.size) {
            val f = files[it]
            val ext = Modules.extOf(f.name).uppercase()
            val addon = Modules.addonForExt(Modules.extOf(f.name))
            val state = if (addon != null && Modules.installed(this, addon) != null) "add-on ready" else "add-on not installed"
            "$ext  ${f.name}  (${Modules.sizeText(f)})\n$state"
        }
        pick("Imported multi-OS files — tap file", labels) { i ->
            val f = files[i]
            val ext = Modules.extOf(f.name)
            val addon = Modules.addonForExt(ext)
            val addonName = addon?.title ?: "add-on"
            val items = arrayOf(
                "Open in $addonName",
                "Remove this file",
                "Remove ALL imported multi-OS files",
                "Cancel"
            )
            pick("${f.name} (${Modules.sizeText(f)})", items) { w ->
                when (w) {
                    0 -> Thread {
                        try { Modules.openFile(this, Uri.fromFile(f), f.name) }
                        catch (t: Throwable) { App.logThrowable("Open imported ${f.name}", t) }
                    }.start()
                    1 -> confirm("Remove ${f.name} from GEO-Space? This deletes the file.") {
                        Thread {
                            val ok = Modules.removeImportedFile(f)
                            runOnUiThread {
                                FalconTheme.toast(this, if (ok) "Removed ${f.name} ✓" else "Could not remove ${f.name}", true)
                            }
                        }.start()
                    }
                    2 -> confirm("Remove ALL imported multi-OS files (${files.size}) from GEO-Space?") {
                        Thread {
                            val n = Modules.removeAllImportedFiles(this)
                            runOnUiThread {
                                FalconTheme.toast(this, if (n > 0) "Removed $n imported file(s) ✓" else "Nothing to remove", true)
                            }
                        }.start()
                    }
                }
            }
        }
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
        FalconTheme.styleDialog(AlertDialog.Builder(this)
            .setTitle("Folder info & setup guide")
            .setMessage(
                "Folder:\n${Store.root(this).path}\n\nFiles waiting in Imports: $found\n\n" +
                    "1. Copy your .apk / .apks / .xapk / .apkm files into the Imports folder (EXE → Apps/EXE, ISO → Apps/ISO, IPA → Apps/IPA).\n" +
                    "2. Tap Open folder below, then Import from folder.\n" +
                    "3. Tap the app on the home page to run it. EXE opens in Winlator, ISO in Vectras/QEMU when that add-on is installed.\n\n" +
                    "Split APKs: use Add → Import and select the base APK and all its splits together.\n\n" +
                    "32-bit only apps cannot run on a 64-bit phone."
            )
            .setPositiveButton("Open folder") { _, _ -> folder() }
            .setNegativeButton("Close", null)
            .show())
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
            appendLine("Android/media/ – cloned app media")
            appendLine("Apps/APK|APKS|XAPK|APKM|IPA|EXE|ISO")
            appendLine("Download/ + Downloads/  Shared/  Private/  Hides/")
            appendLine()
            appendLine("Put APK / APKS / XAPK in Imports (${apks.size} found).")
        }
        val dialog = AlertDialog.Builder(this).setTitle("GEO-Space folder")
            .setMessage(msg)
            .setNegativeButton("Close", null)
        if (apks.isNotEmpty()) dialog.setPositiveButton("Import from folder") { _, _ ->
            multi("Imports", Array(apks.size) { apks[it].name }) { picked -> importFiles(picked.map { Uri.fromFile(apks[it]) }) }
        }
        FalconTheme.styleDialog(dialog.show())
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
                    FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle(f.name)
                        .setItems(arrayOf("Open / view", "Share to primary apps", "Export to Downloads", "Export to GEO Download", "Delete")) { _, c ->
                            when (c) {
                                0 -> try {
                                    startActivity(Intent.createChooser(
                                        Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(f), "*/*")
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), f.name))
                                } catch (t: Throwable) { FalconTheme.toast(this, t.message ?: "Could not open") }
                                1 -> ShareBridge.shareOut(this, f)
                                2 -> {
                                    val d = ShareBridge.exportToPrimaryDownloads(this, f)
                                    FalconTheme.toast(this, if (d != null) "→ ${d.path}" else "Export failed", true)
                                }
                                3 -> {
                                    val d = ShareBridge.exportToGeoDownloads(this, f)
                                    FalconTheme.toast(this, if (d != null) "→ ${d.path}" else "Export failed", true)
                                }
                                4 -> { f.delete(); FalconTheme.toast(this, "Deleted") }
                            }
                        }.show())
                }
            }
            FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("Shared Folder")
                .setMessage("Primary ↔ Falcon OS\n${dir.path}")
                .setItems(labels.toTypedArray()) { _, w -> acts[w]() }
                .setNegativeButton("Close", null).show())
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
                else FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("Encrypt from Shared")
                    .setItems(Array(shared.size) { shared[it].name }) { _, w ->
                        try {
                            val out = PrivateVault.encryptFile(this, shared[w])
                            FalconTheme.toast(this, "Encrypted → ${out.name}", true)
                        } catch (t: Throwable) {
                            msg("Encrypt failed", t.message ?: "?")
                        }
                    }.setNegativeButton("Cancel", null).show())
            }
            for (v in vaults) {
                labels.add("🔓 ${v.name}")
                actions.add {
                    try {
                        val dest = File(cacheDir, v.name.removeSuffix(".vault"))
                        PrivateVault.decryptFile(this, v, dest)
                        ShareBridge.shareOut(this, dest)
                        FalconTheme.toast(this, "Decrypted (share sheet)")
                    } catch (t: Throwable) {
                        msg("Decrypt failed", t.message ?: "Wrong lock / corrupt")
                    }
                }
            }
            for (p in plain) {
                labels.add("📄 ${p.name}")
                actions.add {
                    FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle(p.name)
                        .setItems(arrayOf("Encrypt to vault", "Share out", "Delete")) { _, c ->
                            when (c) {
                                0 -> try {
                                    PrivateVault.encryptFile(this, p); p.delete()
                                    FalconTheme.toast(this, "Encrypted")
                                } catch (t: Throwable) { msg("Error", t.message ?: "?") }
                                1 -> ShareBridge.shareOut(this, p)
                                2 -> { p.delete(); FalconTheme.toast(this, "Deleted") }
                            }
                        }.show())
                }
            }
            if (labels.size == 1) labels.add("(no vault files yet)")
            FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("Private Storage (AES vault)")
                .setMessage("${dir.path}\nFingerprint: ${PrivateVault.fingerprint(this)}")
                .setItems(labels.toTypedArray()) { _, w -> if (w < actions.size) actions[w]() }
                .setNegativeButton("Close", null).show())
        }
        if (Lock.isOn(this)) { Lock.relock(); Lock.gate(this) { run() } }
        else {
            msg("Private Storage", "Set an App lock first (Menu → App lock). Vault uses your lock PIN as the key.\n\n${dir.path}")
        }
    }

    private fun showHiddenApps() {
        val all = AppTools.list().filter { sp.getBoolean("hide_${it.key}", false) }
        if (all.isEmpty()) return msg("Hidden apps", "No hidden apps.")
        val run = {
            val labels = Array(all.size) { label(all[it]) }
            FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("Hidden apps (${all.size})")
                .setItems(labels) { _, w ->
                    val a = all[w]
                    FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle(label(a))
                        // v3.37: Remove was MISSING here (hidden clones could
                        // never be removed from this screen). It now opens
                        // the same 2-option remove dialog as everywhere else.
                        .setItems(arrayOf("Show (unhide)", "Open", "Remove hide + open menu", "Remove clone…")) { _, c ->
                            when (c) {
                                0 -> {
                                    sp.edit().putBoolean("hide_${a.key}", false).apply()
                                    Thread { cache = loadTiles(); runOnUiThread { home() } }.start()
                                    FalconTheme.toast(this, "Visible again")
                                }
                                1 -> launch(a)
                                2 -> {
                                    sp.edit().putBoolean("hide_${a.key}", false).apply()
                                    Thread { cache = loadTiles(); runOnUiThread { home(); appMenu(a) } }.start()
                                }
                                3 -> removeCloneDialog(a, label(a))
                            }
                        }.setNegativeButton("Close", null).show())
                }.setNegativeButton("Close", null).show())
        }
        if (!Lock.isOn(this)) {
            msg("Hides is locked", "Set an App lock first (Menu → App lock). Hidden apps stay protected by the same lock.")
        } else { Lock.relock(); Lock.gate(this) { run() } }
    }

    private fun styles() = pick("OS style", STYLES) { sp.edit().putInt("style", it).apply(); home() }

    private fun mode() = pick(
        "Falcon power mode",
        arrayOf(
            "⚡ Ultra Performance (fastest — sustained perf, screen held, fast status)",
            "Balanced / Eco (normal)",
            "🔋 Battery Saver (slow status sampling, no sustained perf)",
            "Light (battery save, no animations)"
        )
    ) {
        sp.edit()
            .putInt("power_mode", it)
            .putBoolean("perf", it == 0)
            .putBoolean("light", it == 3)
            .apply()
        applyPrefs()
        msg(
            "Mode set",
            when (it) {
                0 -> "Ultra Performance: sustained performance ON, screen held while open, status overlay updates every 0.5s. Highest battery use."
                2 -> "Battery Saver: sustained performance OFF, status overlay updates every 2.5s, ping sampling reduced. Longer battery life."
                3 -> "Light: battery save, animations reduced, status overlay updates every 2.5s."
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
                FalconTheme.toast(this, "Blocked by Do Not Disturb")
            }
        }
    }

    private fun storageUsage() {
        Thread {
            val sizes = try {
                AppTools.list().map { it to (AppTools.codeSize(it) + AppTools.dataSize(it) + AppTools.externalSize(it)) }
                    .sortedByDescending { it.second }
            } catch (t: Throwable) { App.logThrowable("Storage usage", t); return@Thread }
            val max = sizes.firstOrNull()?.second?.coerceAtLeast(1L) ?: 1L
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                                val rows = sizes.map { (a, n) ->
                    "${StorageChart.dots[sizes.indexOfFirst { it.first === a } % StorageChart.dots.size]} ${label(a)} • Space ${a.userId + 1}\n" + "█".repeat((n * 12 / max).toInt().coerceAtLeast(1)) + "  ${n / 1048576} MB"
                }
                val panel = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(0xFF080808.toInt())
                    addView(StorageChart(this@Main, sizes.map { it.second }), -1, -2)
                }
                val builder = android.app.AlertDialog.Builder(this).setCustomTitle(panel)
                    .setItems((rows + "Falcon OS cache - tap to clear").toTypedArray()) { _, i ->
                    if (i == sizes.size) {
                        Thread { cacheDir.listFiles()?.forEach { it.deleteRecursively() } }.start()
                        return@setItems
                    }
                    val a = sizes[i].first
                    pick(label(a), arrayOf("Clear cache", "Clear all data")) { w ->
                        val clear = {
                            Thread {
                                try {
                                    if (w == 0) AppTools.clearCache(a) else BlackBoxCore.get().clearPackage(a.pkg, a.userId)
                                    runOnUiThread { storageUsage() }
                                } catch (t: Throwable) { App.logThrowable("Clear ${a.pkg}", t) }
                            }.start()
                        }
                        if (w == 0) clear() else confirm("Delete all data of ${label(a)}?") { clear() }
                    }
                }
                FalconTheme.styleDialog(builder.show())
            }
        }.start()
    }

    private fun storage() = pick("Storage", arrayOf("500 MB", "1 GB", "2 GB", "4 GB", "Custom", "Usage chart / clear per app")) { w ->
        if (w == 5) { storageUsage(); return@pick }
        if (w < 4) {
            sp.edit().putInt("quota", intArrayOf(500, 1024, 2048, 4096)[w]).apply()
            home()
            return@pick
        }
        val e = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            hint = "MB"
        }
        FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("Custom MB").setView(e)
            .setPositiveButton("OK") { _, _ ->
                e.text.toString().toIntOrNull()?.takeIf { it > 0 }?.let { sp.edit().putInt("quota", it).apply() }
                home()
            }.show())
    }

    /** Android only lets the user change Private DNS, so copy the host and open settings. */
    private fun customDns() {
        fun useDns(host: String) {
            (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                .setPrimaryClip(android.content.ClipData.newPlainText("dns", host))
            FalconTheme.toast(this, "Copied $host - paste it under Private DNS", true)
            go(Settings.ACTION_WIRELESS_SETTINGS)
        }
        val hosts = arrayOf("one.one.one.one", "dns.google", "dns.adguard-dns.com")
        pick("Custom DNS", arrayOf("Cloudflare", "Google", "AdGuard (blocks ads)", "Type my own")) { i ->
            if (i < hosts.size) useDns(hosts[i]) else {
                val e = EditText(this).apply { hint = "dns.example.com" }
                FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("DNS host name").setView(e)
                    .setPositiveButton("OK") { _, _ ->
                        e.text.toString().trim().takeIf { it.isNotEmpty() }?.let { useDns(it) }
                    }.show())
            }
        }
    }

    private fun network() {
        val fastOn = sp.getBoolean("fast_net", true)
        pick("Network", arrayOf(
            if (fastOn) "⚡ Fast loading: ON (low-latency Wi-Fi lock)" else "Fast loading: OFF",
            "Wi-Fi", "Mobile data", "VPN", "Private DNS / Network", "Location", "Custom DNS"
        )) { w ->
            if (w == 6) {
                customDns()
            } else if (w == 0) {
                val nowOn = !fastOn
                sp.edit().putBoolean("fast_net", nowOn).apply()
                try { (applicationContext as? App)?.refreshFastNetworkLocks() } catch (_: Throwable) {}
                FalconTheme.toast(this,
                    if (nowOn) "Fast loading ON — cloned apps load without Wi-Fi power-save stalls"
                    else "Fast loading OFF — normal Wi-Fi power saving", true)
            } else {
                go(arrayOf(
                    Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_DATA_ROAMING_SETTINGS, "android.settings.VPN_SETTINGS",
                    Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_LOCATION_SOURCE_SETTINGS
                )[w - 1])
            }
        }
    }

    /**
     * v3.27 Notifications control center: master ON/OFF switch (applies
     * instantly to Falcon OS + clone notifications), Android permission
     * status, and a test notification. No Play Services is ever mentioned
     * or required — everything uses the platform NotificationManager.
     */
    private fun notificationsSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val onNow = Notify.isOn(this)
        val sw = android.widget.Switch(this).apply {
            text = if (onNow) "Falcon OS notifications: ON" else "Falcon OS notifications: OFF"
            setTextColor(-1)
            isChecked = onNow
            setOnCheckedChangeListener { _, checked ->
                Notify.setOn(this@Main, checked)
                text = if (checked) "Falcon OS notifications: ON" else "Falcon OS notifications: OFF"
                FalconTheme.toast(this@Main,
                    if (checked) "Notifications ON — clone alerts show in real time"
                    else "Notifications OFF — all Falcon OS alerts stopped")
            }
        }
        box.addView(sw)
        // v3.29: launch notifications stay OFF unless asked (spec: no launch spam).
        val launchSw = android.widget.Switch(this).apply {
            val lon = sp.getBoolean("launch_notif", false)
            text = if (lon) "Launch notifications: ON" else "Launch notifications: OFF"
            setTextColor(-1)
            isChecked = lon
            setOnCheckedChangeListener { _, checked ->
                sp.edit().putBoolean("launch_notif", checked).apply()
                text = if (checked) "Launch notifications: ON" else "Launch notifications: OFF"
            }
        }
        box.addView(launchSw)
        val permLine = when {
            Build.VERSION.SDK_INT < 33 -> "Android permission: allowed (Android < 13 needs no prompt)"
            notificationAccessGranted() -> "Android permission: allowed ✓"
            else -> "Android permission: not allowed — tap below to allow it in Android settings"
        }
        box.addView(text(permLine, 13f, NEON).apply { gravity = Gravity.START })
        box.addView(text(
            "When ON, cloned-app notifications appear instantly as the clone posts them, plus Falcon OS launch/install alerts with the app icon. No Google Play Services needed.",
            13f, -1).apply { gravity = Gravity.START })
        FalconTheme.styleDialog(AlertDialog.Builder(this)
            .setTitle("Notifications")
            .setView(box)
            .setPositiveButton("Test notification") { _, _ ->
                Notify.setOn(this, true)
                Notify.show(this, "Test", "Falcon OS notifications are working ✓")
            }
            .setNeutralButton("Android notification settings") { _, _ -> openNotificationSettings() }
            .setNegativeButton("Close", null)
            .show())
    }

    private fun record() {
        if (Recorder.running) {
            stopService(Intent(this, Recorder::class.java))
            FalconTheme.toast(this, "Recording stopped")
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

    private fun missingFalconRuntimePermissions(): List<String> {
        if (Build.VERSION.SDK_INT < 23) return emptyList()
        val declared = declaredHostPermissions()
        val candidates = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.CALL_PHONE
        )
        if (Build.VERSION.SDK_INT >= 26) candidates.add(Manifest.permission.READ_PHONE_NUMBERS)
        candidates.addAll(listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.READ_CONTACTS, Manifest.permission.READ_CALENDAR))
        if (Build.VERSION.SDK_INT >= 31) candidates.addAll(listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN))
        if (Build.VERSION.SDK_INT >= 33) candidates.addAll(listOf(Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO))
        if (Build.VERSION.SDK_INT < 30) {
            candidates.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            candidates.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        candidates.addAll(listOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS,
            Manifest.permission.SEND_SMS, Manifest.permission.WRITE_CONTACTS, Manifest.permission.WRITE_CALENDAR))
        if (Build.VERSION.SDK_INT >= 29) candidates.add(Manifest.permission.ACTIVITY_RECOGNITION)
        if (Build.VERSION.SDK_INT >= 33) candidates.addAll(listOf(Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.NEARBY_WIFI_DEVICES))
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
        // v3.27: notifications are controlled by Menu → Notifications (ON/OFF
        // switch). Never nag at startup and never mention Play Services.
        if (missingFalconRuntimePermissions().isNotEmpty()) add("Phone / call-log and legacy storage permissions for compatible cloned apps")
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
        FalconTheme.styleDialog(AlertDialog.Builder(this)
            .setTitle("GEO-Space permissions")
            .setMessage(details)
            .setPositiveButton("Review missing access") { _, _ ->
                permissionFlowActive = true
                permissionFlowStage = 0
                advanceStartupAccessFlow()
            }
            .setNegativeButton("Not now", null)
            .show())
    }

    private fun advanceStartupAccessFlow() {
        if (!permissionFlowActive || isFinishing || isDestroyed) return
        when (permissionFlowStage) {
            0 -> {
                permissionFlowStage = 1
                // v3.27: no notification prompt in the startup flow at all.
                // Users control notifications from Menu → Notifications.
                advanceStartupAccessFlow()
            }
            1 -> {
                permissionFlowStage = 2
                val missing = missingFalconRuntimePermissions()
                if (missing.isNotEmpty()) {
                    FalconTheme.styleDialog(AlertDialog.Builder(this)
                        .setTitle("Falcon OS app compatibility permissions")
                        .setMessage("Some cloned apps use phone, call-log or shared-storage APIs. Only grant these permissions if you trust the apps you clone. Call-log access can expose call history and phone numbers.")
                        .setPositiveButton("Request missing permissions") { _, _ ->
                            try {
                                requestPermissions(missing.toTypedArray(), requestRuntimeAccessCode)
                            } catch (t: Throwable) {
                                App.logThrowable("Request Falcon OS runtime permissions failed", t)
                                advanceStartupAccessFlow()
                            }
                        }
                        .setNegativeButton("Skip") { _, _ -> advanceStartupAccessFlow() }
                        .show())
                    return
                }
                advanceStartupAccessFlow()
            }
            2 -> {
                permissionFlowStage = 3
                if (Build.VERSION.SDK_INT >= 30 && allFilesAccessDeclared() && !fullStorageAccessGranted()) {
                    FalconTheme.styleDialog(AlertDialog.Builder(this)
                        .setTitle("Allow all-files access")
                        .setMessage("The Falcon OS engine declares all-files access for cloned-app shared-storage compatibility. This grants broad access to shared files. Allow it only if you trust your cloned apps; APK import itself continues to work with the file picker.")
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
                        .show())
                    return
                }
                advanceStartupAccessFlow()
            }
            3 -> {
                permissionFlowStage = 4
                if (!overlayAccessGranted()) {
                    FalconTheme.styleDialog(AlertDialog.Builder(this)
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
                        .show())
                    return
                }
                advanceStartupAccessFlow()
            }
            4 -> {
                permissionFlowStage = 5
                if (Build.VERSION.SDK_INT >= 23 && !batteryOptimizationIgnored()) {
                    FalconTheme.styleDialog(AlertDialog.Builder(this)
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
                        .show())
                    return
                }
                advanceStartupAccessFlow()
            }
            else -> {
                permissionFlowActive = false
                permissionFlowStage = 0
                App.log("Startup permission review completed: notifications=${notificationAccessGranted()}, runtimeMissing=${missingFalconRuntimePermissions()}, allFiles=${fullStorageAccessGranted()}, overlay=${overlayAccessGranted()}, batteryExempt=${batteryOptimizationIgnored()}")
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
            App.log("Falcon OS runtime permission results: ${permissions.zip(grantResults.toList()).joinToString { (name, result) -> "$name=${result == PackageManager.PERMISSION_GRANTED}" }}")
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
            append("Phone / call-log / legacy storage permissions missing: ").append(missingFalconRuntimePermissions().joinToString().ifBlank { "none" }).append('\n')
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
        FalconTheme.styleDialog(dialog.show())
    }

    private fun toggleBootAutoStart() {
        val enabled = sp.getBoolean("auto_start_bubble", false)
        if (enabled) {
            sp.edit().putBoolean("auto_start_bubble", false).apply()
            FalconTheme.toast(this, "Falcon Menu auto-start disabled")
            return
        }
        if (!overlayAccessGranted()) {
            FalconTheme.styleDialog(AlertDialog.Builder(this)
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
                .show())
            return
        }
        sp.edit().putBoolean("auto_start_bubble", true).apply()
        FalconTheme.toast(this, "Falcon Menu will start after reboot", true)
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
            append("Storage used: ").append(used / 1048576).append(" MB / ").append(sp.getInt("quota", 1024)).append(" MB\n")
            append("Crash log: ").append(if (File(App.dir, "log.txt").exists()) "available" else "empty")
        }
        App.log("Engine health checked: $state")
        msg("GEO-Space engine health", report)
    }

    private fun shareDiagnostics() {
        FalconTheme.styleDialog(AlertDialog.Builder(this)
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
            }.show())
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
            appendLine("Virtual engine: Falcon OS")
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
        FalconTheme.styleDialog(AlertDialog.Builder(this)
            .setTitle("About")
            .setView(tv)
            .setPositiveButton("Engine") { _, _ -> engines() }
            .setNegativeButton("Close", null)
            .show())
    }

    /** v3.29 Performance center: power mode + fast loading + smooth/auto options in one place. */
    private fun performance() {
        val pm = sp.getInt("power_mode", 1)
        val fastOn = sp.getBoolean("fast_net", true)
        val launchOn = sp.getBoolean("launch_notif", false)
        val items = arrayOf(
            "Power mode: ${arrayOf("Ultra Performance", "Balanced", "Battery Saver", "Light")[pm.coerceIn(0, 3)]}",
            if (fastOn) "Fast loading: ON (low-latency Wi-Fi lock)" else "Fast loading: OFF",
            if (launchOn) "Launch notifications: ON" else "Launch notifications: OFF",
            if (sp.getBoolean("status_auto", false)) "Auto status overlay every open: ON" else "Auto status overlay every open: OFF (games always auto)",
            "Status overlay speed follows power mode (Ultra 0.5s · Balanced 1s · Saver/Light 2.5s)",
            "Close"
        )
        pick("Performance — ultra fast · battery save · smooth", items) { w ->
            when (w) {
                0 -> mode()
                1 -> network()
                2 -> notificationsSettings()
                3 -> {
                    val now = !sp.getBoolean("status_auto", false)
                    sp.edit().putBoolean("status_auto", now).apply()
                    FalconTheme.toast(this, if (now) "Auto status overlay ON for every clone open" else "Auto status overlay OFF (games still auto)", true)
                }
                4 -> msg("Performance", "Status sampling: Ultra 0.5s, Balanced 1s, Battery Saver/Light 2.5s.\nUltra = sustained performance + screen held + fast Wi-Fi lock (most battery).\nBattery Saver = no sustained perf, slower sampling, longer battery.\nLight = battery save, no animations.\nFast loading lock is held only in the GEO-Space main process (v3.28+).")
                else -> {}
            }
        }
    }

    /** v3.29 Intents: clone <-> primary routing in one list (spec: intent options filter). */
    private fun intentsScreen() {
        val clones = try { AppTools.list() } catch (_: Throwable) { emptyList() }
        if (clones.isEmpty()) return msg("Intents", "No cloned apps yet. Add apps first, then use Intents to route between Falcon OS and the phone.")
        val labels = Array(clones.size) { "${label(clones[it])}  •  Space ${clones[it].userId + 1}\n${clones[it].pkg}" }
        FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle("Intents — Falcon OS <-> phone")
            .setItems(labels) { _, w ->
                val a = clones[w]
                val name = label(a)
                FalconTheme.styleDialog(AlertDialog.Builder(this).setTitle(name)
                    .setItems(arrayOf(
                        "Open inside Falcon OS",
                        "Open the phone copy (primary)",
                        "Share a file to this clone (via Shared Folder)",
                        "Copy package name"
                    )) { _, c ->
                        when (c) {
                            0 -> launch(a)
                            1 -> {
                                val li = packageManager.getLaunchIntentForPackage(a.pkg)
                                if (li != null) startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                else msg("Intents", "${a.pkg} is not installed on the phone (imported copy only).")
                            }
                            2 -> {
                                val dir = Store.shared(this)
                                ShareBridge.shareOut(this, dir)
                                FalconTheme.toast(this, "Shared Folder: ${dir.path}", true)
                            }
                            else -> {
                                val cm = getSystemService(android.content.ClipboardManager::class.java)
                                cm?.setPrimaryClip(android.content.ClipData.newPlainText("pkg", a.pkg))
                                FalconTheme.toast(this, "Package copied")
                            }
                        }
                    }
                    .setNegativeButton("Close", null).show())
            }
            .setNegativeButton("Close", null).show())
    }

    private fun shot() {
        if (Recorder.running) {
            FalconTheme.toast(this, "Stop recording first")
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

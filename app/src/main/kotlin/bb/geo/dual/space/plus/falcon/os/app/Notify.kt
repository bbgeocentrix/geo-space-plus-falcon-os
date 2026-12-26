package bb.geo.dual.space.plus.falcon.os.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import java.util.concurrent.atomic.AtomicInteger

/**
 * Falcon OS notifications for cloned-app events.
 * Channel: "falcon" — title prefixed with Falcon OS.
 *
 * v3.25.2: notifications use ONLY the platform NotificationManager.
 * No Google Play Services / Firebase / FCM dependency anywhere in the host
 * app, so Falcon OS clone notifications work on devices without GMS
 * (de-Googled ROMs, Huawei/Honor, emulators) exactly as on Pixel/Samsung.
 */
object Notify {
    private const val CHANNEL = "falcon"
    private val seq = AtomicInteger(100)
    // v3.41: notification ids posted per clone package, so they can be
    // auto-removed the moment that clone closes (app close -> cancel).
    private val byPkg = java.util.concurrent.ConcurrentHashMap<String, MutableSet<Int>>()

    /**
     * v3.27 master switch (Menu → Notifications). Default ON.
     * The same "notif_on" pref gates clone notifications inside the engine
     * (patch.py hook 12), so OFF stops every Falcon OS notification at once.
     */
    fun isOn(c: Context): Boolean = try {
        c.getSharedPreferences("s", 0).getBoolean("notif_on", true)
    } catch (_: Throwable) { true }

    fun setOn(c: Context, on: Boolean) {
        try { c.getSharedPreferences("s", 0).edit().putBoolean("notif_on", on).apply() } catch (_: Throwable) {}
        App.log("Notifications ${if (on) "ON" else "OFF"} (Falcon OS master switch)")
    }

    fun ensure(c: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        try {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) != null) return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Falcon OS", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Cloned app status from Falcon OS"
                }
            )
        } catch (t: Throwable) {
            App.logThrowable("Notify channel", t)
        }
    }

    fun show(
        c: Context,
        title: String,
        text: String,
        largeIcon: Drawable? = null,
        id: Int = seq.incrementAndGet()
    ) {
        try {
            if (!isOn(c)) return
            ensure(c)
            val open = PendingIntent.getActivity(
                c, id,
                Intent(c, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val b = if (Build.VERSION.SDK_INT >= 26)
                Notification.Builder(c, CHANNEL)
            else
                @Suppress("DEPRECATION")
                Notification.Builder(c)
            b.setContentTitle("Falcon OS · $title")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentIntent(open)
                .setAutoCancel(true)
            try { largeIcon?.let { b.setLargeIcon(toBitmap(it)) } } catch (t: Throwable) {
                App.logThrowable("Notify large icon", t)
            }
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            // Android 13+: if POST_NOTIFICATIONS was denied, notify() silently
            // drops the post. Never crash and never retry-loop; Main's startup
            // access check re-asks the user. Log once so Crash log shows why.
            if (Build.VERSION.SDK_INT >= 33 &&
                c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) {
                App.log("Notify skipped: POST_NOTIFICATIONS not granted (Falcon OS · $title)")
                return
            }
            nm.notify(id, b.build())
            // v3.41: host notifications (install/test) are remembered under
            // the host key so cancelAll() can clear them too. cloneEvent()
            // passes its own id and is remembered per package before calling.
            rememberId(c, null, id)
        } catch (t: Throwable) {
            App.logThrowable("Notify.show", t)
        }
    }

    private fun rememberId(c: Context, pkg: String?, id: Int) {
        try {
            val key = pkg ?: "__host__"
            byPkg.getOrPut(key) { java.util.Collections.synchronizedSet(mutableSetOf<Int>()) }.add(id)
            val ids = byPkg[key]?.toSet() ?: emptySet()
            c.getSharedPreferences("s", 0).edit().putStringSet("notif_ids_$key", ids.map { it.toString() }.toSet()).apply()
        } catch (_: Throwable) {}
    }

    /** v3.41: remove every Falcon OS notification posted for [pkg]. */
    fun cancelForPackage(c: Context, pkg: String) {
        try {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            val mem = byPkg.remove(pkg)?.toList().orEmpty()
            val saved = try {
                c.getSharedPreferences("s", 0).getStringSet("notif_ids_$pkg", emptySet())
                    ?.mapNotNull { it.toIntOrNull() } ?: emptyList()
            } catch (_: Throwable) { emptyList() }
            (mem + saved).distinct().forEach { nm.cancel(it) }
            try { c.getSharedPreferences("s", 0).edit().remove("notif_ids_$pkg").apply() } catch (_: Throwable) {}
        } catch (_: Throwable) {}
    }

    /** v3.41: remove ALL Falcon OS notifications (host + every clone). */
    fun cancelAll(c: Context) {
        try {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            val sp = c.getSharedPreferences("s", 0)
            val keys = byPkg.keys.toList()
            keys.forEach { cancelForPackage(c, it) }
            try {
                sp.all.keys.filter { it.startsWith("notif_ids_") }.forEach { k ->
                    try {
                        sp.getStringSet(k, emptySet())?.mapNotNull { it.toIntOrNull() }?.forEach { nm.cancel(it) }
                    } catch (_: Throwable) {}
                }
                sp.edit().apply {
                    sp.all.keys.filter { it.startsWith("notif_ids_") }.forEach { remove(it) }
                }.apply()
            } catch (_: Throwable) {}
        } catch (_: Throwable) {}
    }

    fun installOk(c: Context, name: String, pkg: String) =
        show(c, "Installed", "$name ($pkg) is ready in Falcon OS")

    fun installFail(c: Context, name: String, reason: String) =
        show(c, "Install failed", "$name — $reason")

    /** Runtime-start notice for a cloned app (shown once per launch, with icon). */
    fun launch(c: Context, name: String) =
        show(c, "Launching", name)

    /** Cloned-app runtime notice: Falcon OS + app name + icon + details.
     *  v3.41: tracked per package so it auto-removes when the clone closes. */
    fun cloneEvent(c: Context, appName: String, pkg: String, event: String, icon: Drawable? = null) {
        val id = seq.incrementAndGet()
        rememberId(c, pkg, id)
        show(c, event, "$appName ($pkg) — Falcon OS", icon, id)
    }

    fun stopped(c: Context, name: String) =
        show(c, "Stopped", name)

    private fun toBitmap(d: Drawable): Bitmap {
        if (d is BitmapDrawable && d.bitmap != null) return d.bitmap
        val w = (d.intrinsicWidth.takeIf { it > 0 } ?: 96)
        val h = (d.intrinsicHeight.takeIf { it > 0 } ?: 96)
        val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bm)
        d.setBounds(0, 0, canvas.width, canvas.height)
        d.draw(canvas)
        return bm
    }
}

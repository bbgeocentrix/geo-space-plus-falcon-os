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
 * Channels: "falcon" (default) + "falcon_clone" (HIGH — so clone posts are received
 * even when the phone is quiet). No Google Play Services / FCM dependency.
 *
 * v3.61: clone receive reliability — HIGH channel, category MESSAGE, lights,
 * and explicit grant check with one-shot log. Engine still gates on notif_on.
 */
object Notify {
    private const val CHANNEL = "falcon"
    private const val CHANNEL_CLONE = "falcon_clone"
    private val seq = AtomicInteger(100)
    private val byPkg = java.util.concurrent.ConcurrentHashMap<String, MutableSet<Int>>()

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
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Falcon OS", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "Falcon OS status"
                    }
                )
            }
            // v3.61: HIGH so clone notifications actually surface (receive fix).
            val existing = nm.getNotificationChannel(CHANNEL_CLONE)
            if (existing == null || existing.importance < NotificationManager.IMPORTANCE_HIGH) {
                try { if (existing != null) nm.deleteNotificationChannel(CHANNEL_CLONE) } catch (_: Throwable) {}
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_CLONE, "Falcon OS · Cloned apps", NotificationManager.IMPORTANCE_HIGH).apply {
                        description = "Live notifications from apps running inside Falcon OS"
                        enableLights(true)
                        enableVibration(true)
                        setShowBadge(true)
                    }
                )
            }
        } catch (t: Throwable) {
            App.logThrowable("Notify channel", t)
        }
    }

    fun show(
        c: Context,
        title: String,
        text: String,
        largeIcon: Drawable? = null,
        id: Int = seq.incrementAndGet(),
        cloneChannel: Boolean = false
    ) {
        try {
            if (!isOn(c)) return
            ensure(c)
            val open = PendingIntent.getActivity(
                c, id,
                Intent(c, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val channel = if (cloneChannel) CHANNEL_CLONE else CHANNEL
            val b = if (Build.VERSION.SDK_INT >= 26)
                Notification.Builder(c, channel)
            else
                @Suppress("DEPRECATION")
                Notification.Builder(c)
            b.setContentTitle("Falcon OS · $title")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE)
            if (Build.VERSION.SDK_INT < 26) {
                @Suppress("DEPRECATION")
                b.setPriority(Notification.PRIORITY_HIGH)
            }
            try { largeIcon?.let { b.setLargeIcon(toBitmap(it)) } } catch (t: Throwable) {
                App.logThrowable("Notify large icon", t)
            }
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 33 &&
                c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) {
                App.log("Notify skipped: POST_NOTIFICATIONS not granted (Falcon OS · $title)")
                return
            }
            nm.notify(id, b.build())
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

    fun launch(c: Context, name: String) =
        show(c, "Launching", name)

    /**
     * Cloned-app runtime notice — always uses HIGH clone channel so the user
     * actually receives the post (v3.61 receive fix).
     */
    fun cloneEvent(c: Context, appName: String, pkg: String, event: String, icon: Drawable? = null) {
        try {
            if (!isOn(c)) return
            val id = seq.incrementAndGet()
            rememberId(c, pkg, id)
            show(c, appName, event, largeIcon = icon, id = id, cloneChannel = true)
        } catch (t: Throwable) {
            App.logThrowable("Notify.cloneEvent", t)
        }
    }

    private fun toBitmap(d: Drawable): Bitmap {
        if (d is BitmapDrawable && d.bitmap != null) return d.bitmap
        val w = (d.intrinsicWidth.takeIf { it > 0 } ?: 96).coerceAtLeast(48)
        val h = (d.intrinsicHeight.takeIf { it > 0 } ?: 96).coerceAtLeast(48)
        val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bm)
        d.setBounds(0, 0, canvas.width, canvas.height)
        d.draw(canvas)
        return bm
    }
}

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

/**
 * Falcon OS notifications for cloned-app events.
 * Channel: "falcon" — title prefixed with Falcon OS.
 */
object Notify {
    private const val CHANNEL = "falcon"
    private var seq = 100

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
        id: Int = ++seq
    ) {
        try {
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
            largeIcon?.let { b.setLargeIcon(toBitmap(it)) }
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            nm.notify(id, b.build())
        } catch (t: Throwable) {
            App.logThrowable("Notify.show", t)
        }
    }

    fun installOk(c: Context, name: String, pkg: String) =
        show(c, "Installed", "$name ($pkg) is ready in Falcon OS")

    fun installFail(c: Context, name: String, reason: String) =
        show(c, "Install failed", "$name — $reason")

    fun launch(c: Context, name: String) =
        show(c, "Launching", name)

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

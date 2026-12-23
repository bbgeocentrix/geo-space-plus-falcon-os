package bb.geo.dual.space.plus.falcon.os.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs

/** Floating bubble that opens Falcon Menu. */
class Bubble : Service() {
    private var wm: WindowManager? = null
    private var bubble: TextView? = null
    private var lp: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (wm != null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        var n = Notification.Builder(this)
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(
                    NotificationChannel("bubble", "Falcon bubble", NotificationManager.IMPORTANCE_LOW)
                )
            n = Notification.Builder(this, "bubble")
        }
        startForeground(
            8,
            n.setContentTitle("GEO-Space floating menu")
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setOngoing(true)
                .build()
        )
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val bg = GradientDrawable().apply {
            setColor(0xE0080808.toInt())
            cornerRadius = 48f
            setStroke(2, 0xff00bfff.toInt())
        }
        bubble = TextView(this).apply {
            text = "🦅"
            textSize = 22f
            gravity = Gravity.CENTER
            background = bg
            setPadding(18, 18, 18, 18)
        }
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 24
            y = 180
        }
        val last = floatArrayOf(0f, 0f)
        var moved = false
        bubble!!.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    last[0] = e.rawX; last[1] = e.rawY; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - last[0]
                    val dy = e.rawY - last[1]
                    if (abs(dx) > 4 || abs(dy) > 4) {
                        moved = true
                        lp!!.x -= dx.toInt()
                        lp!!.y += dy.toInt()
                        last[0] = e.rawX; last[1] = e.rawY
                        wm!!.updateViewLayout(bubble, lp)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        startActivity(
                            Intent(this, Main::class.java)
                                .addFlags(
                                    Intent.FLAG_ACTIVITY_NEW_TASK or
                                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                )
                                .putExtra("menu", true)
                        )
                    }
                    true
                }
                else -> false
            }
        }
        try {
            wm!!.addView(bubble, lp)
        } catch (e: Exception) {
            App.log("bubble: $e")
            stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        try {
            if (wm != null && bubble != null) wm!!.removeView(bubble)
        } catch (_: Exception) {
        }
        wm = null
        bubble = null
    }
}

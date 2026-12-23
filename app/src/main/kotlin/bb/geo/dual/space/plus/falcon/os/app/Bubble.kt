package bb.geo.dual.space.plus.falcon.os.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import top.niunaijun.blackbox.BlackBoxCore

/**
 * Falcon OS floating assistant button.
 * Tap → assistant-style popup menu (does NOT open the full GEO-Space activity by default).
 * Drag to move. Auto-hides (fades) after idle.
 */
class Bubble : Service() {

    private var wm: WindowManager? = null
    private var bubble: TextView? = null
    private var panel: View? = null
    private var lp: WindowManager.LayoutParams? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private val h = Handler(Looper.getMainLooper())
    private var hideRunnable: Runnable? = null
    private val NEON = 0xff00bfff.toInt()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Required within seconds of startForegroundService(), otherwise Android kills GEO-Space.
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel("bubble", "Falcon bubble", NotificationManager.IMPORTANCE_LOW)
                )
                startForeground(
                    8,
                    Notification.Builder(this, "bubble")
                        .setContentTitle("Falcon floating button")
                        .setSmallIcon(android.R.drawable.ic_menu_view)
                        .build()
                )
            } catch (t: Throwable) {
                App.logThrowable("Bubble foreground start failed", t)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (bubble != null) return START_STICKY
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        bubble = TextView(this).apply {
            text = "◈"
            textSize = 22f
            setTextColor(NEON)
            gravity = Gravity.CENTER
            setPadding(28, 22, 28, 22)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xee0a0a12.toInt())
                setStroke(3, NEON)
            }
            alpha = 0.92f
        }
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 16
            y = 200
        }
        val last = floatArrayOf(0f, 0f)
        var moved = false
        bubble!!.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    last[0] = e.rawX; last[1] = e.rawY; moved = false
                    cancelAutoHide()
                    bubble!!.alpha = 1f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - last[0]
                    val dy = e.rawY - last[1]
                    if (abs(dx) > 6 || abs(dy) > 6) {
                        moved = true
                        lp!!.x -= dx.toInt()
                        lp!!.y += dy.toInt()
                        last[0] = e.rawX; last[1] = e.rawY
                        try {
                            wm!!.updateViewLayout(bubble, lp)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) togglePanel()
                    scheduleAutoHide()
                    true
                }
                else -> false
            }
        }
        try {
            wm!!.addView(bubble, lp)
            scheduleAutoHide()
        } catch (e: Exception) {
            App.log("bubble: $e")
            stopSelf()
        }
        return START_STICKY
    }

    private fun scheduleAutoHide() {
        cancelAutoHide()
        hideRunnable = Runnable {
            bubble?.animate()?.alpha(0.35f)?.setDuration(400)?.start()
            dismissPanel()
        }
        h.postDelayed(hideRunnable!!, 4500)
    }

    private fun cancelAutoHide() {
        hideRunnable?.let { h.removeCallbacks(it) }
        hideRunnable = null
    }

    private fun togglePanel() {
        if (panel != null) {
            dismissPanel()
            return
        }
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 24)
            background = GradientDrawable().apply {
                cornerRadius = 28f
                setColor(0xf00a0a18.toInt())
                setStroke(2, NEON)
            }
        }
        fun row(label: String, action: () -> Unit) {
            col.addView(TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(0xffffffff.toInt())
                setPadding(18, 16, 18, 16)
                setOnClickListener {
                    dismissPanel()
                    action()
                }
            })
        }
        row("◈  Open GEO-Space") {
            startActivity(
                Intent(this, Main::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    )
            )
        }
        row("☰  Falcon menu") {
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
        row("⏻  Force-stop all clones") {
            Thread {
                try {
                    for (a in AppTools.list()) {
                        BlackBoxCore.get().stopPackage(a.pkg, a.userId)
                    }
                    h.post {
                        Toast.makeText(this, "All clones stopped", Toast.LENGTH_SHORT).show()
                    }
                } catch (t: Throwable) {
                    App.logThrowable("Bubble stop-all failed", t)
                }
            }.start()
        }
        row("🧹  Clear host cache") {
            try {
                cacheDir.deleteRecursively()
                externalCacheDir?.deleteRecursively()
                Toast.makeText(this, "Host cache cleared", Toast.LENGTH_SHORT).show()
            } catch (t: Throwable) {
                App.logThrowable("Bubble clear cache", t)
            }
        }
        row("✕  Hide button (until restart)") {
            stopSelf()
        }

        val scroll = ScrollView(this).apply {
            addView(col)
        }
        panel = scroll
        panelLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (lp?.x ?: 16) + 8
            y = (lp?.y ?: 200) + 80
        }
        try {
            wm!!.addView(panel, panelLp)
        } catch (e: Exception) {
            App.log("bubble panel: $e")
            panel = null
        }
    }

    private fun dismissPanel() {
        try {
            if (panel != null && wm != null) wm!!.removeView(panel)
        } catch (_: Exception) {
        }
        panel = null
        panelLp = null
    }

    override fun onDestroy() {
        cancelAutoHide()
        dismissPanel()
        try {
            if (wm != null && bubble != null) wm!!.removeView(bubble)
        } catch (_: Exception) {
        }
        wm = null
        bubble = null
        super.onDestroy()
    }
}

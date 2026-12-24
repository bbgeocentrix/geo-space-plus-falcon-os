package bb.geo.dual.space.plus.falcon.os.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import java.io.File

class Recorder : Service() {
    private var r: MediaRecorder? = null
    private var p: MediaProjection? = null
    private var v: VirtualDisplay? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            var n = Notification.Builder(this)
            if (Build.VERSION.SDK_INT >= 26) {
                getSystemService(NotificationManager::class.java)
                    .createNotificationChannel(NotificationChannel("rec", "Recording", NotificationManager.IMPORTANCE_LOW))
                n = Notification.Builder(this, "rec")
            }
            startForeground(
                7,
                n.setContentTitle("GEO-Space recording")
                    .setSmallIcon(android.R.drawable.presence_video_online)
                    .build()
            )
            // Keep the CPU awake only while the user-authorized recording is active.
            val power = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GEO-Space:ScreenRecording").apply {
                setReferenceCounted(false)
                acquire(6L * 60L * 60L * 1000L) // 6-hour safety timeout
            }
            val code = intent?.getIntExtra("code", 0) ?: 0
            @Suppress("DEPRECATION")
            val data = intent?.getParcelableExtra<Intent>("data") ?: run {
                stopSelf(); return START_NOT_STICKY
            }
            p = (getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager)
                .getMediaProjection(code, data)
            p?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, null)
            val dm = resources.displayMetrics
            if (intent.getBooleanExtra("shot", false)) {
                capture(dm.widthPixels, dm.heightPixels, dm.densityDpi)
                return START_NOT_STICKY
            }
            val w = 720
            val h = (720 * dm.heightPixels / dm.widthPixels) / 2 * 2
            val out = File(Store.dir(this, "Recordings"), "falcon-${System.currentTimeMillis()}.mp4")
            r = MediaRecorder().apply {
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(out.path)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoSize(w, h)
                setVideoFrameRate(30)
                setVideoEncodingBitRate(6_000_000)
                prepare()
            }
            v = p?.createVirtualDisplay(
                "geo", w, h, dm.densityDpi,
                android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                r!!.surface, null, null
            )
            r!!.start()
            running = true
        } catch (e: Exception) {
            App.log("record: $e")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Saves one frame of the screen, so cloned apps are captured too. */
    private fun capture(w: Int, h: Int, dpi: Int) {
        val main = android.os.Handler(mainLooper)
        val reader = android.media.ImageReader.newInstance(w, h, android.graphics.PixelFormat.RGBA_8888, 2)
        v = p?.createVirtualDisplay(
            "geo-shot", w, h, dpi,
            android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, null
        )
        // Wait for the permission dialog and menu to close.
        main.postDelayed({
            var message = "Screenshot failed"
            try {
                reader.acquireLatestImage()?.use { img ->
                    val plane = img.planes[0]
                    val full = android.graphics.Bitmap.createBitmap(
                        plane.rowStride / plane.pixelStride, h, android.graphics.Bitmap.Config.ARGB_8888
                    )
                    full.copyPixelsFromBuffer(plane.buffer)
                    val f = File(Store.dir(this, "Screenshots"), "falcon-${System.currentTimeMillis()}.png")
                    f.outputStream().use {
                        android.graphics.Bitmap.createBitmap(full, 0, 0, w, h)
                            .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    message = "Saved ${f.name}"
                }
            } catch (t: Throwable) {
                App.logThrowable("Screenshot failed", t)
            }
            reader.close()
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
            stopSelf()
        }, 900)
    }

    override fun onDestroy() {
        running = false
        try {
            r?.stop()
            r?.release()
        } catch (e: Exception) {
            App.log("record stop: $e")
        }
        v?.release()
        p?.stop()
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
            App.logThrowable("Recording wake lock release failed", e)
        }
        wakeLock = null
        r = null; v = null; p = null
    }

    companion object {
        @JvmField
        var running: Boolean = false
    }
}

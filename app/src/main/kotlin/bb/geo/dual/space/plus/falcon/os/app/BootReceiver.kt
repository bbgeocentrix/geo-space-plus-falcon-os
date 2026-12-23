package bb.geo.dual.space.plus.falcon.os.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/** Starts only the user-enabled Falcon floating menu after device reboot. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("s", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("auto_start_bubble", false)) return
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(context)) {
            App.log("Boot auto-start skipped: overlay permission is missing")
            return
        }
        try {
            val service = Intent(context, Bubble::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service)
            else context.startService(service)
            App.log("Boot receiver requested user-enabled Falcon floating menu")
        } catch (t: Throwable) {
            App.logThrowable("Boot auto-start failed", t)
        }
    }
}

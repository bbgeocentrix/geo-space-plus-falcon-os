package bb.geo.dual.space.plus.falcon.os.app

import android.app.*
import android.content.Context
import android.hardware.biometrics.BiometricPrompt
import android.os.*
import android.text.InputType
import android.view.*
import android.widget.*
import java.security.MessageDigest

/** App password + biometric unlock for the GEO-Space screens. */
object Lock {
    private var unlocked = false
    private var leftAt = 0L
    private var host: Activity? = null
    private var dialog: Dialog? = null
    private val queue = ArrayList<() -> Unit>()

    private fun sp(c: Context) = c.getSharedPreferences("lock", 0)
    private fun hash(s: String) = MessageDigest.getInstance("SHA-256")
        .digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun field(a: Activity) = EditText(a).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    /** Forces the next gate() to ask again. */
    fun relock() { unlocked = false }

    fun left() { leftAt = SystemClock.elapsedRealtime() }

    /** True when an app password is configured. */
    fun isOn(c: Context): Boolean = sp(c).getString("pin", null) != null

    fun gate(a: Activity, run: () -> Unit = {}) {
        if (leftAt > 0 && SystemClock.elapsedRealtime() - leftAt > 30000) unlocked = false
        leftAt = 0
        val saved = sp(a).getString("pin", null)
        if (saved == null || unlocked) return run()
        queue.add(run)
        if (host === a && dialog?.isShowing == true) return
        val cancel = CancellationSignal()
        val d = Dialog(a, android.R.style.Theme_Material_NoActionBar_Fullscreen)
        host = a
        dialog = d
        val done: () -> Unit = {
            cancel.cancel()
            unlocked = true
            d.dismiss()
            host = null
            val q = queue.toList()
            queue.clear()
            q.forEach { it() }
        }
        val pin = field(a).apply { hint = "App password" }
        var bad = 0
        val ok = Button(a).apply {
            text = "Unlock"
            setOnClickListener {
                if (hash(pin.text.toString()) == saved) done()
                else {
                    pin.error = "Wrong password"
                    if (++bad % 5 == 0) {
                        isEnabled = false
                        postDelayed({ isEnabled = true }, 30000)
                    }
                }
            }
        }
        d.setContentView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(72, 72, 72, 72)
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF0B1640.toInt(), 0xFF080808.toInt()))
            fun glass(fill: Int) = android.graphics.drawable.GradientDrawable().apply {
                setColor(fill); cornerRadius = 40f; setStroke(3, 0xFF1FB6FF.toInt())
            }
            addView(TextClock(a).apply {
                format12Hour = "h:mm"; format24Hour = "HH:mm"
                textSize = 64f; gravity = Gravity.CENTER; setTextColor(-1)
                typeface = android.graphics.Typeface.create("sans-serif-thin", android.graphics.Typeface.NORMAL)
            }, -1, -2)
            addView(TextClock(a).apply {
                format12Hour = "EEEE, d MMMM"; format24Hour = "EEEE, d MMMM"
                textSize = 15f; gravity = Gravity.CENTER; setTextColor(0xFF8FD8FF.toInt())
                setPadding(0, 0, 0, 48)
            }, -1, -2)
            val logo = android.widget.ImageView(a).apply {
                setImageResource(R.drawable.falcon)
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) = o.setOval(0, 0, v.width, v.height)
                }
            }
            val side = (112 * a.resources.displayMetrics.density).toInt()
            addView(logo, side, side)
            addView(android.widget.TextView(a).apply {
                textSize = 28f; gravity = Gravity.CENTER
                val title = "GEO Space"
                for (i in 1..title.length) postDelayed({ text = title.substring(0, i) }, i * 70L)
                setTextColor(-1); setPadding(0, 32, 0, 48)
            }, -1, -2)
            pin.background = glass(0x221FB6FF); pin.setTextColor(-1); pin.setHintTextColor(0xFF8899AA.toInt())
            pin.setPadding(40, 32, 40, 32)
            ok.background = glass(0xFF2B4FD8.toInt()); ok.setTextColor(-1)
            addView(pin, -1, -2)
            addView(ok, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = 32 })
            for (i in 0 until childCount) getChildAt(i).apply {
                alpha = 0f; translationY = 40f
                animate().alpha(1f).translationY(0f).setStartDelay(i * 90L).setDuration(350).start()
            }
        })
        d.setCancelable(false)
        d.setOnKeyListener { _, k, _ ->
            if (k == KeyEvent.KEYCODE_BACK) a.finishAffinity()
            k == KeyEvent.KEYCODE_BACK
        }
        d.show()
        if (Build.VERSION.SDK_INT >= 28) BiometricPrompt.Builder(a).setTitle("GEO-Space")
            .setNegativeButton("Use password", a.mainExecutor) { _, _ -> }
            .build().authenticate(cancel, a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = done()
            })
    }

    fun setup(a: Activity) {
        val e = field(a).apply { hint = "4+ characters (empty = off)" }
        FalconTheme.styleDialog(AlertDialog.Builder(a).setTitle("App lock").setView(e).setPositiveButton("Save") { _, _ ->
            val s = e.text.toString()
            val m = when {
                s.isEmpty() -> { sp(a).edit().clear().apply(); "App lock off" }
                s.length < 4 -> "Too short, not changed"
                else -> { sp(a).edit().putString("pin", hash(s)).apply(); unlocked = true; "App lock on" }
            }
            FalconTheme.toast(a, m)
        }.setNegativeButton("Cancel", null).show())
    }
}

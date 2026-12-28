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
            setBackgroundColor(0xFF080808.toInt())
            fun glass(fill: Int) = android.graphics.drawable.GradientDrawable().apply {
                setColor(fill); cornerRadius = 40f; setStroke(3, 0xFF1FB6FF.toInt())
            }
            addView(android.widget.ImageView(a).apply { setImageResource(R.drawable.falcon) }, 260, 260)
            addView(android.widget.TextView(a).apply {
                text = "GEO Space"; textSize = 24f; gravity = Gravity.CENTER
                setTextColor(-1); setPadding(0, 32, 0, 48)
            }, -1, -2)
            pin.background = glass(0x221FB6FF); pin.setTextColor(-1); pin.setHintTextColor(0xFF8899AA.toInt())
            pin.setPadding(40, 32, 40, 32)
            ok.background = glass(0xFF2B4FD8.toInt()); ok.setTextColor(-1)
            addView(pin, -1, -2)
            addView(ok, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = 32 })
            alpha = 0f; animate().alpha(1f).setDuration(250).start()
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

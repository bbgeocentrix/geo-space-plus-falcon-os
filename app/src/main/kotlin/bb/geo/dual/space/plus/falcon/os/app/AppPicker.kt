package bb.geo.dual.space.plus.falcon.os.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView

data class Installed(val info: ApplicationInfo, val label: String, val icon: Drawable)

/** Installed-app list with a search bar on top; apps you installed are listed first. */
object AppPicker {
    fun show(a: Activity, onDone: (List<Installed>) -> Unit) {
        FalconTheme.toast(a, "Loading apps…")
        Thread {
            val pm = a.packageManager
            val all = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.applicationInfo }
                .filter { it.packageName != a.packageName }
                .distinctBy { it.packageName }
                .map { Installed(it, it.loadLabel(pm).toString(), it.loadIcon(pm)) }
                .sortedWith(compareBy<Installed> { it.info.flags and ApplicationInfo.FLAG_SYSTEM }
                    .thenBy { it.label.lowercase() })
            a.runOnUiThread { if (!a.isFinishing && !a.isDestroyed) dialog(a, all, onDone) }
        }.start()
    }

    private fun dialog(a: Activity, all: List<Installed>, onDone: (List<Installed>) -> Unit) {
        val selected = LinkedHashSet<String>()
        var shown = all
        val size = (36 * a.resources.displayMetrics.density).toInt()
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(i: Int) = shown[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val box = old as? CheckBox ?: CheckBox(a).apply {
                    setPadding(size / 3, size / 3, size / 3, size / 3)
                }
                val item = shown[i]
                box.setOnCheckedChangeListener(null)
                box.text = if (AppTools.list().any { it.pkg == item.info.packageName }) "${item.label}  •  Update" else item.label
                item.icon.setBounds(0, 0, size, size)
                box.setCompoundDrawables(null, null, item.icon, null)
                box.isChecked = item.info.packageName in selected
                box.setOnCheckedChangeListener { _, on ->
                    if (on) selected.add(item.info.packageName) else selected.remove(item.info.packageName)
                }
                return box
            }
        }
        val search = EditText(a).apply {
            hint = "Search apps"
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s.toString().trim()
                    shown = all.filter { it.label.contains(q, true) || it.info.packageName.contains(q, true) }
                    adapter.notifyDataSetChanged()
                }
            })
        }
        val body = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(search)
            addView(ListView(a).apply { this.adapter = adapter }, LinearLayout.LayoutParams(-1, 0, 1f))
            minimumHeight = (a.resources.displayMetrics.heightPixels * 0.65).toInt()
        }
        FalconTheme.styleDialog(AlertDialog.Builder(a).setTitle("Clone apps (${all.size})").setView(body)
            .setPositiveButton("Clone selected") { _, _ -> onDone(all.filter { it.info.packageName in selected }) }
            .setNegativeButton("Cancel", null).show())
    }
}

package com.jarvis.assistant.ui.settings

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.widget.ProgressBar
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.runtime.RuntimeUpdateViewModel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

object RuntimeUpdateDialog {
    fun show(activity: AppCompatActivity, model: RuntimeUpdateViewModel) {
        val m = model.state.value.manifest ?: return
        val view = RuntimeCenterViews.column(activity).apply {
            background = android.graphics.drawable.GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = RuntimeCenterViews.dp(activity, 24).toFloat() }
        }
        view.addView(RuntimeCenterViews.text(activity, "JARVIS SYSTEM UPDATE", 11f, true))
        view.addView(RuntimeCenterViews.text(activity, m.title + " · " + m.version, 22f, true))
        val classification = (if (m.updateType == "apk") "APK update" else "Runtime update") + (if (m.required) " · Security update" else " · Optional")
        view.addView(RuntimeCenterViews.text(activity, classification + "\n" + android.text.format.Formatter.formatFileSize(activity, m.size) + " · Signed metadata validated"))
        view.addView(RuntimeCenterViews.text(activity, m.notes))
        val status = RuntimeCenterViews.text(activity, "")
        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(RuntimeCenterViews.lime) }
        view.addView(progress)
        view.addView(status)
        val dialog = Dialog(activity).apply { setContentView(view); window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)) }
        val update = RuntimeCenterViews.button(activity, if (m.updateType == "apk") "Native APK release required" else "Update Now") { model.install() }
        val later = RuntimeCenterViews.button(activity, "Later", false) { if (model.state.value.busy) model.cancel() else { model.dismiss(); dialog.dismiss() } }
        view.addView(update)
        view.addView(later)
        val job = activity.lifecycleScope.launch {
            model.state.collect { state ->
                status.text = state.message
                progress.isIndeterminate = state.busy && state.total == 0L
                progress.progress = if (state.total > 0) (state.downloaded * 1000 / state.total).toInt() else 0
                update.isEnabled = !state.busy && state.manifest != null && m.updateType == "runtime"
                update.alpha = if (update.isEnabled) 1f else 0.5f
                update.text = if (m.updateType == "apk") "Native APK release required" else if (state.error) "Retry" else if (state.manifest == null) "Installed" else "Update Now"
                later.text = if (state.busy) "Cancel download" else "Later"
            }
        }
        dialog.setOnDismissListener { job.cancel(); model.dismiss() }
        dialog.show()
        dialog.window?.setLayout((activity.resources.displayMetrics.widthPixels * 0.91f).toInt(), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    }
}

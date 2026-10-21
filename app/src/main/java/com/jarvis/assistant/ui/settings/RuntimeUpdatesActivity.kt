package com.jarvis.assistant.ui.settings

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.ProgressBar
import android.widget.ScrollView
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.runtime.FeatureRegistry
import com.jarvis.assistant.runtime.FeatureViewerActivity
import com.jarvis.assistant.runtime.RuntimeModuleRegistry
import com.jarvis.assistant.runtime.RuntimeUpdateViewModel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.json.JSONArray

/** Uses the existing Settings destination; no change to navigation or voice services. */
class RuntimeUpdatesActivity : AppCompatActivity() {
    private val model: RuntimeUpdateViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = true
        val col = RuntimeCenterViews.column(this)
        col.addView(RuntimeCenterViews.button(this, "‹  Settings", false) { finish() })
        col.addView(RuntimeCenterViews.text(this, "JARVIS SYSTEM UPDATE", 11f, true))
        col.addView(RuntimeCenterViews.text(this, "Runtime Update Center", 28f, true))
        val installed = RuntimeCenterViews.text(this, "")
        col.addView(installed)
        val status = RuntimeCenterViews.text(this, "")
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(RuntimeCenterViews.lime) }
        col.addView(progress)
        col.addView(status)
        val check = RuntimeCenterViews.button(this, "Check Updates") {
            if (model.state.value.busy) model.cancel() else if (model.state.value.manifest != null) RuntimeUpdateDialog.show(this, model) else model.check()
        }
        col.addView(check)
        col.addView(RuntimeCenterViews.text(this, "Only signed, compatible JSON resources can activate. Native code requires a signed APK and Android confirmation."))
        col.addView(RuntimeCenterViews.text(this, "Update history", 18f, true))
        val history = RuntimeCenterViews.text(this, "")
        col.addView(history)
        for (feature in FeatureRegistry.all(this)) {
            col.addView(RuntimeCenterViews.text(this, feature.name + " · " + feature.version + " · Existing feature", 14f, true))
            if (feature.featureType == "web_tool") {
                col.addView(RuntimeCenterViews.button(this, "Open " + feature.name, false) {
                    startActivity(Intent(this, FeatureViewerActivity::class.java).putExtra("feature_id", feature.id))
                })
            }
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.WHITE); addView(col) })
        var offered = savedInstanceState?.getString("offered").orEmpty()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect { s ->
                    status.text = s.message
                    check.text = if (s.busy) "Cancel" else if (s.manifest != null) "View Update" else if (s.error) "Retry" else "Check Updates"
                    progress.isIndeterminate = s.busy && s.total == 0L
                    progress.progress = if (s.total > 0) (s.downloaded * 1000 / s.total).toInt() else 0
                    installed.text = "App " + com.jarvis.assistant.BuildConfig.VERSION_NAME + "\nInstalled runtime: " + RuntimeModuleRegistry.version(this@RuntimeUpdatesActivity)
                    val entries = RuntimeModuleRegistry.store(this@RuntimeUpdatesActivity).state().optJSONArray("history") ?: JSONArray()
                    history.text = if (entries.length() == 0) "No signed runtime updates installed yet." else (0 until entries.length()).reversed().joinToString("\n") { entries.getJSONObject(it).getString("message") }
                    s.manifest?.let { m -> if (offered != m.version && !s.busy) { offered = m.version; RuntimeUpdateDialog.show(this@RuntimeUpdatesActivity, model) } }
                }
            }
        }
    }
}

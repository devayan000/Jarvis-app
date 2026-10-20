package com.jarvis.assistant.ui.settings

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.plugins.PluginStoreActivity
import com.jarvis.assistant.promptlab.PromptLabActivity
import com.jarvis.assistant.runtime.FeatureCodec
import com.jarvis.assistant.runtime.FeatureInstaller
import com.jarvis.assistant.runtime.FeatureRegistry
import com.jarvis.assistant.runtime.FeatureRunner
import com.jarvis.assistant.runtime.FeatureViewerActivity
import com.jarvis.assistant.runtime.InstalledFeature
import com.jarvis.assistant.runtime.ReleaseFeature
import com.jarvis.assistant.runtime.RuntimeUpdateManager
import com.jarvis.assistant.runtime.UpdateCheckResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Runtime Feature Updates - installs feature packs published on the GitHub
 * Releases of the configured repository: command packs, prompt packs and
 * sandboxed mini-tools. A runtime feature never downloads the whole APK;
 * features that need new native code are marked "Requires App Update".
 */
class RuntimeUpdatesActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private class FeatureUi {
        var status: String = ""
        var error: String? = null
        var busy: Boolean = false
    }

    private val ui = mutableMapOf<String, FeatureUi>()
    private fun stateOf(id: String): FeatureUi = ui.getOrPut(id) { FeatureUi() }
    private val progressBars = mutableMapOf<String, ProgressBar>()
    private val statusViews = mutableMapOf<String, TextView>()

    private var checkResult: UpdateCheckResult? = null
    private var checkError: String? = null
    private var checking = false

    private lateinit var repoLine: TextView
    private lateinit var statusLine: TextView
    private lateinit var lastCheckedLine: TextView
    private lateinit var listHost: LinearLayout
    private lateinit var checkButton: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        render()
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF070B14.toInt())
            setPadding(dp(22), dp(22), dp(22), dp(24))
        }
        root.addView(TextView(this).apply {
            text = "RUNTIME FEATURE UPDATES"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            setTextColor(0xFFF4F7FF.toInt())
        })
        root.addView(TextView(this).apply {
            text = "Install feature packs from GitHub Releases - new commands, prompt packs and mini-tools. No APK download for ordinary updates."
            textSize = 12f
            setTextColor(0xFF8FA3C8.toInt())
            setPadding(0, dp(4), 0, 0)
        })
        repoLine = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF22D3EE.toInt())
            setPadding(0, dp(12), 0, dp(4))
        }
        root.addView(repoLine)
        val configRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        configRow.addView(quietButton("Change repository") { showRepoDialog() })
        configRow.addView(quietButton("GitHub token") { showTokenDialog() })
        root.addView(configRow)

        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
            addView(TextView(this@RuntimeUpdatesActivity).apply {
                text = "Check Updates"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFFFFFFF.toInt())
                background = GradientDrawable().apply { setColor(0xFF6C5CE7.toInt()); cornerRadius = dp(999).toFloat() }
                setPadding(dp(18), dp(9), dp(18), dp(9))
                setOnClickListener { checkUpdates() }
            })
            lastCheckedLine = TextView(this@RuntimeUpdatesActivity).apply {
                textSize = 11f
                setTextColor(0xFF8FA3C8.toInt())
                setPadding(dp(12), 0, 0, 0)
            }
            addView(lastCheckedLine, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })

        statusLine = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF22D3EE.toInt())
            setPadding(0, dp(12), 0, dp(4))
        }
        root.addView(statusLine)

        val scroll = ScrollView(this)
        listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listHost)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    @SuppressLint("SetTextI18n")
    private fun render() {
        repoLine.text = "Source: github.com/" + RuntimeUpdateManager.repo(this) + " - latest published release"
        val last = RuntimeUpdateManager.lastChecked(this)
        lastCheckedLine.text = if (last == 0L) "Never checked"
            else "Last checked " + SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(Date(last))
        statusLine.text = when {
            checkError != null -> checkError
            checking -> "Checking GitHub Releases..."
            checkResult != null -> "Connected - release " + (checkResult?.releaseName ?: "")
            else -> "Tap Check Updates to look for new features."
        }
        listHost.removeAllViews()
        val installedNow = FeatureRegistry.all(this).associateBy { it.id }
        val result = checkResult
        if (result != null) {
            val available = result.available.filter { f ->
                val current = installedNow[f.id]
                current == null || FeatureCodec.compareVersions(f.version, current.version) > 0
            }
            if (available.isNotEmpty()) {
                listHost.addView(section("Available features"))
                for (f in available) listHost.addView(availableCard(f))
            }
            if (result.requiresAppUpdate.isNotEmpty()) {
                listHost.addView(section("Requires a Jarvis app update"))
                for (f in result.requiresAppUpdate) listHost.addView(blockedCard(f))
            }
            if (available.isEmpty() && result.requiresAppUpdate.isEmpty()) {
                listHost.addView(section("Everything is up to date"))
            }
        }
        if (installedNow.isNotEmpty()) {
            listHost.addView(section("Installed features"))
            for (f in installedNow.values) listHost.addView(installedCard(f))
        }
    }

    private fun checkUpdates() {
        if (checking) return
        checking = true
        checkError = null
        render()
        scope.launch {
            try {
                checkResult = withContext(Dispatchers.IO) { RuntimeUpdateManager.check(this@RuntimeUpdatesActivity) }
                checking = false
                render()
            } catch (e: Exception) {
                checking = false
                checkError = "Check failed: " + (e.message ?: e.javaClass.simpleName)
                render()
            }
        }
    }

    private fun install(feature: ReleaseFeature) {
        val st = stateOf(feature.id)
        if (st.busy) return
        st.busy = true
        st.error = null
        st.status = "Downloading..."
        render()
        scope.launch {
            try {
                val message = withContext(Dispatchers.IO) {
                    val zip = FeatureInstaller.download(this@RuntimeUpdatesActivity, feature) { percent ->
                        runOnUiThread {
                            progressBars[feature.id]?.let { bar -> bar.progress = percent }
                            statusViews[feature.id]?.text = "Downloading " + percent + "%"
                        }
                    }
                    val record = FeatureInstaller.install(this@RuntimeUpdatesActivity, zip, feature)
                    zip.delete()
                    val activation = FeatureRunner.activate(this@RuntimeUpdatesActivity, record)
                    FeatureInstaller.confirmActivation(this@RuntimeUpdatesActivity, record.id)
                    activation
                }
                st.busy = false
                st.status = "Installed"
                toast(feature.name + " v" + feature.version + " is live - " + message)
                render()
            } catch (e: Exception) {
                withContext(Dispatchers.IO) {
                    runCatching { FeatureInstaller.rollback(this@RuntimeUpdatesActivity, feature.id) }
                }
                st.busy = false
                st.error = e.message ?: "Installation failed."
                toast("Rolled back - " + st.error)
                render()
            }
        }
    }

    private fun openFeature(feature: InstalledFeature) {
        when (feature.featureType) {
            "web_tool" -> startActivity(Intent(this, FeatureViewerActivity::class.java).putExtra("feature_id", feature.id))
            "prompt_pack" -> startActivity(Intent(this, PromptLabActivity::class.java))
            else -> startActivity(Intent(this, PluginStoreActivity::class.java))
        }
    }

    private fun toggleFeature(feature: InstalledFeature, toggle: Switch) {
        if (toggle.isChecked) {
            FeatureRegistry.setEnabled(this, feature.id, true)
            val outcome = runCatching { FeatureRunner.activate(this, feature.copy(enabled = true)) }
            if (outcome.isFailure) {
                FeatureRegistry.setEnabled(this, feature.id, false)
                toggle.isChecked = false
                toast("Could not enable: " + (outcome.exceptionOrNull()?.message ?: "unknown error"))
            } else {
                render()
            }
        } else {
            FeatureRegistry.setEnabled(this, feature.id, false)
            runCatching { FeatureRunner.deactivate(this, feature) }
            render()
        }
    }

    private fun availableCard(f: ReleaseFeature): View {
        val st = stateOf(f.id)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xFF101828.toInt()); cornerRadius = dp(18).toFloat() }
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        titleRow.addView(TextView(this).apply {
            text = f.name
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFF4F7FF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        titleRow.addView(TextView(this).apply {
            text = "v" + f.version
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setTextColor(0xFF22D3EE.toInt())
            background = GradientDrawable().apply { setColor(0x2A22D3EE.toInt()); cornerRadius = dp(999).toFloat() }
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        card.addView(titleRow)
        card.addView(TextView(this).apply {
            text = f.description
            textSize = 12f
            setTextColor(0xFF8FA3C8.toInt())
            setPadding(0, dp(6), 0, 0)
        })
        if (f.changelog.isNotBlank()) card.addView(TextView(this).apply {
            text = "Changelog: " + f.changelog
            textSize = 11f
            setTextColor(0xFF6B7A99.toInt())
            setPadding(0, dp(4), 0, 0)
        })
        card.addView(TextView(this).apply {
            text = "Type: " + f.featureType + " - Size: " + formatSize(f.downloadSize)
            textSize = 11f
            setTextColor(0xFF6B7A99.toInt())
            setPadding(0, dp(4), 0, 0)
        })
        val progressBar = ProgressBar(this).apply { max = 100; visibility = View.GONE }
        progressBars[f.id] = progressBar
        card.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val status = TextView(this).apply { textSize = 11f; setTextColor(0xFF22D3EE.toInt()); setPadding(0, dp(6), 0, 0) }
        statusViews[f.id] = status
        card.addView(status)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        when {
            st.error != null -> {
                status.text = st.error
                status.setTextColor(0xFFF87171.toInt())
                actions.addView(accentButton("Retry", 0xFF1C2436.toInt()) { install(f) })
            }
            st.busy -> {
                progressBar.visibility = View.VISIBLE
                status.text = st.status
                actions.addView(accentButton("Installing...", 0xFF1C2436.toInt()) { })
            }
            else -> actions.addView(accentButton("Download & Install") { install(f) })
        }
        card.addView(actions)
        return wrap(card)
    }

    private fun blockedCard(f: ReleaseFeature): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xFF101828.toInt()); cornerRadius = dp(18).toFloat() }
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        card.addView(TextView(this).apply {
            text = f.name + "  v" + f.version
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFF4F7FF.toInt())
        })
        card.addView(TextView(this).apply {
            text = f.description
            textSize = 12f
            setTextColor(0xFF8FA3C8.toInt())
            setPadding(0, dp(6), 0, 0)
        })
        card.addView(TextView(this).apply {
            text = "REQUIRES APP UPDATE"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setTextColor(0xFFF87171.toInt())
            setPadding(0, dp(8), 0, dp(4))
        })
        card.addView(TextView(this).apply {
            text = "This feature needs a newer Jarvis APK (minimum " + f.minimumAppVersion + "). It cannot be installed as a runtime feature - update the app first."
            textSize = 11f
            setTextColor(0xFF6B7A99.toInt())
        })
        return wrap(card)
    }

    private fun installedCard(f: InstalledFeature): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xFF101828.toInt()); cornerRadius = dp(18).toFloat() }
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        titleRow.addView(TextView(this).apply {
            text = f.name
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFF4F7FF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        titleRow.addView(TextView(this).apply {
            text = if (f.enabled) "v" + f.version + " ACTIVE" else "v" + f.version + " OFF"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setTextColor(if (f.enabled) 0xFF22D3EE.toInt() else 0xFF6B7A99.toInt())
            background = GradientDrawable().apply {
                setColor(if (f.enabled) 0x2A22D3EE.toInt() else 0xFF1C2436.toInt())
                cornerRadius = dp(999).toFloat()
            }
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        card.addView(titleRow)
        card.addView(TextView(this).apply {
            text = f.description.ifBlank { "Installed runtime feature" } + " - type " + f.featureType
            textSize = 12f
            setTextColor(0xFF8FA3C8.toInt())
            setPadding(0, dp(6), 0, 0)
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
        row.addView(accentButton("Open", 0xFF1C2436.toInt()) { openFeature(f) })
        row.addView(Switch(this).apply {
            isChecked = f.enabled
            textSize = 11f
            setTextColor(0xFF8FA3C8.toInt())
            setOnCheckedChangeListener { _, _ -> toggleFeature(f, this) }
        })
        card.addView(row)
        return wrap(card)
    }

    private fun showRepoDialog() {
        val input = EditText(this).apply {
            hint = "owner/repository"
            setSingleLine()
            setText(RuntimeUpdateManager.repo(this@RuntimeUpdatesActivity))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Feature repository")
            .setMessage("The GitHub repository whose Releases publish feature packs.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val value = input.text.toString().trim().removePrefix("https://github.com/")
                runCatching { RuntimeUpdateManager.saveRepo(this@RuntimeUpdatesActivity, value) }
                toast("Repository updated")
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showTokenDialog() {
        val input = EditText(this).apply {
            hint = "ghp_... (only needed for a private repository)"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("GitHub token")
            .setMessage("Optional. Public repositories need no token. A token for a private repository is stored encrypted on this device only and is never hardcoded.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val ok = runCatching { RuntimeUpdateManager.saveToken(this@RuntimeUpdatesActivity, input.text.toString().trim()) }.isSuccess
                toast(if (ok) "Token saved (encrypted on this device)" else "Could not save the token")
            }
            .setNeutralButton("Remove") { _, _ ->
                runCatching { RuntimeUpdateManager.saveToken(this@RuntimeUpdatesActivity, "") }
                toast("Token removed")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun section(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(0xFFCBD5F0.toInt())
        setPadding(0, dp(18), 0, dp(8))
    }

    private fun wrap(card: View): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, dp(12))
        addView(card)
    }

    private fun accentButton(label: String, color: Int = 0xFF6C5CE7.toInt(), onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(0xFFFFFFFF.toInt())
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(999).toFloat() }
        setPadding(dp(18), dp(9), dp(18), dp(9))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(14) }
    }

    private fun quietButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(0xFF8FA3C8.toInt())
        background = GradientDrawable().apply {
            setColor(0xFF0D1524.toInt())
            cornerRadius = dp(999).toFloat()
            setStroke(1, 0xFF24304A.toInt())
        }
        setPadding(dp(12), dp(6), dp(12), dp(6))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes <= 0 -> "small"
        bytes < 1024 * 1024 -> (bytes / 1024).toString() + " KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

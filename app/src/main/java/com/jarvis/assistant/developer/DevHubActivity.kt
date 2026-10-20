package com.jarvis.assistant.developer

import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.util.ThemeManager
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * DEV STYLE - Developer Hub (replaces the old DEV HUB that crashed on click):
 * connect GitHub and Vercel tokens, and download generated code (React or any
 * project file) — it is really saved to Downloads with the path shown.
 */
class DevHubActivity : AppCompatActivity() {

    private val githubPrefs by lazy { JarvisApp.instance.githubPreferences }
    private val prefs by lazy { JarvisApp.instance.preferences }

    private lateinit var githubStatus: TextView
    private lateinit var vercelStatus: TextView
    private lateinit var saveStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        buildUi()
    }

    private fun buildUi() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        fun label(t: String) = TextView(this).apply {
            text = t; textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xFFF4F7FF.toInt())
            setPadding(0, dp(6), 0, dp(6))
        }
        fun note(t: String) = TextView(this).apply {
            text = t; textSize = 12.5f
            setTextColor(0xFF9AA7C7.toInt())
            setPadding(0, 0, 0, dp(10))
        }
        fun input(hintText: String, secret: Boolean, initial: String, lines: Int = 1): EditText {
            return EditText(this).apply {
                hint = hintText
                setText(initial)
                setSingleLine(lines == 1)
                if (lines > 1) { minLines = lines; maxLines = 12; gravity = Gravity.TOP }
                if (secret) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                else if (lines == 1) imeOptions = EditorInfo.IME_ACTION_DONE
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
        }
        fun btn(t: String, primary: Boolean, action: () -> Unit): Button {
            return Button(this).apply {
                text = t
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(10)
                }
                if (primary) com.jarvis.assistant.util.PremiumUi.premiumButton(this)
                else com.jarvis.assistant.util.PremiumUi.secondaryButton(this)
                setOnClickListener { action() }
            }
        }
        fun card(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(0x1AFFFFFF) }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(14)
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(20))
        }
        ThemeManager.applyDynamicBackground(root)

        val scroll = ScrollView(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(column)

        val title = TextView(this).apply {
            text = "DEV HUB"; textSize = 22f
            setTextColor(0xFFF4F7FF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            letterSpacing = 0.12f
        }
        column.addView(title)
        column.addView(note("GitHub + Vercel token connect, and a code downloader that really saves files. Tokens stay on this device."))

        // ---- GitHub ----
        val githubCard = card()
        githubCard.addView(label("GITHUB"))
        githubStatus = note("")
        githubCard.addView(githubStatus)
        val githubInput = input("GitHub personal access token", true, runCatching { githubPrefs.token }.getOrDefault(""))
        githubCard.addView(githubInput)
        githubCard.addView(btn("SAVE GITHUB TOKEN", true) {
            val t = githubInput.text.toString().trim()
            runCatching { githubPrefs.token = t }
                .onSuccess { Toast.makeText(this, "GitHub token saved (encrypted)", Toast.LENGTH_SHORT).show(); refreshStatus() }
                .onFailure { Toast.makeText(this, it.message ?: "Could not save token", Toast.LENGTH_LONG).show() }
        })
        githubCard.addView(btn("VALIDATE GITHUB TOKEN", false) {
            val t = githubInput.text.toString().trim()
            if (t.isBlank()) { Toast.makeText(this, "Enter a token first", Toast.LENGTH_SHORT).show(); return@btn }
            githubStatus.text = "Checking token..."
            Thread {
                val ok = runCatching { validateGithub(t) }.getOrDefault(false)
                runOnUiThread {
                    githubStatus.text = if (ok) "Token valid — GitHub accepted it." else "Token invalid or no internet."
                }
            }.start()
        })
        githubCard.addView(btn("GITHUB RESEARCH (DEVELOPER AGENT)", false) {
            safeLaunch(GitHubResearchActivity::class.java)
        })
        column.addView(githubCard)

        // ---- Vercel ----
        val vercelCard = card()
        vercelCard.addView(label("VERCEL"))
        vercelStatus = note("")
        vercelCard.addView(vercelStatus)
        val vercelInput = input("Vercel access token", true, prefs.vercelToken)
        vercelCard.addView(vercelInput)
        vercelCard.addView(btn("SAVE VERCEL TOKEN", true) {
            prefs.vercelToken = vercelInput.text.toString().trim()
            Toast.makeText(this, "Vercel token saved to the developer vault", Toast.LENGTH_SHORT).show()
            refreshStatus()
        })
        column.addView(vercelCard)

        // ---- Code downloader ----
        val codeCard = card()
        codeCard.addView(label("CODE DOWNLOADER"))
        codeCard.addView(note("Paste the code Jarvis generated (React, HTML, Python...) and save it as a real file in Downloads."))
        val fileName = input("File name, e.g. App.jsx", false, "App.jsx")
        codeCard.addView(fileName)
        val code = input("Paste the full code here", false, "", lines = 8)
        codeCard.addView(code)
        saveStatus = note("")
        codeCard.addView(saveStatus)
        codeCard.addView(btn("DOWNLOAD & SAVE", true) {
            val content = code.text.toString()
            val name = fileName.text.toString().trim().ifBlank { "App.jsx" }
            if (content.isBlank()) { Toast.makeText(this, "Paste some code first", Toast.LENGTH_SHORT).show(); return@btn }
            val result = runCatching { saveToDownloads(name, content) }
            result.onSuccess { saveStatus.text = "Saved: " + it }
            result.onFailure { saveStatus.text = "Could not save: " + (it.message ?: "unknown error") }
        })
        column.addView(codeCard)

        // ---- Developer tools ----
        val toolsCard = card()
        toolsCard.addView(label("DEVELOPER TOOLS"))
        toolsCard.addView(btn("REPOSITORY ANALYZER", false) { safeLaunch(CreatorRepoActivity::class.java) })
        toolsCard.addView(btn("TERMINAL", false) { safeLaunch(com.jarvis.assistant.terminal.TerminalActivity::class.java) })
        column.addView(toolsCard)

        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        refreshStatus()
    }

    private fun refreshStatus() {
        githubStatus.text = if (runCatching { githubPrefs.token }.getOrDefault("").isNotBlank()) "Token saved (encrypted on this device)." else "No token saved yet."
        vercelStatus.text = if (prefs.vercelToken.isNotBlank()) "Token saved (developer vault)." else "No token saved yet."
    }

    private fun safeLaunch(target: Class<*>) {
        runCatching { startActivity(android.content.Intent(this, target)) }
            .onFailure { Toast.makeText(this, "Not available: " + (it.message ?: "unknown"), Toast.LENGTH_LONG).show() }
    }

    private fun validateGithub(token: String): Boolean {
        val conn = URL("https://api.github.com/user").openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 15000
        conn.setRequestProperty("Authorization", "Bearer " + token)
        conn.setRequestProperty("User-Agent", "Jarvis-DevHub")
        return try { conn.responseCode in 200..299 } finally { conn.disconnect() }
    }

    /** Saves the file to the system Downloads folder (MediaStore on Android 10+). */
    private fun saveToDownloads(fileName: String, content: String): String {
        val safe = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val mime = when {
            safe.endsWith(".html") -> "text/html"
            safe.endsWith(".css") -> "text/css"
            safe.endsWith(".json") -> "application/json"
            safe.endsWith(".py") -> "text/x-python"
            else -> "text/plain"
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = android.content.ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safe)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Downloads refused the file")
            contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
                ?: throw IllegalStateException("Could not write the file")
            val done = android.content.ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            contentResolver.update(uri, done, null, null)
            "Downloads/" + safe
        } else {
            @Suppress("DEPRECATION")
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "JarvisCode")
            if (!dir.exists()) dir.mkdirs()
            val f = File(dir, safe)
            f.writeText(content)
            f.absolutePath
        }
    }
}
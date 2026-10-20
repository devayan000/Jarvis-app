package com.jarvis.assistant.ui.devstudio

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.R
import com.jarvis.assistant.devstudio.DevStudioPreferences
import com.jarvis.assistant.devstudio.VercelClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Connect Vercel. Deployments still need an explicit approval in Project Studio. */
class VercelConnectActivity : AppCompatActivity() {

    private val preferences by lazy { DevStudioPreferences(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.jarvis.assistant.util.ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dev_vercel)
        com.jarvis.assistant.util.ThemeManager.applyDynamicBackground(findViewById(android.R.id.content))

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<EditText>(R.id.etVercelToken).setText(preferences.vercelToken)
        findViewById<EditText>(R.id.etVercelProject).setText(preferences.vercelProject)
        findViewById<View>(R.id.btnVercelTest).setOnClickListener { test() }
        findViewById<View>(R.id.btnVercelSave).setOnClickListener { save() }
        findViewById<View>(R.id.btnVercelDisconnect).setOnClickListener {
            runCatching { preferences.disconnectVercel() }
                .onFailure { status(it.message ?: "Could not delete token."); return@setOnClickListener }
            findViewById<EditText>(R.id.etVercelToken).setText("")
            status("Vercel disconnected. The stored token was deleted.")
        }
    }

    private fun save() { test() }

    private fun test() {
        val token = findViewById<EditText>(R.id.etVercelToken).text.toString().trim()
        if (token.isBlank()) {
            status("Enter your Vercel access token first.")
            return
        }
        findViewById<View>(R.id.btnVercelTest).isEnabled = false
        findViewById<View>(R.id.btnVercelSave).isEnabled = false
        status("Testing Vercel connection...")
        lifecycleScope.launch {
            val project = findViewById<EditText>(R.id.etVercelProject).text.toString().trim()
            val result = withContext(Dispatchers.IO) { runCatching {
                val account = VercelClient(token).whoami()
                preferences.vercelToken = token
                preferences.vercelProject = project
                account
            } }
            findViewById<View>(R.id.btnVercelTest).isEnabled = true
            findViewById<View>(R.id.btnVercelSave).isEnabled = true
            result.onSuccess { account ->
                status("Connected as " + account + ". Token verified by Vercel.")
            }.onFailure { status(it.message ?: "Vercel test failed.") }
        }
    }

    private fun status(message: String) {
        findViewById<TextView>(R.id.tvVercelStatus).text = message
    }
}

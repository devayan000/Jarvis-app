package com.jarvis.assistant.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.databinding.ActivityVoiceUnlockBinding
import com.jarvis.assistant.security.UnlockActivity
import com.jarvis.assistant.security.UnlockManager
import com.jarvis.assistant.ui.voice.VoiceEnrollmentActivity
import com.jarvis.assistant.util.ThemeManager

/** Voice unlock settings: phrases, lock-screen readiness and Android's security limits. */
class VoiceUnlockActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVoiceUnlockBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityVoiceUnlockBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tvPhrases.text = UnlockManager.SPOKEN_PHRASES.joinToString("\n") { "\u2022  " + it }
        binding.switchVoiceUnlock.isChecked = UnlockManager.isEnabled(this)
        binding.switchVoiceUnlock.setOnCheckedChangeListener { _, checked ->
            UnlockManager.setEnabled(this, checked)
            Toast.makeText(this, if (checked) "Voice unlock on" else "Voice unlock off", Toast.LENGTH_SHORT).show()
        }
        binding.btnReady.setOnClickListener { openLockScreenAccess() }
        binding.btnEnroll.setOnClickListener { startActivity(Intent(this, VoiceEnrollmentActivity::class.java)) }
        binding.btnGoogle.setOnClickListener { openSystemVoiceUnlock() }
        binding.btnTest.setOnClickListener { startActivity(Intent(this, UnlockActivity::class.java)) }
    }

    override fun onResume() {
        super.onResume()
        binding.tvStatus.text = statusLines().joinToString("\n")
    }

    private fun statusLines(): List<String> {
        val micReady = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val notificationsReady = NotificationManagerCompat.from(this).areNotificationsEnabled()
        val power = getSystemService(PowerManager::class.java)
        val backgroundReady = power != null && power.isIgnoringBatteryOptimizations(packageName)
        return listOf(
            (if (micReady) "OK" else "NEEDED") + "  Microphone access, so Jarvis hears you while locked",
            (if (notificationsReady) "OK" else "NEEDED") + "  Notifications, to open unlock on the lock screen",
            (if (backgroundReady) "OK" else "NEEDED") + "  Background listening without battery limits"
        )
    }

    private fun openLockScreenAccess() {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                startActivity(
                    Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT")
                        .setData(Uri.parse("package:" + packageName))
                )
                return
            } catch (error: Exception) {
                // Fall through to the battery exemption screen below.
            }
        }
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:" + packageName))
            )
        } catch (error: Exception) {
            Toast.makeText(this, "Open Settings, Apps, Jarvis and allow background access.", Toast.LENGTH_LONG).show()
        }
    }

    private fun openSystemVoiceUnlock() {
        val candidates = listOf(
            Intent("com.google.android.gms.settings.SMART_LOCK"),
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        )
        for (candidate in candidates) {
            try {
                startActivity(candidate)
                return
            } catch (error: Exception) {
                // Try the next screen.
            }
        }
        Toast.makeText(this, "Open Settings, Security to turn on system voice unlock.", Toast.LENGTH_LONG).show()
    }
}

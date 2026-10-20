package com.jarvis.assistant.security

import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.jarvis.assistant.JarvisApp

/** Requests Android authentication. Never stores a PIN or bypasses a secure lock. */
object UnlockManager {

    // Exact phrases (after wake-word stripping) — fastest path.
    private val exactPhrases = setOf(
        "unlock phone", "unlock my phone", "unlock the phone", "unlock",
        "unlock the screen", "unlock screen",
        "phone unlock koro", "phone unlock karo", "amar phone unlock koro",
        "unlock koro", "unlock karo", "phone kholo", "phone khulo",
        "phone open koro", "phone open karo",
        "\u09ab\u09cb\u09a8 \u0986\u09a8\u09b2\u0995 \u0995\u09b0\u09cb", "\u0986\u09ae\u09be\u09b0 \u09ab\u09cb\u09a8 \u0986\u09a8\u09b2\u0995 \u0995\u09b0\u09cb", "\u0986\u09a8\u09b2\u0995 \u0995\u09b0\u09cb",
        "\u09ab\u09cb\u09a8 \u0996\u09cb\u09b2\u09cb", "\u09ab\u09cb\u09a8 \u0996\u09c1\u09b2\u09cb",
        "\u092b\u093c\u094b\u0928 \u0905\u0928\u0932\u0949\u0915 \u0915\u0930\u094b"
    )

    /** True when the user asks Jarvis to unlock the phone by voice. */
    fun isUnlockCommand(text: String): Boolean {
        var clean = text.lowercase(java.util.Locale.ROOT).trim()
        // DEV STYLE: users say "Jarvis unlock my phone" — the wake word must not break the match.
        for (w in listOf("hey jarvis", "ok jarvis", "yo jarvis", "jarvis bhai", "jarvis", "\u099c\u09be\u09b0\u09cd\u09ad\u09bf\u09b8")) {
            if (clean.startsWith(w)) {
                clean = clean.removePrefix(w).trim()
                break
            }
        }
        clean = clean.trimEnd('?', '!', '.', '\u0964')
        if (clean in exactPhrases) return true
        // DEV STYLE: in a phone-assistant context, "unlock" almost always means the phone.
        return clean.contains("unlock") || clean.contains("\u0986\u09a8\u09b2\u0995") || clean.contains("\u0905\u0928\u0932\u0949\u0915")
    }

    fun requestUnlock(context: Context): String {
        JarvisApp.instance.preferences.clearLegacyUnlockCredential()
        val keyguard = context.getSystemService(KeyguardManager::class.java)
            ?: return "Android unlock is unavailable. Use your phone's lock screen."
        if (!keyguard.isKeyguardLocked) return "The phone is already unlocked."
        val intent = Intent(context, UnlockActivity::class.java)
        if (context is Activity) {
            context.startActivity(intent)
            return "Android unlock opened. Use your PIN, password or biometrics if requested."
        }
        // Background activity launches are restricted: let the user open Android unlock by tapping.
        val notifications = context.getSystemService(NotificationManager::class.java)
            ?: return "Open Jarvis to use Android unlock."
        if (!notifications.areNotificationsEnabled()) return "Allow Jarvis notifications, then ask again. Your phone PIN or biometrics are still required."
        return try {
            notifications.createNotificationChannel(NotificationChannel("jarvis_unlock", "Android unlock requests", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(context, 803, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            notifications.notify(803, Notification.Builder(context, "jarvis_unlock")
                .setSmallIcon(android.R.drawable.ic_lock_lock).setContentTitle("Open Android unlock")
                .setContentText("Tap to authenticate with Android. Jarvis cannot bypass your lock.")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build())
            "Tap the Jarvis unlock notification, then authenticate with Android. I cannot bypass a secure lock."
        } catch (e: SecurityException) {
            "Android blocked the unlock notification. Enable Jarvis notifications or unlock manually."
        }
    }
}
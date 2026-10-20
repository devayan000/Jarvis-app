package com.jarvis.assistant.notifications

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.automation.whatsapp.WhatsAppAutoReplyManager
import com.jarvis.assistant.util.OfflineSpeaker

/**
 * Optional notification listener. Only active after the user grants notification access in Android Settings.
 * Never reads content from excluded apps. Never dismisses or acts on notifications.
 * Stores only the current briefing in memory; no persistent history by default.
 */
class JarvisNotificationListenerService : NotificationListenerService() {

    companion object {
        @Volatile private var connected = false
        fun isEnabled(): Boolean = connected

        fun openAccessSettings(ctx: Context) {
            try {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                    Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                else Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
            } catch (_: Exception) { /* device may not support this settings path */ }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return
        val prefs = JarvisApp.instance.preferences
        val packageName = sbn.packageName ?: return
        if (NotificationBriefingBuilder.isExcluded(prefs, packageName)) return
        val n = sbn.notification ?: return
        val extras = n.extras ?: return
        val title = extras.getString(Notification.EXTRA_TITLE) ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val category = n.category ?: ""
        NotificationBriefingBuilder.addNotification(packageName, title, text, category, sbn.id, sbn.postTime)

        // DEV STYLE — live announcement: Jarvis says who messaged, as it arrives.
        announceSender(packageName, title, n, sbn)

        // DEV STYLE — WhatsApp Auto Reply module hook
        if (packageName in WhatsAppAutoReplyManager.WHATSAPP_PACKAGES) {
            runCatching {
                val replyAction = n.actions?.firstOrNull { it.remoteInputs != null && it.remoteInputs.isNotEmpty() }
                WhatsAppAutoReplyManager.get(applicationContext).handleNotification(title, text, replyAction)
            }
        }
    }

    private val announcedKeys = HashSet<String>()

    private fun announceSender(packageName: String, title: String, n: Notification, sbn: StatusBarNotification) {
        try {
            if (sbn.isOngoing) return
            if (packageName == "com.android.systemui") return
            val messagingApps = setOf(
                "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web",
                "com.facebook.orca", "com.google.android.apps.messaging", "com.viber.voip", "com.discord"
            )
            val isMessage = n.category == Notification.CATEGORY_MESSAGE ||
                packageName in messagingApps ||
                packageName in WhatsAppAutoReplyManager.WHATSAPP_PACKAGES
            if (!isMessage) return
            val key = packageName + ":" + sbn.id + ":" + title
            if (key in announcedKeys) return
            announcedKeys.add(key)
            if (announcedKeys.size > 300) announcedKeys.clear()
            val appLabel = runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
            }.getOrNull() ?: packageName
            val who = title.ifBlank { appLabel }
            OfflineSpeaker.speak(applicationContext, who + " ka message aaya hai, Boss. App: " + appLabel + ".")
        } catch (_: Exception) { }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        if (sbn != null) NotificationBriefingBuilder.removeNotification(sbn.packageName ?: "", sbn.id)
    }
}

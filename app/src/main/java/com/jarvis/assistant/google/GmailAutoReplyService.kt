package com.jarvis.assistant.google

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.jarvis.assistant.R
import java.util.concurrent.Executors

/**
 * 24/7 foreground worker: silently re-authorizes Google, checks the inbox
 * every 5 minutes and auto-replies through GmailAutoReplyEngine.
 */
class GmailAutoReplyService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val prefs by lazy { GmailAutoReplyPrefs(this) }
    private var running = false

    private val checkRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!prefs.enabled) {
                stopSelf()
                return
            }
            checkInbox()
            handler.postDelayed(this, CHECK_INTERVAL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification("Gmail auto-reply is watching your inbox."))
        if (!prefs.enabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            handler.post(checkRunnable)
        }
        return START_STICKY
    }

    private fun checkInbox() {
        executor.submit {
            GoogleWorkspaceManager.requestAuthorization(this, { token ->
                executor.submit {
                    val summary = try {
                        GmailAutoReplyEngine.runCycle(this, token)
                    } catch (e: Exception) {
                        "Gmail auto-reply error: " + (e.message ?: "unknown")
                    }
                    notifyStatus(summary)
                }
            }, { _ ->
                notifyApprovalNeeded()
            }, { error ->
                notifyStatus("Gmail auto-reply paused: " + error)
            })
        }
    }

    private fun notifyStatus(summary: String) {
        prefs.lastSummary = summary
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(summary))
    }

    private fun notifyApprovalNeeded() {
        prefs.lastSummary = "Gmail access needs re-approval - open Google Workspace once."
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification("Gmail access needs re-approval - tap to open Jarvis."))
    }

    private fun buildNotification(text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Gmail Auto Reply", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, GoogleWorkspaceActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(com.jarvis.assistant.R.drawable.ic_mic_jarvis)
            .setContentTitle("Jarvis - Gmail Auto Reply")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(checkRunnable)
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_gmail_auto_reply"
        private const val NOTIFICATION_ID = 4201
        private const val CHECK_INTERVAL_MS = 5 * 60 * 1000L

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, GmailAutoReplyService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, GmailAutoReplyService::class.java))
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        }
    }
}

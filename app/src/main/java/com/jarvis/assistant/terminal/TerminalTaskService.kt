package com.jarvis.assistant.terminal

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.jarvis.assistant.R

/** Owns running terminal processes without moving the assistant to another screen. */
class TerminalTaskService : Service() {
    companion object {
        private const val CHANNEL = "jarvis_terminal_tasks"
        private const val STOP = "com.jarvis.assistant.terminal.STOP"
        fun start(context: Context) { context.startForegroundService(Intent(context, TerminalTaskService::class.java)) }
    }
    private var wakeLock: PowerManager.WakeLock? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Terminal background tasks", NotificationManager.IMPORTANCE_LOW))
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val stop = PendingIntent.getService(this, 4712, Intent(this, TerminalTaskService::class.java).setAction(STOP), flags)
        val open = PendingIntent.getActivity(this, 4712, Intent(this, TerminalActivity::class.java), flags)
        startForeground(4712, NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_settings_db).setContentTitle("Jarvis Terminal")
            .setContentText("Tasks are running in the background")
            .setContentIntent(open).addAction(0, "Stop tasks", stop)
            .setOngoing(true).setOnlyAlertOnce(true).build())
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, packageName + ":terminal")
            .apply { setReferenceCounted(false); acquire() }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { TerminalManager.stopAll(); stopSelf() }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        TerminalManager.stopAll()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}

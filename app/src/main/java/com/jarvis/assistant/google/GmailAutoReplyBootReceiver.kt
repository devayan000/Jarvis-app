package com.jarvis.assistant.google

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts the 24/7 Gmail auto-reply worker after a reboot. */
class GmailAutoReplyBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && GmailAutoReplyPrefs(context).enabled) {
            GmailAutoReplyService.start(context)
        }
    }
}

package com.jarvis.assistant.battery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.util.OfflineSpeaker

/**
 * DEV STYLE - Battery Charge Announcer.
 * Speaks when charging starts, then polls while plugged in and announces
 * at 100%: "Boss, battery full charge ho gaya hai. Charger nikal do."
 * Battery % questions are handled by FastCommandRouter (BATTERY_STATUS).
 */
class BatteryChargeAnnouncer : BroadcastReceiver() {

    companion object {
        @Volatile private var polling = false
        private val handler = Handler(Looper.getMainLooper())

        fun readPercent(context: Context): Int {
            val intent = runCatching {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            return if (level >= 0 && scale > 0) level * 100 / scale else -1
        }

        fun stopPolling() {
            polling = false
            handler.removeCallbacks(pollRunnable)
        }

        private val pollRunnable = object : Runnable {
            override fun run() {
                if (!polling) return
                val app = JarvisApp.instance
                val pct = readPercent(app)
                if (pct >= 100) {
                    stopPolling()
                    OfflineSpeaker.speak(app, "Boss, battery hundred percent full charge ho gaya hai. Charger nikal do.")
                } else {
                    handler.postDelayed(this, 30_000L)
                }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            Intent.ACTION_POWER_CONNECTED -> {
                val pct = readPercent(app)
                if (pct in 0..99) {
                    OfflineSpeaker.speak(app, "Charging shuru ho gaya. Battery " + pct + " percent hai, Boss.")
                    stopPolling()
                    polling = true
                    handler.postDelayed(pollRunnable, 30_000L)
                } else if (pct >= 100) {
                    OfflineSpeaker.speak(app, "Boss, battery already full charge hai. Charger nikal do.")
                }
            }
            Intent.ACTION_POWER_DISCONNECTED -> stopPolling()
        }
    }
}

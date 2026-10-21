package com.jarvis.assistant.runtime

import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.ui.settings.RuntimeUpdatesActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object RuntimeUpdateDiscovery {
    fun schedule(activity: AppCompatActivity) {
        activity.lifecycleScope.launch {
            delay(6000)
            if (!RuntimeUpdateManager.due(activity)) return@launch
            val m = try { RuntimeUpdateManager.check(activity.applicationContext) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return@launch }
            if (m == null || activity.isFinishing || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !RuntimeUpdateManager.shouldOffer(activity, m)) return@launch
            androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle("JARVIS SYSTEM UPDATE")
                .setMessage(m.title + " · " + m.version + "\n" + m.updateType.uppercase() + " · " + android.text.format.Formatter.formatFileSize(activity, m.size) + "\n\n" + m.notes.take(600))
                .setPositiveButton("Update Now") { _, _ -> activity.startActivity(Intent(activity, RuntimeUpdatesActivity::class.java)) }
                .setNegativeButton("Later") { _, _ -> RuntimeUpdateManager.dismiss(activity, m) }
                .setOnCancelListener { RuntimeUpdateManager.dismiss(activity, m) }.show()
        }
    }
}

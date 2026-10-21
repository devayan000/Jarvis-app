package com.jarvis.assistant.google

import android.content.Context
import org.json.JSONArray

/** Persistent state for the 24/7 Gmail auto-reply worker. */
class GmailAutoReplyPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("jarvis_gmail_auto_reply", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    var lastCheckMs: Long
        get() = prefs.getLong(KEY_LAST_CHECK, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_CHECK, value).apply()

    var repliedCount: Int
        get() = prefs.getInt(KEY_REPLIED_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_REPLIED_COUNT, value).apply()

    var lastSummary: String
        get() = prefs.getString(KEY_LAST_SUMMARY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_SUMMARY, value).apply()

    private fun threadIds(): MutableList<String> {
        val list = ArrayList<String>()
        val raw = prefs.getString(KEY_REPLIED_THREADS, null) ?: return list
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val id = arr.optString(i)
                if (id.isNotBlank()) list.add(id)
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun hasReplied(threadId: String): Boolean = threadIds().contains(threadId)

    fun markReplied(threadId: String) {
        if (threadId.isBlank()) return
        val list = threadIds().filter { it != threadId }.toMutableList()
        list.add(threadId)
        while (list.size > MAX_REMEMBERED_THREADS) list.removeAt(0)
        prefs.edit().putString(KEY_REPLIED_THREADS, JSONArray(list).toString()).apply()
    }

    fun reset() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_ENABLED = "key_enabled"
        private const val KEY_LAST_CHECK = "key_last_check_ms"
        private const val KEY_REPLIED_COUNT = "key_replied_count"
        private const val KEY_LAST_SUMMARY = "key_last_summary"
        private const val KEY_REPLIED_THREADS = "key_replied_threads_json"
        private const val MAX_REMEMBERED_THREADS = 200
    }
}

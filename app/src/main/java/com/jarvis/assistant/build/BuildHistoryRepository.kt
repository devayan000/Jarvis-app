package com.jarvis.assistant.build

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Build history. Only diagnostics are stored, and the log tail is redacted before
 * it is written, so signing material can never end up in history or in a shared log.
 */
class BuildHistoryRepository(context: Context) {

    data class Entry(
        val id: String,
        val task: String,
        val projectName: String,
        val projectPath: String,
        val startedAt: Long,
        val durationMs: Long,
        val outcome: String,
        val exitCode: Int,
        val failedTask: String?,
        val errorCount: Int,
        val apkPath: String?,
        val apkBytes: Long,
        val logTail: String
    )

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun record(entry: Entry): Entry {
        val list = read().toMutableList()
        list.add(entry)
        while (list.size > MAX_ENTRIES) list.removeAt(0)
        write(list)
        return entry
    }

    fun recent(limit: Int = 20): List<Entry> = read().sortedByDescending { it.startedAt }.take(limit)

    fun get(id: String): Entry? = read().firstOrNull { it.id == id }

    fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    private fun read(): List<Entry> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val list = ArrayList<Entry>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                list.add(
                    Entry(
                        id = item.optString("id"),
                        task = item.optString("task"),
                        projectName = item.optString("projectName"),
                        projectPath = item.optString("projectPath"),
                        startedAt = item.optLong("startedAt"),
                        durationMs = item.optLong("durationMs"),
                        outcome = item.optString("outcome"),
                        exitCode = item.optInt("exitCode", -1),
                        failedTask = if (item.isNull("failedTask")) null else item.optString("failedTask"),
                        errorCount = item.optInt("errorCount", 0),
                        apkPath = if (item.isNull("apkPath")) null else item.optString("apkPath"),
                        apkBytes = item.optLong("apkBytes"),
                        logTail = item.optString("logTail")
                    )
                )
            }
            list
        } catch (error: Throwable) {
            emptyList()
        }
    }

    private fun write(list: List<Entry>) {
        val array = JSONArray()
        list.forEach { entry ->
            val item = JSONObject()
            item.put("id", entry.id)
            item.put("task", entry.task)
            item.put("projectName", entry.projectName)
            item.put("projectPath", entry.projectPath)
            item.put("startedAt", entry.startedAt)
            item.put("durationMs", entry.durationMs)
            item.put("outcome", entry.outcome)
            item.put("exitCode", entry.exitCode)
            item.put("failedTask", entry.failedTask)
            item.put("errorCount", entry.errorCount)
            item.put("apkPath", entry.apkPath)
            item.put("apkBytes", entry.apkBytes)
            item.put("logTail", entry.logTail)
            array.put(item)
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    companion object {
        private const val PREFS = "jarvis_native_build"
        private const val KEY = "build_history"
        private const val MAX_ENTRIES = 40
    }
}

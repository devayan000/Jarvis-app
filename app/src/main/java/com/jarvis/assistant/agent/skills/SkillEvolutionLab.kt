package com.jarvis.assistant.agent.skills

import com.jarvis.assistant.JarvisApp
import org.json.JSONObject
import java.io.File

/**
 * DEV STYLE: Skill Evolution Lab - a fully offline self-improvement report.
 * It reads the APK-agent's own recorded execution history (a plain JSON file in
 * app storage) and summarises how each skill has been performing, so the
 * "skill evolution lab" question can be answered without any network call.
 */
object SkillEvolutionLab {

    private const val HISTORY_PATH = "apkagent/exec_history.json"

    fun labReport(): String {
        val context = runCatching { JarvisApp.instance }.getOrNull()
            ?: return "Skill lab needs the app process to be running."
        val file = File(context.filesDir, HISTORY_PATH)
        if (!file.exists()) {
            return "Skill lab: no executions recorded yet. Run a skill or an APK change first, then ask again."
        }
        val root = runCatching { JSONObject(file.readText()) }.getOrNull()
            ?: return "Skill lab: the execution history file is not readable yet."
        val skillKeys = root.keys().asSequence().toList()
        if (skillKeys.isEmpty()) {
            return "Skill lab: the execution history is empty. Nothing to evolve yet."
        }
        val report = StringBuilder("Skill Evolution Lab (offline)")
        var total = 0
        for (key in skillKeys.sorted()) {
            val entry = root.optJSONObject(key) ?: continue
            val runs = entry.optInt("runs", 0)
            val failures = entry.optInt("failures", 0)
            total += runs
            val successRate = if (runs == 0) 0 else ((runs - failures) * 100) / runs
            val verdict = when {
                runs == 0 -> "no runs yet"
                successRate >= 90 -> "stable"
                successRate >= 60 -> "needs a retry path"
                else -> "fragile - evolve this one first"
            }
            report.append("\n- ").append(key).append(": ").append(runs).append(" runs, ")
                .append(failures).append(" failures (").append(successRate).append("% ok) - ").append(verdict)
        }
        report.append("\n\nTotal recorded executions: ").append(total).append('.')
        report.append("\nSuggestion: keep the stable skills as they are and add a fallback step to the fragile ones.")
        return report.toString()
    }
}

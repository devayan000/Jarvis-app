package com.jarvis.assistant.security.cyberlab

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/**
 * Evidence-backed finding store for the Cyber Lab.
 * Every finding carries id, severity, confidence and lifecycle status, plus the
 * component, evidence (already redacted) and the fix/verify guidance.
 * Findings persist locally on the device and never leave it.
 */
class FindingsStore(context: Context) {

    data class Finding(
        val id: String,
        val title: String,
        val severity: String,
        val confidence: String,
        val status: String,
        val component: String,
        val category: String,
        val evidence: String,
        val impact: String,
        val remediation: String,
        val verification: String,
        val createdAt: Long,
        val updatedAt: Long,
        val history: List<String>
    )

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(): List<Finding> = read().sortedBy { it.createdAt }

    fun get(id: String): Finding? = read().firstOrNull { it.id == id }

    fun addOrUpdate(finding: Finding): Finding {
        val list = read().toMutableList()
        val index = list.indexOfFirst { it.id == finding.id }
        if (index < 0) {
            list.add(finding)
            write(list)
            return finding
        }
        val existing = list[index]
        val merged = finding.copy(
            status = existing.status,
            createdAt = existing.createdAt,
            updatedAt = System.currentTimeMillis(),
            history = existing.history + stamp("re-observed")
        )
        list[index] = merged
        write(list)
        return merged
    }

    fun addOrUpdate(findings: List<Finding>) {
        findings.forEach { addOrUpdate(it) }
    }

    fun delete(id: String) {
        write(read().filterNot { it.id == id })
    }

    fun updateStatus(id: String, status: String, note: String = "manual"): Finding? {
        val target = STATUSES.firstOrNull { it == status.trim().toUpperCase(Locale.ROOT) } ?: return null
        val list = read().toMutableList()
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return null
        val updated = list[index].copy(
            status = target,
            updatedAt = System.currentTimeMillis(),
            history = list[index].history + stamp("status to " + target + " (" + note + ")")
        )
        list[index] = updated
        write(list)
        return updated
    }

    fun countsBySeverity(): Map<String, Int> {
        val counts = LinkedHashMap<String, Int>()
        SEVERITY_ORDER.forEach { counts[it] = 0 }
        all().forEach { counts[it.severity] = (counts[it.severity] ?: 0) + 1 }
        return counts
    }

    fun openCount(): Int = all().count { it.status == "OPEN" }

    fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    fun exportText(): String {
        val list = all()
        val builder = StringBuilder()
        builder.append("JARVIS CYBER LAB FINDINGS").append(NL)
        builder.append("total: ").append(list.size).append(" | open: ").append(openCount()).append(NL)
        countsBySeverity().forEach { entry ->
            builder.append(entry.key).append(": ").append(entry.value).append(NL)
        }
        list.sortedBy { severityRank(it.severity) }.forEach { finding ->
            builder.append(NL)
                .append("[").append(finding.severity).append("/").append(finding.confidence).append("] ").append(finding.title).append(NL)
                .append("status: ").append(finding.status).append(NL)
                .append("component: ").append(finding.component).append(NL)
                .append("category: ").append(finding.category).append(NL)
                .append("evidence: ").append(finding.evidence).append(NL)
                .append("impact: ").append(finding.impact).append(NL)
                .append("fix: ").append(finding.remediation).append(NL)
                .append("verify: ").append(finding.verification).append(NL)
        }
        return builder.toString()
    }

    private fun stamp(note: String): String = System.currentTimeMillis().toString() + " " + note

    private fun read(): List<Finding> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val list = ArrayList<Finding>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val history = ArrayList<String>()
                val historyArray = item.optJSONArray("history")
                if (historyArray != null) {
                    for (position in 0 until historyArray.length()) history.add(historyArray.optString(position))
                }
                list.add(
                    Finding(
                        id = item.optString("id"),
                        title = item.optString("title"),
                        severity = item.optString("severity"),
                        confidence = item.optString("confidence"),
                        status = item.optString("status"),
                        component = item.optString("component"),
                        category = item.optString("category"),
                        evidence = item.optString("evidence"),
                        impact = item.optString("impact"),
                        remediation = item.optString("remediation"),
                        verification = item.optString("verification"),
                        createdAt = item.optLong("createdAt"),
                        updatedAt = item.optLong("updatedAt"),
                        history = history
                    )
                )
            }
            list
        } catch (error: Throwable) {
            emptyList()
        }
    }

    private fun write(list: List<Finding>) {
        val array = JSONArray()
        list.forEach { finding ->
            val item = JSONObject()
            item.put("id", finding.id)
            item.put("title", finding.title)
            item.put("severity", finding.severity)
            item.put("confidence", finding.confidence)
            item.put("status", finding.status)
            item.put("component", finding.component)
            item.put("category", finding.category)
            item.put("evidence", finding.evidence)
            item.put("impact", finding.impact)
            item.put("remediation", finding.remediation)
            item.put("verification", finding.verification)
            item.put("createdAt", finding.createdAt)
            item.put("updatedAt", finding.updatedAt)
            val history = JSONArray()
            finding.history.forEach { history.put(it) }
            item.put("history", history)
            array.put(item)
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    companion object {
        private const val PREFS = "jarvis_cyberlab"
        private const val KEY = "findings"
        private const val NL = "\n"

        val SEVERITY_ORDER = listOf("CRITICAL", "HIGH", "MEDIUM", "LOW", "INFO")
        val CONFIDENCE_LEVELS = listOf("CONFIRMED", "LIKELY", "POSSIBLE")
        val STATUSES = listOf("OPEN", "TRIAGED", "IN_PROGRESS", "REMEDIATED", "ACCEPTED_RISK", "FALSE_POSITIVE")

        fun severityRank(severity: String): Int {
            val index = SEVERITY_ORDER.indexOf(severity.trim().toUpperCase(Locale.ROOT))
            return if (index < 0) SEVERITY_ORDER.size else index
        }

        fun confidenceRank(confidence: String): Int {
            val index = CONFIDENCE_LEVELS.indexOf(confidence.trim().toUpperCase(Locale.ROOT))
            return if (index < 0) CONFIDENCE_LEVELS.size else index
        }

        fun riskScore(finding: Finding): Int {
            val severityWeight = (SEVERITY_ORDER.size - severityRank(finding.severity)) * 20
            val confidenceWeight = (CONFIDENCE_LEVELS.size - confidenceRank(finding.confidence)) * 10
            return (severityWeight + confidenceWeight).coerceIn(0, 100)
        }

        fun fingerprint(component: String, category: String, title: String): String {
            return try {
                val digest = MessageDigest.getInstance("SHA-256")
                val bytes = digest.digest((component + "|" + category + "|" + title).toByteArray(Charsets.UTF_8))
                val builder = StringBuilder()
                for (index in 0 until 12) builder.append(String.format(Locale.ROOT, "%02x", bytes[index]))
                builder.toString()
            } catch (error: Throwable) {
                ("finding-" + component + "-" + title).hashCode().toString()
            }
        }

        fun create(
            title: String,
            severity: String,
            confidence: String,
            component: String,
            category: String,
            evidence: String,
            impact: String,
            remediation: String,
            verification: String
        ): Finding {
            val now = System.currentTimeMillis()
            return Finding(
                id = fingerprint(component, category, title),
                title = title,
                severity = severity,
                confidence = confidence,
                status = "OPEN",
                component = component,
                category = category,
                evidence = evidence.trim(),
                impact = impact,
                remediation = remediation,
                verification = verification,
                createdAt = now,
                updatedAt = now,
                history = listOf(now.toString() + " created")
            )
        }
    }
}

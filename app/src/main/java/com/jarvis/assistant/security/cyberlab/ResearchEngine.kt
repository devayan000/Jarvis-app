package com.jarvis.assistant.security.cyberlab

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Self-improvement research engine.
 * Drafts an improvement proposal from the findings backlog, asks the creator for
 * a decision, and hands the work to the research scheduler only after approval.
 */
class ResearchEngine(context: Context) {

    data class Proposal(
        val id: String,
        val title: String,
        val rationale: String,
        val steps: List<String>,
        val evidence: List<String>,
        val risk: String,
        val status: String,
        val createdAt: Long,
        val decidedAt: Long
    )

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val scheduler = ResearchScheduler(context)

    fun scheduler(): ResearchScheduler = scheduler

    fun proposals(): List<Proposal> = read().sortedByDescending { it.createdAt }

    /** Builds a proposal from the highest-impact open finding group; null when there is nothing worth proposing. */
    fun draftProposal(findings: List<FindingsStore.Finding>): Proposal? {
        val open = findings.filter { it.status == "OPEN" }
        if (open.isEmpty()) return null
        val severe = open.filter { it.severity == "CRITICAL" || it.severity == "HIGH" }
        val pool = if (severe.isEmpty()) open else severe
        val group = pool.groupBy { it.category + "|" + it.title }.values.maxByOrNull { it.size } ?: return null
        val lead = group.first()
        val existing = read().firstOrNull { it.id == FindingsStore.fingerprint("research", lead.category, lead.title) }
        if (existing != null) return existing
        val proposal = Proposal(
            id = FindingsStore.fingerprint("research", lead.category, lead.title),
            title = "Fix " + lead.title,
            rationale = lead.impact,
            steps = listOf(
                lead.remediation,
                "Re-run the check that produced it: " + lead.verification,
                "Record the outcome in the learning ledger so the same mistake is not repeated"
            ),
            evidence = group.map { it.component + ": " + it.evidence }.take(5),
            risk = if (lead.severity == "CRITICAL" || lead.severity == "HIGH") "MEDIUM" else "LOW",
            status = "PROPOSED",
            createdAt = System.currentTimeMillis(),
            decidedAt = 0L
        )
        write(read() + proposal)
        scheduler.enqueue(proposal.title, "finding", if (lead.severity == "CRITICAL") 1 else 2)
        return proposal
    }

    fun approvalLine(name: String, proposal: Proposal): String {
        val who = if (name.trim().isEmpty()) "Creator" else name.trim()
        val builder = StringBuilder()
        builder.append("Proposal for ").append(who).append(NL).append(NL)
        builder.append(proposal.title).append(NL).append(NL)
        builder.append("Why: ").append(proposal.rationale).append(NL).append(NL)
        builder.append("Evidence (").append(proposal.evidence.size).append("):").append(NL)
        proposal.evidence.forEach { entry -> builder.append("  - ").append(entry).append(NL) }
        builder.append(NL).append("Steps:").append(NL)
        proposal.steps.forEachIndexed { index, step -> builder.append("  ").append(index + 1).append(". ").append(step).append(NL) }
        builder.append(NL).append("Risk: ").append(proposal.risk).append(NL)
        builder.append("Nothing changes without your approval, and approved work is sandbox-tested first.")
        return builder.toString()
    }

    fun setApproval(id: String, approved: Boolean) {
        val list = read()
        val target = list.firstOrNull { it.id == id }
        write(list.map { if (it.id == id) it.copy(status = if (approved) "APPROVED" else "DECLINED", decidedAt = System.currentTimeMillis()) else it })
        if (approved && target != null) {
            val task = scheduler.enqueue(target.title, "approved-proposal", 1)
            if (task != null) scheduler.begin(task.id)
        }
    }

    fun statusLine(): String = scheduler.summary()

    private fun read(): List<Proposal> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val list = ArrayList<Proposal>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                list.add(
                    Proposal(
                        id = item.optString("id"),
                        title = item.optString("title"),
                        rationale = item.optString("rationale"),
                        steps = strings(item.optJSONArray("steps")),
                        evidence = strings(item.optJSONArray("evidence")),
                        risk = item.optString("risk"),
                        status = item.optString("status", "PROPOSED"),
                        createdAt = item.optLong("createdAt"),
                        decidedAt = item.optLong("decidedAt")
                    )
                )
            }
            list
        } catch (error: Throwable) {
            emptyList()
        }
    }

    private fun write(list: List<Proposal>) {
        val array = JSONArray()
        list.forEach { proposal ->
            val item = JSONObject()
            item.put("id", proposal.id)
            item.put("title", proposal.title)
            item.put("rationale", proposal.rationale)
            val steps = JSONArray()
            proposal.steps.forEach { steps.put(it) }
            item.put("steps", steps)
            val evidence = JSONArray()
            proposal.evidence.forEach { evidence.put(it) }
            item.put("evidence", evidence)
            item.put("risk", proposal.risk)
            item.put("status", proposal.status)
            item.put("createdAt", proposal.createdAt)
            item.put("decidedAt", proposal.decidedAt)
            array.put(item)
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    private fun strings(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val list = ArrayList<String>()
        for (index in 0 until array.length()) list.add(array.optString(index))
        return list
    }

    companion object {
        private const val PREFS = "jarvis_cyberlab"
        private const val KEY = "research_proposals"
        private const val NL = "\n"
    }
}

package com.jarvis.assistant.agent.planning

import java.util.Locale

/**
 * DEV STYLE: Parallel Universe Planner - for a goal, it lays out three different
 * routes (fastest / safest / cheapest) so the user can pick one instead of
 * hearing a single guess. Entirely rule based, so it also works offline.
 */
object ParallelUniversePlanner {

    private val triggers = listOf(
        "plan", "strategy", "roadmap", "how to", "how do i", "best way", "steps for",
        "kivabe", "kibhabe", "porikolpona", "plan koro"
    )

    fun handles(request: String): Boolean {
        val lower = request.lowercase(Locale.ROOT)
        return triggers.any { lower.contains(it) } && lower.count { it == ' ' } >= 1
    }

    fun extractGoal(request: String): String {
        var goal = request.trim()
        val lower = goal.lowercase(Locale.ROOT)
        for (trigger in triggers) {
            val at = lower.indexOf(trigger)
            if (at >= 0) {
                goal = goal.removeRange(at, at + trigger.length).trim()
                break
            }
        }
        return goal.trim().trim('-', ':', '?', '!', '.').ifBlank { request.trim() }
    }

    fun block(goal: String): String {
        val lines = strategies(goal)
        return "PARALLEL UNIVERSE PLAN for \"" + goal + "\":\n" +
            lines.joinToString("\n") { "- " + it.first + ": " + it.second }
    }

    fun report(goal: String): String {
        val lines = strategies(goal)
        val text = StringBuilder("Three ways to do this, sir:\n")
        for ((name, detail) in lines) {
            text.append("\n").append(name).append("\n").append(detail).append('\n')
        }
        text.append("\nTell me which universe you want and I will follow that route.")
        return text.toString()
    }

    private fun strategies(goal: String): List<Pair<String, String>> {
        val short = goal.take(70)
        return listOf(
            "Fastest route" to "Do the smallest version of '" + short + "' first: one step, done today, refine later.",
            "Safest route" to "Prepare '" + short + "' in a copy, verify each step, then switch over - nothing breaks mid-way.",
            "Cheapest route" to "Use what is already installed: reuse the existing tools for '" + short + "' instead of buying anything."
        )
    }
}

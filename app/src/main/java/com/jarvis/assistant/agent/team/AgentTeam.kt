package com.jarvis.assistant.agent.team

import java.util.Locale

/**
 * DEV STYLE: Multi-Agent System - builds the system block that tells JARVIS which
 * specialists should handle this request. The block is only produced when a
 * specialist clearly applies, otherwise the normal single-agent path is used.
 */
object AgentTeam {

    private data class Specialist(val name: String, val brief: String, val keywords: List<String>)

    private val specialists = listOf(
        Specialist(
            "MemoryAgent",
            "recall and store the user's saved facts",
            listOf("remember", "memory", "mone", "forget", "save this")
        ),
        Specialist(
            "DeviceAgent",
            "operate device controls: volume, brightness, flash, calls, apps",
            listOf("volume", "brightness", "flash", "torch", "call", "open ", "launch", "silent")
        ),
        Specialist(
            "ResearchAgent",
            "search the web and summarise the findings",
            listOf("search", "google", "news", "research", "latest", "khujo")
        ),
        Specialist(
            "BuildAgent",
            "plan and review code or APK changes",
            listOf("apk", "code", "build", "compile", "refactor", "bug", "error")
        ),
        Specialist(
            "SafetyAgent",
            "check anything destructive before it runs",
            listOf("delete", "format", "wipe", "uninstall", "factory", "reset")
        )
    )

    fun systemBlock(request: String): String {
        val lower = request.lowercase(Locale.ROOT)
        val picked = specialists.filter { specialist -> specialist.keywords.any { lower.contains(it) } }
        if (picked.isEmpty()) return ""
        return "SPECIALISTS FOR THIS REQUEST:\n" +
            picked.joinToString("\n") { "- " + it.name + ": " + it.brief } +
            "\nDelegate the parts above, then answer once as JARVIS with the combined result."
    }
}

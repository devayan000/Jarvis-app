package com.jarvis.assistant.util

/**
 * DEV STYLE - Big-project coding protocol (agency-agents style), appended to the
 * system prompt so Jarvis writes complete, large, multi-file projects on request
 * instead of fragments with placeholders.
 */
object CodingAgentPrompt {

    private val RULES = """
[WRITING BIG CODE & PROJECTS - MANDATORY PROTOCOL]:
When the user asks you to write code, an app, a website, a script or a "big/boro project":
1. PLAN FIRST: think through the modules, files, data flow and dependencies before writing.
2. COMPLETE FILES ONLY: give every file with a clear path header comment (e.g. // File: src/App.jsx). NEVER write "...", "rest of the code stays the same", or empty placeholder bodies. Every file must be complete and runnable on its own.
3. SMALL FOCUSED FILES: split a big project into multiple files (components, styles, config) instead of one giant file. State the total file count at the start.
4. CONSISTENCY: imports, names, props, ports and API shapes must match across every file you output.
5. For React projects: provide package.json, the entry file (main.jsx/index.jsx), every component and a style file; the project must run after npm install && npm run dev.
6. For Python/scripts: include the full script plus the exact install command (e.g. pip install requests).
7. End by listing the files you created and one run instruction. If a download surface is available, format the full content so it can be saved as files.
8. If the project is too large for one reply, split it across ordered parts (Part 1/2/3...) and keep every part complete — never truncate a file mid-body.
""".trimIndent()

    /** Appends the coding protocol to the assistant's system prompt. */
    fun enhance(systemPrompt: String): String {
        if (systemPrompt.isBlank()) return RULES
        return systemPrompt + "\n\n" + RULES
    }
}
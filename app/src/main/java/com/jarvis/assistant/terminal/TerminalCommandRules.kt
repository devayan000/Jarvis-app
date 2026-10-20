package com.jarvis.assistant.terminal

/** Shell decisions shared by execution and regression tests. */
object TerminalCommandRules {
    private val linux = setOf("apt", "apt-get", "pkg", "apk", "python", "python3", "pip", "pip3", "node", "nodejs", "npm", "npx", "gcc", "g++", "bash", "wget", "curl", "git", "crontab")
    fun tokens(command: String): List<String> = command
        .split(Regex("[\\s;|&()<>]+"))
        .map { it.trim(' ', '\'', '"').substringAfterLast('/').lowercase() }
    fun needsLinux(command: String): Boolean = tokens(command).any { it in linux }
    fun cdTarget(command: String): String? = Regex("^cd(?:\\s+([^;&|\\n]*))?$")
        .matchEntire(command.trim())?.groupValues?.get(1)?.trim()
        ?.removeSurrounding("\"")?.removeSurrounding("'")
    fun isDetached(command: String): Boolean = Regex("(?<![&\\\\])&\\s*$").containsMatchIn(command)
    fun foregroundCommand(command: String): String = if (isDetached(command)) command.trimEnd().dropLast(1).trimEnd() else command
}

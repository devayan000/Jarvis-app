package com.jarvis.assistant.security.cyberlab

import java.util.Locale

/**
 * Execution Gateway.
 * Deny-by-default command gate for the lab: a read-only allowlist, destructive
 * pattern blocking, and secret redaction for everything that gets logged or shown.
 */
object ExecutionGateway {

    data class Verdict(
        val allowed: Boolean,
        val reason: String,
        val command: String,
        val normalized: String,
        val requiresCreatorApproval: Boolean
    )

    private const val MAX_AUDIT_ENTRIES = 40
    private const val MAX_COMMAND_LENGTH = 400
    private const val NL = "\n"

    private val audit = ArrayList<String>()

    private val readOnlyPrefixes = listOf(
        "ls", "uname", "id", "whoami", "pwd", "date", "uptime", "df", "free", "getprop", "ps", "netstat", "cat", "echo", "dumpsys"
    )

    fun classify(command: String): Verdict {
        val raw = command.trim()
        val normalized = raw.toLowerCase(Locale.ROOT)
        if (raw.isEmpty()) return record(Verdict(false, "Empty command.", raw, normalized, false))
        if (raw.length > MAX_COMMAND_LENGTH) return record(Verdict(false, "Command is too long to audit safely.", raw, normalized, false))
        val blocked = blockReason(normalized)
        if (blocked != null) return record(Verdict(false, blocked, raw, normalized, false))
        if (hasShellControl(raw)) {
            return record(Verdict(false, "Piping, chaining, redirection and globbing are not allowed in the lab gateway.", raw, normalized, true))
        }
        val head = normalized.split(" ").firstOrNull { it.isNotBlank() } ?: ""
        if (!readOnlyPrefixes.contains(head)) {
            return record(Verdict(false, "Not on the read-only allowlist; only passive inspection commands pass.", raw, normalized, true))
        }
        return record(Verdict(true, "Allowed: passive read-only inspection.", raw, normalized, false))
    }

    fun isAllowed(command: String): Boolean = classify(command).allowed

    fun redact(text: String): String {
        var output = text
        output = Regex("(?i)(password|passwd|pwd|secret|token|api[_-]?key|apikey|authorization|bearer)([ ]*[:=][ ]*)([^ ]+)")
            .replace(output) { match -> match.groupValues[1] + match.groupValues[2] + "[redacted]" }
        output = Regex("(?i)bearer[ ]+[^ ]+").replace(output, "Bearer [redacted]")
        output = Regex("[A-Za-z0-9]+[_-][A-Za-z0-9_-]{9,}").replace(output, "[redacted]")
        output = Regex("[A-Za-z0-9+_=-]{32,}").replace(output, "[redacted]")
        output = Regex("[*]{4,}").replace(output, "[redacted]")
        return output
    }

    fun auditLog(): String = audit.joinToString(NL)

    fun clearAuditLog() {
        audit.clear()
    }

    fun policySummary(): String =
        "Deny by default. " + readOnlyPrefixes.size + " read-only prefixes allowed. " +
            "Deletion, privilege escalation, installs, downloads, disk changes and scanning are always blocked. " +
            "Every audited command is redacted before it is stored."

    private fun blockReason(normalized: String): String? {
        if (normalized.contains("rm ")) return "Deleting files is never allowed from the lab gateway."
        if (normalized.contains("sudo") || normalized.startsWith("su") || normalized.contains(" su ")) return "Privilege escalation is never allowed."
        if (normalized.contains("mkfs") || normalized.contains("dd if=") || normalized.contains("fdisk")) return "Disk and filesystem operations are never allowed."
        if (normalized.contains("chmod") || normalized.contains("chown")) return "Permission changes are never allowed."
        if (normalized.contains("reboot") || normalized.contains("shutdown") || normalized.contains("poweroff") || normalized.contains("kill")) return "Process and power control is never allowed."
        if (normalized.contains("apt ") || normalized.contains("yum ") || normalized.contains("pkg install") || normalized.contains("pip install") || normalized.contains("npm install")) return "Installing software is never allowed."
        if (normalized.contains("curl") || normalized.contains("wget")) return "Downloads are not allowed; the gateway stays offline by design."
        if (normalized.contains("nmap") || normalized.contains("masscan") || normalized.contains("hydra") || normalized.contains("sqlmap") || normalized.contains("metasploit")) return "Scanning and exploitation tooling is out of scope for the gateway."
        if (normalized.contains("netcat") || normalized.contains("nc ") || normalized.contains("telnet")) return "Remote session tooling is out of scope for the gateway."
        return null
    }

    private fun hasShellControl(command: String): Boolean {
        val forbidden = ";&|><*?!"
        for (character in command) {
            if (forbidden.indexOf(character) >= 0) return true
            if (character.toInt() == 96) return true
            if (character == '(' || character == ')' || character == '{' || character == '}' || character == '[' || character == ']') return true
        }
        return false
    }

    private fun record(verdict: Verdict): Verdict {
        val decision = if (verdict.allowed) "ALLOW" else "BLOCK"
        audit.add(System.currentTimeMillis().toString() + " | " + decision + " | " + redact(verdict.command) + " | " + verdict.reason)
        while (audit.size > MAX_AUDIT_ENTRIES) audit.removeAt(0)
        return verdict
    }
}

package com.jarvis.assistant.build

/**
 * Parses real Gradle and Kotlin compiler output into structured build state.
 * Pure line analysis: it never guesses an outcome and only reports what the log
 * actually said. Used for live progress and for the AI diagnosis step.
 */
object BuildLogParser {

    private const val NL = "\n"

    data class Issue(
        val severity: String,
        val kind: String,
        val message: String,
        val file: String?,
        val line: Int?,
        val column: Int?,
        val fix: String?
    )

    data class Snapshot(
        val issues: List<Issue>,
        val compileErrors: Int,
        val warnings: Int,
        val tasksRun: List<String>,
        val failedTask: String?,
        val currentTask: String?,
        val outcome: String,
        val summaryLine: String?
    ) {
        val hasErrors: Boolean get() = issues.any { it.severity == "ERROR" }
        val firstError: Issue? get() = issues.firstOrNull { it.severity == "ERROR" }

        fun lines(): List<String> {
            val out = ArrayList<String>()
            out.add("outcome: " + outcome + (if (summaryLine.isNullOrBlank()) "" else " (" + summaryLine + ")"))
            out.add("errors: " + issues.count { it.severity == "ERROR" } + " | warnings: " + warnings + " | tasks seen: " + tasksRun.size)
            if (failedTask != null) out.add("failed task: " + failedTask)
            issues.take(12).forEach { issue ->
                val where = if (issue.file == null) "" else " at " + issue.file + (if (issue.line == null) "" else ":" + issue.line)
                out.add("[" + issue.severity + "] " + issue.message + where)
                if (issue.fix != null) out.add("  fix: " + issue.fix)
            }
            return out
        }

        fun topFixes(limit: Int): List<String> =
            issues.filter { it.severity == "ERROR" }.mapNotNull { it.fix }.distinct().take(limit)
    }

    class Accumulator(private val maxTailLines: Int = 400) {
        private val issues = ArrayList<Issue>()
        private val tasks = ArrayList<String>()
        private var compileErrors = 0
        private var warnings = 0
        private var failedTask: String? = null
        private var currentTask: String? = null
        private var outcome = "RUNNING"
        private var summary: String? = null
        private val tail = ArrayList<String>()
        private var awaitingCause = false

        @Synchronized
        fun feed(line: String) {
            tail.add(line)
            while (tail.size > maxTailLines) tail.removeAt(0)

            val text = line.trim()
            if (text.isEmpty()) return

            if (text.startsWith("e: ") || text.contains(": error:")) {
                val location = locationOf(text)
                val message = messageOf(text)
                val kind = kindOf(message)
                issues.add(Issue("ERROR", kind, message, location.first, location.second, location.third, fixFor(kind, message)))
                compileErrors++
                return
            }
            if (text.startsWith("w: ") || text.startsWith("warning:")) {
                warnings++
                issues.add(Issue("WARNING", kindOf(text), messageOf(text), null, null, null, null))
                return
            }
            val taskMatch = Regex("^> Task ([:A-Za-z0-9_.-]+)").find(text)
            if (taskMatch != null) {
                val path = taskMatch.groupValues[1]
                if (text.endsWith("FAILED")) failedTask = path
                if (!tasks.contains(path)) tasks.add(path)
                currentTask = path
                return
            }
            if (text.startsWith("FAILURE: Build failed")) {
                outcome = "FAILED"
                return
            }
            val builder = Regex("^BUILD (SUCCESSFUL|FAILED)( in (.+))?").find(text)
            if (builder != null) {
                outcome = if (builder.groupValues[1] == "SUCCESSFUL") "SUCCESS" else "FAILED"
                if (builder.groupValues[3].isNotBlank()) summary = text
                return
            }
            if (text.startsWith("* What went wrong:")) {
                awaitingCause = true
                return
            }
            if (awaitingCause) {
                awaitingCause = false
                val kind = kindOf(text)
                issues.add(Issue("ERROR", kind, text, null, null, null, fixFor(kind, text)))
                return
            }
            val failedTaskMatch = Regex("^Execution failed for task '([^']+)'").find(text)
            if (failedTaskMatch != null) {
                failedTask = failedTaskMatch.groupValues[1]
                return
            }
            if (Regex("^Could not|^Unable to|^A problem occurred|^Failed to|^Cannot").containsMatchIn(text)) {
                val kind = kindOf(text)
                if (issues.none { it.message == text }) {
                    issues.add(Issue("ERROR", kind, text, null, null, null, fixFor(kind, text)))
                }
            }
        }

        @Synchronized
        fun snapshot(): Snapshot = Snapshot(
            issues = ArrayList(issues),
            compileErrors = compileErrors,
            warnings = warnings,
            tasksRun = ArrayList(tasks),
            failedTask = failedTask,
            currentTask = currentTask,
            outcome = outcome,
            summaryLine = summary
        )

        @Synchronized
        fun tailText(): String = tail.joinToString(NL)
    }

    fun parse(text: String): Snapshot {
        val accumulator = Accumulator()
        text.split(NL).forEach { accumulator.feed(it) }
        return accumulator.snapshot()
    }

    fun kindOf(message: String): String {
        if (Regex("Unresolved reference").containsMatchIn(message)) return "unresolved_reference"
        if (Regex("Type mismatch|Argument type mismatch").containsMatchIn(message)) return "type_mismatch"
        if (Regex("No value passed for parameter|None of the following functions can be called").containsMatchIn(message)) return "missing_argument"
        if (Regex("Cannot infer type").containsMatchIn(message)) return "type_inference"
        if (Regex("Overload resolution ambiguity|ambiguous").containsMatchIn(message)) return "ambiguous"
        if (Regex("Only safe").containsMatchIn(message)) return "nullability"
        if (Regex("Could not resolve|Could not find|Could not GET|Could not download|Unable to resolve dependency").containsMatchIn(message)) return "dependency"
        if (Regex("SDK location not found|sdk[.]dir|ANDROID_HOME").containsMatchIn(message)) return "sdk_missing"
        if (Regex("Failed to find Build Tools|Installed Build Tools revision|aapt2|AAPT2").containsMatchIn(message)) return "build_tools"
        if (Regex("Unsupported class file major version|Unsupported Java|requires Java").containsMatchIn(message)) return "jdk_mismatch"
        if (Regex("Android resource linking failed|resource .* not found").containsMatchIn(message)) return "resources"
        if (Regex("AndroidManifest|manifest merger").containsMatchIn(message)) return "manifest"
        if (Regex("Java heap space|OutOfMemoryError|GC overhead").containsMatchIn(message)) return "memory"
        if (Regex("Permission denied|not executable|No such file or directory").containsMatchIn(message)) return "wrapper"
        if (Regex("Plugin .* not found|plugin with id|Unsupported Android Gradle Plugin").containsMatchIn(message)) return "plugin"
        if (Regex("Timed out|timeout|Read timed out").containsMatchIn(message)) return "network"
        return "other"
    }

    fun fixFor(kind: String, message: String): String? = when (kind) {
        "unresolved_reference" -> "The symbol is not on the classpath or is misspelled. Add the missing dependency or import, or correct the name, and check that the module defining it is a dependency of this one."
        "type_mismatch" -> "The value does not match the declared type. Read both types in the message and convert or correct one of them."
        "missing_argument" -> "A required parameter is missing. Compare the call with its declaration and pass every required argument."
        "type_inference" -> "The type cannot be inferred here. Add an explicit type, for example by naming the generic parameter."
        "ambiguous" -> "Two declarations match. Qualify the call or rename one of them."
        "nullability" -> "A nullable value is used where a non-null one is required. Handle the null case or use a safe call."
        "dependency" -> "A dependency could not be fetched. Check that the version exists, the repository is declared in settings.gradle, and the phone has network access."
        "sdk_missing" -> "Gradle cannot find the Android SDK. Install the platform and build-tools, or pin sdk.dir in local.properties."
        "build_tools" -> "The required build-tools or aapt2 version is missing or not usable on this device architecture. Install the matching build-tools version and rebuild."
        "jdk_mismatch" -> "The Java version does not match what Gradle or the Android plugin needs. Use JDK 17 for Gradle 8.9."
        "resources" -> "Android resource linking failed. Fix the layout, drawable or value file named in the message."
        "manifest" -> "The manifest could not be merged. Fix the attribute or component named in the message."
        "memory" -> "The build ran out of memory. Close other apps and add org.gradle.jvmargs=-Xmx1024m to gradle.properties."
        "wrapper" -> "The wrapper could not be executed. Imported copies lose the executable bit on Android, so run it as sh gradlew."
        "plugin" -> "A Gradle plugin could not be applied. The plugin id or version is wrong or not compatible with this Gradle version."
        "network" -> "A download timed out. Rebuild on a stable connection, or add --offline when the cache is already warm."
        else -> null
    }

    private fun locationOf(text: String): Triple<String?, Int?, Int?> {
        val fileMatch = Regex("file://([^:]+):([0-9]+):([0-9]+)").find(text)
        if (fileMatch != null) {
            return Triple(fileMatch.groupValues[1].substringAfterLast('/'), fileMatch.groupValues[2].toIntOrNull(), fileMatch.groupValues[3].toIntOrNull())
        }
        val javac = Regex("([A-Za-z0-9_./-]+[.](kt|java)):([0-9]+)").find(text)
        if (javac != null) {
            return Triple(javac.groupValues[1].substringAfterLast('/'), javac.groupValues[3].toIntOrNull(), null)
        }
        return Triple(null, null, null)
    }

    private fun messageOf(text: String): String {
        val cleaned = text.removePrefix("e: ").removePrefix("w: ").removePrefix("warning:").trim()
        val withoutPath = Regex("file://[^ ]+ ").replaceFirst(cleaned, "")
        return Regex("^[^ ]+[.](kt|java):([0-9]+): ?(error|warning)?:? ").replaceFirst(withoutPath, "").trim()
    }
}

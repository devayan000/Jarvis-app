package com.jarvis.assistant.build

/**
 * Turns a validated project plus a detected environment into the exact command
 * sequence that would really be executed. No command is invented: the wrapper,
 * the task name and the expected output path are all derived from the project.
 */
object BuildCommandPlanner {

    private val Q: String = 34.toChar().toString()
    private const val NL = "\n"

    val SUPPORTED_TASKS = listOf("assembleDebug", "test", "assembleRelease")

    data class Step(val index: Int, val label: String, val commandLine: String, val kind: String)

    data class Plan(
        val task: String,
        val workingDir: String,
        val steps: List<Step>,
        val blocked: Boolean,
        val blockers: List<String>,
        val warnings: List<String>,
        val requiresApproval: Boolean,
        val expectedArtifact: String?,
        val timeoutSeconds: Int,
        val notes: List<String>
    ) {
        fun lines(): List<String> {
            val out = ArrayList<String>()
            out.add("task: " + task + " in " + workingDir)
            if (blocked) {
                out.add("status: blocked")
                blockers.forEach { out.add("  blocked by: " + it) }
            } else {
                out.add("status: ready")
            }
            steps.forEach { out.add("  step " + it.index + ": " + it.commandLine) }
            warnings.forEach { out.add("warning: " + it) }
            notes.forEach { out.add("note: " + it) }
            out.add("approval required before running: " + requiresApproval)
            return out
        }
    }

    fun plan(
        task: String,
        workingDir: String,
        project: BuildProjectScanner.Report,
        environment: BuildEnvironmentManager.Report,
        signatureConfigured: Boolean
    ): Plan {
        val blockers = ArrayList<String>()
        val warnings = ArrayList<String>()
        val notes = ArrayList<String>()

        if (!SUPPORTED_TASKS.contains(task)) {
            blockers.add("Only " + SUPPORTED_TASKS.joinToString(", ") + " are supported.")
        }
        project.blockers.forEach { blockers.add(it.message) }
        project.warnings.forEach { warnings.add(it.message) }

        if (!environment.shellAvailable) blockers.add("No shell process is available to run the build.")
        if (!environment.javaReady) blockers.add("A JDK 17 or newer is required before Gradle can run.")
        if (!environment.gradleReady && !project.gradlewPresent) {
            blockers.add("Neither a project wrapper nor a Gradle installation was found.")
        }
        if (!environment.androidSdkReady) {
            blockers.add("The Android SDK with a platform and build-tools is missing.")
        }
        if (task == "assembleRelease" && !signatureConfigured) {
            warnings.add("No signing configuration was found, so the release build will produce an unsigned APK.")
        }
        if (environment.gradleCachePresent) {
            notes.add("A warm Gradle cache exists; add --offline to avoid network downloads if the build fails on connectivity.")
        }
        notes.add("Builds run with --no-daemon because a phone has limited memory, and --console=plain so the log stays parseable.")
        if (project.remoteScripts.isNotEmpty()) {
            warnings.add("The project runs " + project.remoteScripts.size + " remote Gradle script(s); they execute with your app's permissions.")
        }

        val wrapperPrefix = if (project.gradlewPresent) "sh gradlew" else "gradle"
        val commandLine = wrapperPrefix + " " + task + " --no-daemon --console=plain --stacktrace"
        val steps = if (blockers.isEmpty()) listOf(Step(1, "Run " + task, commandLine, "gradle")) else emptyList()

        return Plan(
            task = task,
            workingDir = workingDir,
            steps = steps,
            blocked = blockers.isNotEmpty(),
            blockers = blockers,
            warnings = warnings,
            requiresApproval = task == "assembleRelease" || project.remoteScripts.isNotEmpty(),
            expectedArtifact = if (blockers.isEmpty() && task != "test") expectedArtifact(task, project, signatureConfigured) else null,
            timeoutSeconds = if (task == "test") 900 else 1800,
            notes = notes
        )
    }

    fun expectedArtifact(task: String, project: BuildProjectScanner.Report, signatureConfigured: Boolean): String? {
        val module = project.modules.firstOrNull() ?: return null
        val flavor = ""
        return when (task) {
            "assembleDebug" -> module + "/build/outputs/apk/debug/" + module + "-debug.apk"
            "assembleRelease" -> {
                val name = if (signatureConfigured) module + "-release.apk" else module + "-release-unsigned.apk"
                module + "/build/outputs/apk/release/" + name
            }
            else -> null
        }
    }

    fun commandFor(task: String, project: BuildProjectScanner.Report): String {
        val wrapperPrefix = if (project.gradlewPresent) "sh gradlew" else "gradle"
        return wrapperPrefix + " " + task + " --no-daemon --console=plain --stacktrace"
    }
}

package com.jarvis.assistant.build

import android.content.Context
import android.content.Intent
import com.jarvis.assistant.security.cyberlab.ExecutionGateway
import java.io.File

/**
 * Jarvis native build skill.
 * It scans a real project, checks the real environment, plans the exact Gradle
 * command and runs it through the app's own shell. When the environment cannot
 * build, it says precisely what is missing - it never fabricates an APK or a
 * success log, and a fix counts as verified only after a real rebuild.
 */
class NativeBuildSkill(
    private val context: Context,
    private val workspaceRoot: File,
    private val history: BuildHistoryRepository
) {

    fun interface ShellRunner {
        fun run(commandLine: String, workingDir: File, timeoutSeconds: Int): ShellOutput
    }

    data class ShellOutput(
        val exitCode: Int,
        val output: String,
        val timedOut: Boolean,
        val cancelled: Boolean
    )

    data class SkillDescriptor(
        val id: String,
        val name: String,
        val summary: String,
        val supportedTasks: List<String>,
        val phrasesEnglish: List<String>,
        val phrasesBengali: List<String>,
        val phrasesHindi: List<String>
    )

    data class BuildOutcome(
        val task: String,
        val executed: Boolean,
        val success: Boolean,
        val exitCode: Int,
        val plan: BuildCommandPlanner.Plan,
        val snapshot: BuildLogParser.Snapshot,
        val apkPath: String?,
        val message: String,
        val historyId: String?
    )

    @Volatile private var running = false
    @Volatile private var cancelled = false
    @Volatile private var runner: ShellRunner? = null
    @Volatile private var cancelHook: (() -> Boolean)? = null

    fun connect(shellRunner: ShellRunner) {
        runner = shellRunner
    }

    fun setCancelHook(hook: () -> Boolean) {
        cancelHook = hook
    }

    fun isRunning(): Boolean = running

    fun descriptor(): SkillDescriptor = SkillDescriptor(
        id = SKILL_ID,
        name = "Native build engine",
        summary = "Scans an Android project, checks this phone's build environment and runs a real Gradle build locally.",
        supportedTasks = BuildCommandPlanner.SUPPORTED_TASKS,
        phrasesEnglish = listOf(
            "scan this android project",
            "check my build environment",
            "build the debug apk",
            "build the release apk",
            "show build errors",
            "cancel the current build",
            "export the apk"
        ),
        phrasesBengali = listOf(
            "এই অ্যান্ড্রয়েড প্রজেক্ট স্ক্যান করো",
            "বিল্ড এনভায়রনমেন্ট চেক করো",
            "ডিবাগ এপিকে বানাও",
            "রিলিজ এপিকে বানাও",
            "বিল্ড এরর দেখাও",
            "চলমান বিল্ড বাতিল করো",
            "এপিকে এক্সপোর্ট করো"
        ),
        phrasesHindi = listOf(
            "इस एंड्रॉयड प्रोजेक्ट को स्कैन करो",
            "बिल्ड एनवायरनमेंट चेक करो",
            "डीबग एपीके बनाओ",
            "रिलीज़ एपीके बनाओ",
            "बिल्ड एरर दिखाओ",
            "चालू बिल्ड रद्द करो",
            "एपीके एक्सपोर्ट करो"
        )
    )

    fun powers(projectRoot: File): List<BuildEnvironmentManager.Capability> = environment(projectRoot).capabilities

    fun powerState(projectRoot: File, power: String): String =
        environment(projectRoot).capability(power)?.state ?: "UNAVAILABLE"

    fun environment(projectRoot: File): BuildEnvironmentManager.Report {
        val input = BuildEnvironmentManager.DetectInput(
            envRoot = workspaceRoot,
            termuxInstalled = isPackageInstalled("com.termux"),
            termuxRunCommandAvailable = isTermuxRunCommandAvailable(),
            canInstallPackages = canRequestPackageInstalls()
        )
        val active = runner
        val probe = BuildEnvironmentManager.detect(projectRoot, input) { command ->
            if (active == null) null else runCatching { active.run(command, projectRoot, PROBE_TIMEOUT_SECONDS).output }.getOrNull()
        }
        return BuildEnvironmentManager.evaluate(probe)
    }

    fun scan(projectRoot: File): BuildProjectScanner.Report {
        val files = ArrayList<BuildProjectScanner.ProjectFile>()
        var inspected = 0
        projectRoot.walkTopDown()
            .onEnter { dir -> !SKIPPED_DIRS.contains(dir.name) }
            .filter { it.isFile && inspected < MAX_SCAN_FILES }
            .forEach { file ->
                inspected++
                val relative = file.relativeTo(projectRoot).path.replace(File.separatorChar, '/')
                if (isTextCandidate(relative)) {
                    val text = runCatching { file.readText() }.getOrElse { "" }
                    val clipped = if (text.length > MAX_TEXT_CHARS) text.substring(0, MAX_TEXT_CHARS) else text
                    files.add(BuildProjectScanner.ProjectFile(relative, clipped))
                } else {
                    files.add(BuildProjectScanner.ProjectFile(relative, ""))
                }
            }
        return BuildProjectScanner.scan(projectRoot.absolutePath, files)
    }

    fun plan(task: String, projectRoot: File): BuildCommandPlanner.Plan {
        val project = scan(projectRoot)
        val report = environment(projectRoot)
        return BuildCommandPlanner.plan(task, projectRoot.absolutePath, project, report, signatureConfigured(project))
    }

    /** Runs the planned commands for real. Blocking: call it from a background thread. */
    fun build(task: String, projectRoot: File): BuildOutcome {
        val project = scan(projectRoot)
        val report = environment(projectRoot)
        val plan = BuildCommandPlanner.plan(task, projectRoot.absolutePath, project, report, signatureConfigured(project))

        if (plan.blocked) {
            return BuildOutcome(task, false, false, -1, plan, BuildLogParser.parse(""), null,
                "Build not started. " + plan.blockers.joinToString(" "), null)
        }
        val active = runner
        if (active == null) {
            return BuildOutcome(task, false, false, -1, plan, BuildLogParser.parse(""), null,
                "The shell runner is not connected, so nothing was executed.", null)
        }
        if (running) {
            return BuildOutcome(task, false, false, -1, plan, BuildLogParser.parse(""), null,
                "A build is already running. Cancel it first.", null)
        }

        running = true
        cancelled = false
        val startedAt = System.currentTimeMillis()
        val accumulator = BuildLogParser.Accumulator()
        var exitCode = -1
        var timedOut = false
        try {
            for (step in plan.steps) {
                val result = active.run(step.commandLine, projectRoot, plan.timeoutSeconds)
                accumulator.feed(result.output)
                exitCode = result.exitCode
                timedOut = result.timedOut
                if (result.cancelled) {
                    accumulator.feed("cancelled by user")
                    break
                }
                if (result.exitCode != 0) break
            }
        } finally {
            running = false
        }

        val snapshot = accumulator.snapshot()
        val apk = plan.expectedArtifact?.let { locateArtifact(projectRoot, it) }
        val success = !cancelled && !timedOut && exitCode == 0 && snapshot.outcome != "FAILED"
        val message = when {
            cancelled -> "Build cancelled."
            timedOut -> "Build timed out after " + plan.timeoutSeconds + " seconds and was stopped."
            success -> "Build finished: " + snapshot.outcome + (if (apk == null) "" else ". APK: " + apk)
            else -> "Build failed" + (if (snapshot.failedTask == null) "" else " at " + snapshot.failedTask) +
                ". " + (snapshot.firstError?.message ?: "See the log for the first error.")
        }

        val entry = history.record(
            BuildHistoryRepository.Entry(
                id = startedAt.toString(),
                task = task,
                projectName = project.projectName,
                projectPath = projectRoot.absolutePath,
                startedAt = startedAt,
                durationMs = System.currentTimeMillis() - startedAt,
                outcome = if (success) "SUCCESS" else if (cancelled) "CANCELLED" else if (timedOut) "TIMEOUT" else "FAILED",
                exitCode = exitCode,
                failedTask = snapshot.failedTask,
                errorCount = snapshot.issues.count { it.severity == "ERROR" },
                apkPath = apk,
                apkBytes = if (apk == null) 0L else File(apk).length(),
                logTail = ExecutionGateway.redact(accumulator.tailText())
            )
        )

        return BuildOutcome(task, true, success, exitCode, plan, snapshot, apk, message, entry.id)
    }

    fun cancel(): Boolean {
        if (!running) return false
        cancelled = true
        val hook = cancelHook ?: return true
        return runCatching { hook.invoke() }.getOrDefault(true)
    }

    fun recentBuilds(limit: Int): List<BuildHistoryRepository.Entry> = history.recent(limit)

    fun diagnoseLog(logText: String): BuildLogParser.Snapshot = BuildLogParser.parse(logText)

    fun locateArtifact(projectRoot: File, relativePath: String): String? {
        val file = File(projectRoot, relativePath)
        if (!file.isFile || !file.canRead()) return null
        return file.absolutePath
    }

    private fun signatureConfigured(project: BuildProjectScanner.Report): Boolean {
        val texts = project.gradleFiles.joinToString(" ")
        return texts.contains("signingConfig")
    }

    private fun isTextCandidate(relative: String): Boolean {
        if (relative.endsWith("AndroidManifest.xml")) return true
        return TEXT_SUFFIXES.any { relative.endsWith(it) }
    }

    private fun isPackageInstalled(packageName: String): Boolean = try {
        context.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (error: Throwable) {
        false
    }

    private fun isTermuxRunCommandAvailable(): Boolean {
        val intent = Intent("com.termux.RUN_COMMAND").setClassName("com.termux", "com.termux.app.RunCommandService")
        if (context.packageManager.queryIntentServices(intent, 0).isNotEmpty()) return true
        return try {
            context.packageManager.resolveService(intent, 0) != null
        } catch (error: Throwable) {
            false
        }
    }

    private fun canRequestPackageInstalls(): Boolean = try {
        context.packageManager.canRequestPackageInstalls()
    } catch (error: Throwable) {
        false
    }

    companion object {
        const val SKILL_ID = "native_build"
        private const val PROBE_TIMEOUT_SECONDS = 30
        private const val MAX_SCAN_FILES = 6000
        private const val MAX_TEXT_CHARS = 400000
        private val SKIPPED_DIRS = listOf("build", ".gradle", ".git", ".idea", ".cxx", "cxx", "node_modules", "outputs", "tmp")
        private val TEXT_SUFFIXES = listOf(".gradle", ".gradle.kts", ".kts", ".properties", ".toml", ".pro", ".txt", ".md")
    }
}

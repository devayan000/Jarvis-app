package com.jarvis.assistant.terminal

import com.jarvis.assistant.JarvisApp
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Termux-style shell runner. Executes commands in the background and keeps an output history. */
object TerminalManager {

    data class TerminalResult(val id: String, val command: String, val output: String, val exitCode: Int)

    // Commands that need a real Linux filesystem — routed through proot + Alpine rootfs.
    private val prootCommands = setOf(
        "apt", "apt-get", "pkg", "apk", "python", "python3", "pip", "pip3",
        "node", "nodejs", "npm", "npx", "gcc", "g++", "bash", "wget", "curl", "crontab"
    )

    // Alpine packages JARVIS installs once, so python, node and downloads really work.
    private val toolPackages = mapOf(
        "python" to listOf("python3", "py3-pip"),
        "python3" to listOf("python3", "py3-pip"),
        "pip" to listOf("py3-pip"),
        "pip3" to listOf("py3-pip"),
        "node" to listOf("nodejs"),
        "nodejs" to listOf("nodejs"),
        "npm" to listOf("nodejs", "npm"),
        "npx" to listOf("nodejs", "npm"),
        "bash" to listOf("bash"),
        "wget" to listOf("wget"),
        "curl" to listOf("curl"),
        "git" to listOf("git"),
        "gcc" to listOf("build-base"),
        "g++" to listOf("build-base")
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val history = ArrayDeque<TerminalResult>()
    private val lock = Any()
    private val processes = ConcurrentHashMap<String, Process>()
    private val active = ConcurrentHashMap.newKeySet<String>()
    private val stopGeneration = AtomicInteger()

    internal fun track(process: Process): String = newId().also { processes[it] = process }
    internal fun untrack(id: String) { processes.remove(id) }
    private fun finishTask(id: String) {
        active.remove(id)
        if (active.isEmpty()) JarvisApp.instance.stopService(android.content.Intent(JarvisApp.instance, TerminalTaskService::class.java))
    }
    fun stopAll(): Int {
        stopGeneration.incrementAndGet()
        val running = processes.values.toList()
        running.forEach { runCatching { it.destroyForcibly() } }
        return running.size
    }

    @Volatile
    private var workingDir: String = ""

    /** Writable workspace inside JARVIS's own storage - never the phone's read-only root. */
    fun workspaceDir(): File {
        val dir = File(JarvisApp.instance.filesDir, "jarvis_workspace")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun resolveTarget(target: String): File = when {
        target.isBlank() -> workspaceDir()
        target == "~" -> workspaceDir()
        target.startsWith("/") -> File(target)
        else -> File(currentDir(), target)
    }

    fun currentDir(): String = workingDir.ifBlank { workspaceDir().absolutePath }

    /** True when any command in the line needs the Linux rootfs, pipelines and scripts included. */
    private fun needsLinux(cmd: String): Boolean = TerminalCommandRules.needsLinux(cmd)

    /** Installs python / node / download tools inside Alpine the first time they are asked for. */
    private fun ensureTooling(command: String, log: StringBuilder): Boolean {
        val tokens = TerminalCommandRules.tokens(command)
        val wanted = toolPackages.filterKeys { it in tokens }
        if (wanted.isEmpty()) return true
        val missing = wanted.filter { (tool, _) -> !PRootBootstrap.hasTool(tool) }
        if (missing.isEmpty()) return ensurePythonEnvironment(wanted.keys, log)
        val names = missing.keys.joinToString(", ")
        log.appendLine("Setting up " + names + " inside the Linux environment (one time, internet lagbe)...")
        val packages = missing.values.flatten().distinct().joinToString(" ")
        val install = PRootBootstrap.runRaw("apk update >/dev/null 2>&1; apk add --no-cache " + packages)
        if (!install.first) {
            log.appendLine("Setup fail: " + install.second)
            return false
        }
        log.appendLine("Ready: " + names)
        return ensurePythonEnvironment(wanted.keys, log)
    }

    private fun ensurePythonEnvironment(tools: Set<String>, log: StringBuilder): Boolean {
        if (tools.none { it in setOf("python", "python3", "pip", "pip3") }) return true
        val result = PRootBootstrap.runRaw("test -x /root/.jarvis-venv/bin/python || python3 -m venv /root/.jarvis-venv")
        if (!result.first) log.appendLine("Python environment setup failed: " + result.second)
        return result.first
    }

    /** Fire-and-forget background execution so the UI and assistant stay responsive. */
    fun run(command: String, timeoutMs: Long = 30000, onDone: (TerminalResult) -> Unit = {}) {
        scope.launch { onDone(runSuspend(command, timeoutMs)) }
    }

    /** Explicit one-time environment setup (also happens automatically on first package command). */
    fun setupEnvironment(onProgress: (String) -> Unit = {}, onDone: (Boolean) -> Unit = {}) {
        scope.launch {
            val ready = runCatching { PRootBootstrap.setup(onProgress) }.getOrDefault(false)
            onDone(ready)
        }
    }

    fun isLinuxEnvReady(): Boolean = PRootBootstrap.isReady()

    /**
     * Maps Termux-style commands onto the Alpine rootfs and decides whether the
     * command needs proot. Returns (command, needsProot).
     */
    private fun routeCommand(cmd: String): Pair<String, Boolean> {
        val parts = cmd.split(Regex("\\s+"))
        val first = parts.firstOrNull()?.lowercase() ?: ""
        if (!needsLinux(cmd)) return cmd to false
        val mapped = when (first) {
            "apt", "apt-get", "pkg" -> {
                val rest = parts.drop(1)
                val adjusted = if (rest.firstOrNull()?.lowercase() == "install") listOf("add") + rest.drop(1) else rest
                "apk " + adjusted.joinToString(" ")
            }
            else -> cmd
        }
        return mapped to true
    }

    /** Suspend version for agent tools and services. */
    suspend fun runSuspend(command: String, timeoutMs: Long = 30000): TerminalResult = withContext(Dispatchers.IO) {
        val trimmed = command.trim()
        // cd persists across commands, like a real shell session.
        val cdTarget = TerminalCommandRules.cdTarget(trimmed)
        if (cdTarget != null) {
            val target = cdTarget
            val candidate = resolveTarget(target)
            val result = if (candidate.isDirectory) {
                workingDir = candidate.canonicalPath
                TerminalResult(newId(), command, "(cwd: " + candidate.canonicalPath + ")", 0)
            } else {
                TerminalResult(newId(), command, "cd: no such directory: " + target, 1)
            }
            addToHistory(result)
            return@withContext result
        }
        val taskId = newId()
        val generation = stopGeneration.get()
        var retained = false
        active.add(taskId)
        try {
            TerminalTaskService.start(JarvisApp.instance)
            val detached = TerminalCommandRules.isDetached(trimmed)
            val executable = TerminalCommandRules.foregroundCommand(trimmed)
            val (mapped, useProot) = routeCommand(executable)
            val bootstrapLog = StringBuilder()
            if (useProot && !PRootBootstrap.isReady()) {
                // First run: download proot + Alpine rootfs once (APK size stays the same).
                val ready = runCatching { PRootBootstrap.setup { bootstrapLog.appendLine(it) } }.getOrDefault(false)
                if (!ready) {
                    val result = TerminalResult(
                        newId(), command,
                        (bootstrapLog.toString().trim() + "\nEnvironment setup failed — check internet connection.").trim(),
                        -1
                    )
                    addToHistory(result)
                    return@withContext result
                }
            }
            if (useProot && !ensureTooling(mapped, bootstrapLog)) {
                val result = TerminalResult(newId(), command, bootstrapLog.toString().trim(), -1)
                addToHistory(result)
                return@withContext result
            }
            if (generation != stopGeneration.get()) throw InterruptedException("Command stopped before execution.")
            val effectiveTimeout = if (useProot) maxOf(timeoutMs, 600_000) else timeoutMs
            val pb = if (useProot) {
                ProcessBuilder(PRootBootstrap.launchCommand(mapped)).redirectErrorStream(true)
            } else {
                ProcessBuilder("/system/bin/sh", "-c", executable).redirectErrorStream(true)
            }
            pb.directory(File(currentDir()))
            if (useProot) {
                pb.environment()["HOME"] = "/root"
                pb.environment()["PATH"] = "/root/.jarvis-venv/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
            }
            val proc = pb.start()
            val processId = track(proc)
            if (generation != stopGeneration.get()) proc.destroyForcibly()
            val out = StringBuffer()
            if (bootstrapLog.isNotBlank()) out.appendLine(bootstrapLog.toString().trim())
            if (detached) {
                val logFile = File(workspaceDir(), "background-" + taskId + ".log")
                out.appendLine("Running in the background. Use Stop to end terminal tasks.")
                out.appendLine("Live output: " + logFile.absolutePath)
                retained = true
                Thread {
                    try {
                        logFile.bufferedWriter().use { writer ->
                            proc.inputStream.bufferedReader().forEachLine { line ->
                                writer.appendLine(line)
                                writer.flush()
                            }
                        }
                        val exit = proc.waitFor()
                        addToHistory(TerminalResult(taskId, command, "Background task exited (" + exit + "). Log: " + logFile.absolutePath, exit))
                    } catch (e: Exception) {
                        addToHistory(TerminalResult(taskId, command, "Background task ended: " + (e.message ?: "stopped"), -1))
                    } finally {
                        untrack(processId)
                        finishTask(taskId)
                    }
                }.apply { isDaemon = true; start() }
                val running = TerminalResult(taskId, command, out.toString().trim(), 0)
                addToHistory(running)
                return@withContext running
            }
            val reader = Thread {
                runCatching {
                    proc.inputStream.bufferedReader().forEachLine { line ->
                        synchronized(out) {
                            out.appendLine(line)
                            if (out.length > 262144) out.delete(0, out.length - 131072)
                        }
                    }
                }
            }.apply { isDaemon = true }
            reader.start()
            val exited = proc.waitFor(effectiveTimeout, TimeUnit.MILLISECONDS)
            if (!exited) proc.destroyForcibly()
            reader.join(2000)
            untrack(processId)
            if (!exited) out.appendLine("Command timed out and was stopped.")
            val result = TerminalResult(
                newId(), command,
                out.toString().trim().ifBlank { "(no output)" },
                if (exited) proc.exitValue() else -1
            )
            addToHistory(result)
            result
        } catch (e: Exception) {
            val result = TerminalResult(newId(), command, "Error: " + (e.message ?: e.javaClass.simpleName), -1)
            addToHistory(result)
            result
        } finally {
            if (!retained) finishTask(taskId)
        }
    }

    fun historyList(): List<TerminalResult> = synchronized(lock) { history.toList() }
    fun clearHistory() = synchronized(lock) { history.clear() }

    private fun addToHistory(r: TerminalResult) = synchronized(lock) {
        history.addLast(r)
        while (history.size > 200) history.removeFirst()
    }

    private fun newId() = UUID.randomUUID().toString()
}

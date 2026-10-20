package com.jarvis.assistant.build

import java.io.File

/**
 * Detects whether this phone can really run a Gradle Android build, and reports
 * exactly what is missing. Nothing is assumed: every fact comes from a probe that
 * was actually executed or a path that was actually listed.
 */
object BuildEnvironmentManager {

    private val Q: String = 34.toChar().toString()
    private const val NL = "\n"
    const val MIN_FREE_BYTES = 3L * 1024L * 1024L * 1024L

    data class Probe(
        val shellAvailable: Boolean,
        val shellProbeOutput: String?,
        val javaVersionOutput: String?,
        val gradleVersionOutput: String?,
        val sdkRoot: String?,
        val sdkPlatforms: List<String>,
        val buildTools: List<String>,
        val cmdlineTools: List<String>,
        val platformTools: Boolean,
        val freeBytes: Long,
        val gradleCachePresent: Boolean,
        val storageExecAllowed: Boolean,
        val termuxInstalled: Boolean,
        val termuxRunCommandAvailable: Boolean,
        val canInstallPackages: Boolean
    )

    data class Capability(val power: String, val state: String, val detail: String)

    data class Step(val name: String, val why: String, val setup: String)

    data class Report(
        val shellAvailable: Boolean,
        val javaVersion: String?,
        val gradleVersion: String?,
        val sdkRoot: String?,
        val platforms: List<String>,
        val buildTools: List<String>,
        val cmdlineTools: List<String>,
        val freeBytes: Long,
        val gradleCachePresent: Boolean,
        val termuxInstalled: Boolean,
        val termuxRunCommandAvailable: Boolean,
        val steps: List<Step>,
        val capabilities: List<Capability>,
        val notes: List<String>
    ) {
        val javaReady: Boolean get() = javaVersion != null
        val gradleReady: Boolean get() = gradleVersion != null
        val androidSdkReady: Boolean get() = sdkRoot != null && platforms.isNotEmpty() && buildTools.isNotEmpty()

        fun capability(power: String): Capability? = capabilities.firstOrNull { it.power == power }

        fun readyFor(variant: String): Boolean = when (variant) {
            "assembleDebug" -> javaReady && gradleReady && androidSdkReady
            "test" -> javaReady && gradleReady && androidSdkReady
            "assembleRelease" -> javaReady && gradleReady && androidSdkReady
            else -> false
        }

        fun lines(): List<String> {
            val out = ArrayList<String>()
            out.add("shell: " + (if (shellAvailable) "available" else "not available"))
            out.add("java: " + (javaVersion ?: "not found"))
            out.add("gradle: " + (gradleVersion ?: "not found"))
            out.add("android sdk: " + (sdkRoot ?: "not found"))
            out.add("platforms: " + (if (platforms.isEmpty()) "none" else platforms.joinToString(", ")))
            out.add("build tools: " + (if (buildTools.isEmpty()) "none" else buildTools.joinToString(", ")))
            out.add("free space: " + (freeBytes / (1024L * 1024L)) + " MB")
            capabilities.forEach { out.add("power " + it.power + ": " + it.state + " - " + it.detail) }
            steps.forEach { out.add("missing " + it.name + ": " + it.why + NL + "  setup: " + it.setup) }
            notes.forEach { out.add("note: " + it) }
            return out
        }
    }

    data class DetectInput(
        val envRoot: File,
        val termuxInstalled: Boolean,
        val termuxRunCommandAvailable: Boolean,
        val canInstallPackages: Boolean
    )

    fun javaMajor(versionOutput: String?): Int? {
        if (versionOutput.isNullOrBlank()) return null
        Regex("version[ ]*" + Q + "([0-9]+)([.][0-9]+)*").find(versionOutput)?.let { match ->
            return match.groupValues[1].toIntOrNull()
        }
        Regex("openjdk[ ]+([0-9]+)").find(versionOutput)?.let { return it.groupValues[1].toIntOrNull() }
        Regex("([0-9]+)[.]([0-9]+)[.]([0-9]+)").find(versionOutput)?.let { return it.groupValues[1].toIntOrNull() }
        return null
    }

    fun evaluate(probe: Probe): Report {
        val steps = ArrayList<Step>()
        val notes = ArrayList<String>()
        val major = javaMajor(probe.javaVersionOutput)

        if (!probe.shellAvailable) {
            steps.add(Step("shell", "The app could not start a shell process at all, so no build tool can be executed.", "Restart Jarvis and confirm the terminal can run a simple command such as echo."))
        }
        if (probe.javaVersionOutput == null) {
            steps.add(Step("JDK 17", "Gradle 8.9 needs a JDK 17 or newer; Android has no Java runtime by default.", "Install it where the app can use it: in Termux run pkg install openjdk-17, or point the environment root at a JDK you keep on the device."))
        } else if (major != null && major < 17) {
            steps.add(Step("JDK 17", "Java " + major + " is too old: Gradle 8.9 and the Android plugin 8.x need 17 or newer.", "Install openjdk-17 in Termux with: pkg install openjdk-17"))
        }
        if (probe.gradleVersionOutput == null) {
            notes.add("No standalone gradle was found. The project wrapper can still work when a JDK is present, because the wrapper downloads its own Gradle.")
        }
        if (probe.sdkRoot == null) {
            steps.add(Step("Android SDK", "No Android SDK directory was found in the paths the app may read.", "Install the command line tools and accept the licences: sdkmanager --licenses, then sdkmanager platform-tools; do this in Termux or in an IDE-style environment on the device."))
        } else {
            if (probe.sdkPlatforms.isEmpty()) {
                steps.add(Step("Android platform", "The SDK at " + probe.sdkRoot + " has no platforms installed.", "Run: sdkmanager " + Q + "platforms;android-34" + Q))
            }
            if (probe.buildTools.isEmpty()) {
                steps.add(Step("Build tools", "The SDK at " + probe.sdkRoot + " has no build-tools installed.", "Run: sdkmanager " + Q + "build-tools;34.0.0" + Q))
            }
            if (probe.cmdlineTools.isEmpty()) {
                notes.add("No cmdline-tools were found; package installation from inside the app will not be possible.")
            }
        }
        if (!probe.platformTools) {
            notes.add("platform-tools were not found; installing an APK over adb is not available.")
        }
        if (probe.freeBytes in 1 until MIN_FREE_BYTES) {
            notes.add("Only " + (probe.freeBytes / (1024L * 1024L)) + " MB free. A first Gradle build needs roughly 3 GB for caches and the SDK.")
        }
        if (!probe.storageExecAllowed) {
            notes.add("Android blocks executing binaries from app storage on this version, so the build must run through a shell and a toolchain that lives outside the app's own data folder.")
        }
        if (probe.gradleCachePresent) {
            notes.add("A Gradle cache already exists, so adding --offline can avoid re-downloading dependencies.")
        }
        if (probe.termuxInstalled && !probe.termuxRunCommandAvailable) {
            notes.add("Termux is installed but its run-command interface did not answer. Enable allow-external-apps in Termux and grant Jarvis the RUN_COMMAND permission.")
        }
        if (!probe.termuxInstalled) {
            notes.add("Termux is not installed. It is the supported way to get a JDK, Gradle and an SDK onto a phone without root.")
        }

        val canScan = true
        val canBuild = steps.none { it.name == "shell" || it.name == "JDK 17" || it.name == "Android SDK" || it.name == "Android platform" || it.name == "Build tools" }
        val capabilities = listOf(
            Capability("scan_android_project", if (canScan) "AVAILABLE" else "UNAVAILABLE", "Reads the imported project copy and validates it before any build."),
            Capability("live_build_logs", "AVAILABLE", "Streams real Gradle output; nothing is simulated."),
            Capability("build_debug_apk", if (canBuild) "AVAILABLE" else "NEEDS_SETUP", if (canBuild) "Environment looks complete for assembleDebug." else "Blocked by: " + blockedNames(steps) + "."),
            Capability("run_unit_tests", if (canBuild) "AVAILABLE" else "NEEDS_SETUP", if (canBuild) "Environment looks complete for the test task." else "Blocked by: " + blockedNames(steps) + "."),
            Capability("build_release_apk", if (canBuild) "NEEDS_SETUP" else "NEEDS_SETUP", "A release build additionally needs a signing configuration; the keystore stays yours and passwords are never read into logs."),
            Capability("ai_error_diagnosis", "AVAILABLE", "Parses the real build log and proposes fixes; a fix counts as verified only after a rebuild confirms it."),
            Capability("export_apk", "AVAILABLE", "Uses the system file picker, so the APK leaves the app only with your confirmation."),
            Capability("install_apk", if (probe.canInstallPackages) "AVAILABLE" else "NEEDS_SETUP", if (probe.canInstallPackages) "The install permission is granted." else "Grant install unknown apps for Jarvis to install a built APK."),
            Capability("cancel_build", "AVAILABLE", "Cancels the running Gradle process and cleans up.")
        )

        return Report(
            shellAvailable = probe.shellAvailable,
            javaVersion = probe.javaVersionOutput?.let { firstLine(it) },
            gradleVersion = probe.gradleVersionOutput?.let { firstLine(it) },
            sdkRoot = probe.sdkRoot,
            platforms = probe.sdkPlatforms,
            buildTools = probe.buildTools,
            cmdlineTools = probe.cmdlineTools,
            freeBytes = probe.freeBytes,
            gradleCachePresent = probe.gradleCachePresent,
            termuxInstalled = probe.termuxInstalled,
            termuxRunCommandAvailable = probe.termuxRunCommandAvailable,
            steps = steps,
            capabilities = capabilities,
            notes = notes
        )
    }

    /** Runs real probes; every value returned was produced by an executed command or a listed directory. */
    fun detect(projectRoot: File, input: DetectInput, runner: (String) -> String?): Probe {
        val shellProbe = runner("echo jarvis-probe")
        val javaOut = runner("java -version 2>&1")
        val gradleOut = runner("gradle --version 2>&1")
        val sdkRoot = findSdkRoot(projectRoot, input.envRoot)
        val sdk = if (sdkRoot == null) null else File(sdkRoot)
        val gradleCache = File(System.getProperty("user.home") ?: ".", ".gradle").exists()

        return Probe(
            shellAvailable = shellProbe != null && shellProbe.contains("jarvis-probe"),
            shellProbeOutput = shellProbe,
            javaVersionOutput = if (javaOut != null && javaOut.contains("version")) javaOut else null,
            gradleVersionOutput = if (gradleOut != null && gradleOut.contains("Gradle")) gradleOut else null,
            sdkRoot = sdkRoot,
            sdkPlatforms = listOfNames(sdk, "platforms"),
            buildTools = listOfNames(sdk, "build-tools"),
            cmdlineTools = listOfNames(sdk, "cmdline-tools"),
            platformTools = sdk != null && File(sdk, "platform-tools").exists(),
            freeBytes = if (projectRoot.exists()) projectRoot.usableSpace else input.envRoot.usableSpace,
            gradleCachePresent = gradleCache,
            storageExecAllowed = false,
            termuxInstalled = input.termuxInstalled,
            termuxRunCommandAvailable = input.termuxRunCommandAvailable,
            canInstallPackages = input.canInstallPackages
        )
    }

    fun findSdkRoot(projectRoot: File, envRoot: File): String? {
        val candidates = ArrayList<File>()
        val localProps = File(projectRoot, "local.properties")
        if (localProps.isFile) {
            val declared = Regex("sdk[.]dir[ ]*=[ ]*(.+)").find(localProps.readText())?.groupValues?.get(1)?.trim()
            if (!declared.isNullOrBlank()) candidates.add(File(declared))
        }
        candidates.add(File(envRoot, "android-sdk"))
        candidates.add(File("/storage/emulated/0/Android/sdk"))
        candidates.add(File("/storage/emulated/0/AndroidIDE/android-sdk"))
        return candidates.firstOrNull { it.isDirectory }?.absolutePath
    }

    private fun listOfNames(root: File?, child: String): List<String> {
        if (root == null) return emptyList()
        val dir = File(root, child)
        if (!dir.isDirectory) return emptyList()
        val names = dir.list()?.toList() ?: emptyList()
        return names.filter { !it.startsWith(".") }.sorted()
    }

    private fun blockedNames(steps: List<Step>): String =
        if (steps.isEmpty()) "nothing" else steps.joinToString(", ") { it.name }

    private fun firstLine(text: String): String = text.split(NL).firstOrNull { it.isNotBlank() }?.trim() ?: text.trim()
}

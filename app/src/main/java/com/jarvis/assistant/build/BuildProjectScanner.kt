package com.jarvis.assistant.build

/**
 * Validates a user-selected Android project before any build is attempted.
 * Pure text analysis over imported project files: no filesystem access happens here,
 * so the scanner is unit-testable and never modifies the user's sources.
 */
object BuildProjectScanner {

    private val Q: String = 34.toChar().toString()
    private const val NL = "\n"

    data class ProjectFile(val relativePath: String, val content: String)

    data class Issue(val severity: String, val message: String, val fix: String)

    data class Variant(val name: String, val buildType: String, val debuggable: Boolean)

    data class Report(
        val rootPath: String,
        val projectName: String,
        val gradleFiles: List<String>,
        val modules: List<String>,
        val wrapperVersion: String?,
        val wrapperJarPresent: Boolean,
        val gradlewPresent: Boolean,
        val agpVersion: String?,
        val kotlinVersion: String?,
        val compileSdk: Int?,
        val minSdk: Int?,
        val targetSdk: Int?,
        val applicationId: String?,
        val namespacePresent: Boolean,
        val variants: List<Variant>,
        val kotlinFiles: Int,
        val javaFiles: Int,
        val manifestPresent: Boolean,
        val remoteScripts: List<String>,
        val issues: List<Issue>
    ) {
        val blockers: List<Issue> get() = issues.filter { it.severity == "BLOCKER" }
        val warnings: List<Issue> get() = issues.filter { it.severity == "WARNING" }
        val buildable: Boolean get() = blockers.isEmpty()

        fun lines(): List<String> {
            val out = ArrayList<String>()
            out.add("project: " + projectName + " (" + rootPath + ")")
            out.add("modules: " + (if (modules.isEmpty()) "none detected" else modules.joinToString(", ")))
            out.add("gradle wrapper: " + (wrapperVersion ?: "unknown") + " | gradlew: " + gradlewPresent + " | wrapper jar: " + wrapperJarPresent)
            out.add("android plugin: " + (agpVersion ?: "unknown") + " | kotlin: " + (kotlinVersion ?: "unknown"))
            out.add("sdk levels: compile " + (compileSdk ?: 0) + ", min " + (minSdk ?: 0) + ", target " + (targetSdk ?: 0))
            out.add("application id: " + (applicationId ?: "not declared"))
            out.add("sources: " + kotlinFiles + " kotlin, " + javaFiles + " java")
            out.add("variants: " + variants.joinToString(", ") { it.name })
            issues.forEach { out.add("[" + it.severity + "] " + it.message + NL + "  fix: " + it.fix) }
            return out
        }
    }

    fun scan(rootPath: String, files: List<ProjectFile>): Report {
        val paths = files.map { it.relativePath }
        val byPath = files.associateBy { it.relativePath }
        val issues = ArrayList<Issue>()

        fun contentOf(path: String?): String = if (path == null) "" else (byPath[path]?.content ?: "")
        fun findByName(name: String): String? = paths.firstOrNull { it == name || it.endsWith("/" + name) }

        val settingsPath = findByName("settings.gradle.kts") ?: findByName("settings.gradle")
        val wrapperPropsPath = findByName("gradle/wrapper/gradle-wrapper.properties")
        val wrapperJarPresent = paths.any { it.endsWith("gradle/wrapper/gradle-wrapper.jar") }
        val gradlewPresent = paths.any { it == "gradlew" || it.endsWith("/gradlew") }
        val manifestPath = paths.firstOrNull { it.endsWith("src/main/AndroidManifest.xml") }
        val moduleBuilds = paths.filter { it.contains("/") && (it.endsWith("build.gradle.kts") || it.endsWith("build.gradle")) }.sorted()
        val rootBuild = paths.filter { !it.contains("/") && (it.endsWith("build.gradle.kts") || it.endsWith("build.gradle")) }
        val gradleFiles = (rootBuild + moduleBuilds).sorted()

        if (settingsPath == null) {
            issues.add(Issue("BLOCKER", "No settings.gradle found, so this folder is not an Android project root.", "Select the folder that contains settings.gradle and the app module."))
        }
        if (moduleBuilds.isEmpty()) {
            issues.add(Issue("BLOCKER", "No module build file found (for example app/build.gradle.kts).", "Re-import the project: the module build files are missing from the copy."))
        }
        if (manifestPath == null) {
            issues.add(Issue("BLOCKER", "No src/main/AndroidManifest.xml found.", "Re-import the project: the app module manifest is missing from the copy."))
        }
        if (!gradlewPresent || !wrapperJarPresent) {
            issues.add(Issue("BLOCKER", "The Gradle wrapper is incomplete: gradlew and gradle/wrapper/gradle-wrapper.jar must both be present.", "Restore the wrapper files in the project, or build through an environment that provides its own Gradle."))
        }

        val moduleText = moduleBuilds.joinToString(NL) { contentOf(it) }
        val allText = gradleFiles.joinToString(NL) { contentOf(it) }

        val wrapperVersion = Regex("gradle-([0-9][0-9.]*)-(bin|all)[.]zip").find(contentOf(wrapperPropsPath))?.groupValues?.get(1)
        val agpVersion =
            Regex("com[.]android[.]tools[.]build:gradle:([0-9][0-9.]*)").find(allText)?.groupValues?.get(1)
                ?: Regex("id[(]" + Q + "com[.]android[.](application|library)" + Q + "[)] version " + Q + "([0-9][0-9.]*)" + Q).find(moduleText)?.groupValues?.get(2)
        val kotlinVersion =
            Regex("id[(]" + Q + "org[.]jetbrains[.]kotlin[.](android|jvm)" + Q + "[)] version " + Q + "([0-9][0-9.]*)" + Q).find(moduleText)?.groupValues?.get(2)
                ?: Regex("kotlin_version[ ]*=[ ]*" + Q + "([0-9][0-9.]*)" + Q).find(allText)?.groupValues?.get(1)
        val compileSdk = intOf(moduleText, "compileSdk", "compileSdkVersion")
        val minSdk = intOf(moduleText, "minSdk", "minSdkVersion")
        val targetSdk = intOf(moduleText, "targetSdk", "targetSdkVersion")
        val applicationId = Regex("applicationId[ ]*=[ ]*" + Q + "([^" + Q + "]+)" + Q).find(moduleText)?.groupValues?.get(1)
        val namespacePresent = Regex("namespace[ ]*=[ ]*" + Q).containsMatchIn(moduleText)

        val flavorRegex = Regex("productFlavors[ ]*[{][^}]*")
        val flavors = flavorRegex.findAll(moduleText).flatMap { block ->
            Regex("create[(]" + Q + "([A-Za-z0-9_]+)" + Q + "[)]").findAll(block.value).map { it.groupValues[1] }
        }.toList()
        val variants = ArrayList<Variant>()
        variants.add(Variant("debug", "debug", true))
        variants.add(Variant("release", "release", false))
        flavors.forEach { flavor ->
            variants.add(Variant(flavor + "Debug", "debug", true))
            variants.add(Variant(flavor + "Release", "release", false))
        }

        val remoteScripts = Regex("apply[ ]+from[ ]*[:=]?[ ]*" + Q + "(https?://[^" + Q + "]+)" + Q).findAll(allText).map { it.groupValues[1] }.toList()
        if (remoteScripts.isNotEmpty()) {
            issues.add(Issue("WARNING", "The project loads " + remoteScripts.size + " remote Gradle script(s) over the network.", "Treat remote scripts as untrusted: review them before building, because they run with your app's permissions."))
        }

        if (agpVersion != null && wrapperVersion != null) {
            val agpMajor = agpVersion.substringBefore(".")
            val wrapperMajor = wrapperVersion.substringBefore(".")
            if (agpMajor == "7" && wrapperMajor == "8") {
                issues.add(Issue("BLOCKER", "Android plugin " + agpVersion + " cannot run on Gradle " + wrapperVersion + ".", "Set the wrapper to Gradle 7.5 or 7.6.3, or upgrade the Android plugin to 8.x first."))
            }
            if (agpMajor == "8" && wrapperMajor == "7") {
                issues.add(Issue("BLOCKER", "Android plugin " + agpVersion + " needs Gradle 8.x but the wrapper pins " + wrapperVersion + ".", "Update gradle-wrapper.properties to a Gradle 8.x distribution."))
            }
        }
        if (agpVersion != null && agpVersion.startsWith("8") && !namespacePresent) {
            issues.add(Issue("WARNING", "The Android plugin 8.x requires a namespace in the module build file.", "Add namespace = " + Q + applicationId.orEmpty().ifEmpty { "your.package.name" } + Q + " to the android block."))
        }
        if (compileSdk == null) {
            issues.add(Issue("WARNING", "compileSdk is not declared in the module build file.", "Declare compileSdk (34 for this project family) in the android block."))
        }
        if (kotlinFilesOf(paths) == 0 && javaFilesOf(paths) == 0) {
            issues.add(Issue("WARNING", "No Kotlin or Java sources found in the imported copy.", "Re-import the project including the src folders."))
        }
        val gradleProps = findByName("gradle.properties")
        if (gradleProps == null) {
            issues.add(Issue("INFO", "No gradle.properties found.", "Add org.gradle.jvmargs=-Xmx2048m on a phone to keep builds inside available memory."))
        }
        val localProps = findByName("local.properties")
        if (localProps == null) {
            issues.add(Issue("INFO", "No local.properties found, so sdk.dir is not pinned.", "The build environment manager resolves the SDK path instead; pin sdk.dir only if you keep an SDK inside the project."))
        }

        return Report(
            rootPath = rootPath,
            projectName = rootProjectName(contentOf(settingsPath), rootPath),
            gradleFiles = gradleFiles,
            modules = moduleBuilds.map { it.substringBefore("/build.gradle") },
            wrapperVersion = wrapperVersion,
            wrapperJarPresent = wrapperJarPresent,
            gradlewPresent = gradlewPresent,
            agpVersion = agpVersion,
            kotlinVersion = kotlinVersion,
            compileSdk = compileSdk,
            minSdk = minSdk,
            targetSdk = targetSdk,
            applicationId = applicationId,
            namespacePresent = namespacePresent,
            variants = variants,
            kotlinFiles = kotlinFilesOf(paths),
            javaFiles = javaFilesOf(paths),
            manifestPresent = manifestPath != null,
            remoteScripts = remoteScripts,
            issues = issues
        )
    }

    fun kotlinFilesOf(paths: List<String>): Int = paths.count { it.endsWith(".kt") && it.contains("/src/") }

    fun javaFilesOf(paths: List<String>): Int = paths.count { it.endsWith(".java") && it.contains("/src/") }

    fun rootProjectName(settingsContent: String, rootPath: String): String {
        val declared = Regex("rootProject[.]name[ ]*=[ ]*" + Q + "([^" + Q + "]+)" + Q).find(settingsContent)?.groupValues?.get(1)
        if (!declared.isNullOrBlank()) return declared
        val trimmed = rootPath.trimEnd('/')
        val last = trimmed.substringAfterLast('/')
        return if (last.isBlank()) trimmed else last
    }

    private fun intOf(text: String, assignmentName: String, callName: String): Int? {
        Regex(assignmentName + "[ ]*=[ ]*([0-9]+)").find(text)?.let { return it.groupValues[1].toIntOrNull() }
        Regex(callName + "[( ]([0-9]+)[)]?").find(text)?.let { return it.groupValues[1].toIntOrNull() }
        return null
    }
}

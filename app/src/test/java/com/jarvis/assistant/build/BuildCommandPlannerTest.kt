package com.jarvis.assistant.build

import org.junit.Assert.*
import org.junit.Test

class BuildCommandPlannerTest {

    private fun project(): BuildProjectScanner.Report = BuildProjectScanner.scan(
        "/tmp/jarvis",
        listOf(
            BuildProjectScanner.ProjectFile("settings.gradle.kts", "rootProject.name = \"Jarvis\""),
            BuildProjectScanner.ProjectFile("app/build.gradle.kts", "android { compileSdk = 34\n  namespace = \"a.b\" }"),
            BuildProjectScanner.ProjectFile("app/src/main/AndroidManifest.xml", "<manifest/>"),
            BuildProjectScanner.ProjectFile("gradlew", ""),
            BuildProjectScanner.ProjectFile("gradle/wrapper/gradle-wrapper.jar", ""),
            BuildProjectScanner.ProjectFile("gradle/wrapper/gradle-wrapper.properties", "distributionUrl=gradle-8.9-bin.zip")
        )
    )

    private fun environment(ready: Boolean): BuildEnvironmentManager.Report = BuildEnvironmentManager.evaluate(
        BuildEnvironmentManager.Probe(
            shellAvailable = true,
            shellProbeOutput = "jarvis-probe",
            javaVersionOutput = if (ready) "openjdk version 17.0.9" else null,
            gradleVersionOutput = if (ready) "Gradle 8.9" else null,
            sdkRoot = if (ready) "/sdk" else null,
            sdkPlatforms = if (ready) listOf("android-34") else emptyList(),
            buildTools = if (ready) listOf("34.0.0") else emptyList(),
            cmdlineTools = if (ready) listOf("latest") else emptyList(),
            platformTools = ready,
            freeBytes = 8L * 1024L * 1024L * 1024L,
            gradleCachePresent = false,
            storageExecAllowed = false,
            termuxInstalled = true,
            termuxRunCommandAvailable = true,
            canInstallPackages = true
        )
    )

    @Test fun debugPlanUsesTheWrapperAndPlainConsole() {
        val plan = BuildCommandPlanner.plan("assembleDebug", "/tmp/jarvis", project(), environment(true), false)
        assertFalse(plan.blocked)
        assertEquals(1, plan.steps.size)
        assertTrue(plan.steps[0].commandLine.contains("sh gradlew assembleDebug"))
        assertTrue(plan.steps[0].commandLine.contains("--no-daemon"))
        assertTrue(plan.steps[0].commandLine.contains("--console=plain"))
        assertEquals("app/build/outputs/apk/debug/app-debug.apk", plan.expectedArtifact)
        assertFalse(plan.requiresApproval)
    }

    @Test fun missingJdkBlocksTheBuild() {
        val plan = BuildCommandPlanner.plan("assembleDebug", "/tmp/jarvis", project(), environment(false), false)
        assertTrue(plan.blocked)
        assertTrue(plan.blockers.any { it.contains("JDK") })
        assertTrue(plan.steps.isEmpty())
    }

    @Test fun releaseWithoutSigningNeedsApprovalAndIsUnsigned() {
        val plan = BuildCommandPlanner.plan("assembleRelease", "/tmp/jarvis", project(), environment(true), false)
        assertTrue(plan.requiresApproval)
        assertTrue(plan.warnings.any { it.contains("unsigned") })
        assertEquals("app/build/outputs/apk/release/app-release-unsigned.apk", plan.expectedArtifact)
    }

    @Test fun unsupportedTaskIsBlocked() {
        val plan = BuildCommandPlanner.plan("publish", "/tmp/jarvis", project(), environment(true), false)
        assertTrue(plan.blocked)
        assertTrue(plan.blockers.any { it.contains("Only") })
    }
}

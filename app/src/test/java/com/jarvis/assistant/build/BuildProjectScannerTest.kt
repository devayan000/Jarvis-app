package com.jarvis.assistant.build

import org.junit.Assert.*
import org.junit.Test

class BuildProjectScannerTest {

    private fun project(withWrapper: Boolean = true, agp: String = "8.5.0", gradleVersion: String = "8.9"): ArrayList<BuildProjectScanner.ProjectFile> {
        val files = ArrayArrayList<BuildProjectScanner.ProjectFile>()
        files.add(BuildProjectScanner.ProjectFile("settings.gradle.kts", "rootProject.name = \"Jarvis\"\ninclude(\":app\")"))
        files.add(
            BuildProjectScanner.ProjectFile(
                "app/build.gradle.kts",
                "plugins {\n  id(\"com.android.application\") version \"$agp\"\n  id(\"org.jetbrains.kotlin.android\") version \"1.9.24\"\n}\n" +
                    "android {\n  namespace = \"com.jarvis.assistant\"\n  compileSdk = 34\n  defaultConfig { minSdk = 26; targetSdk = 34; applicationId = \"com.jarvis.assistant\" }\n}"
            )
        )
        files.add(BuildProjectScanner.ProjectFile("app/src/main/AndroidManifest.xml", "<manifest package=\"com.jarvis.assistant\"/>"))
        files.add(BuildProjectScanner.ProjectFile("app/src/main/java/com/jarvis/assistant/MainActivity.kt", "class MainActivity"))
        if (withWrapper) {
            files.add(BuildProjectScanner.ProjectFile("gradlew", "#!/bin/sh"))
            files.add(BuildProjectScanner.ProjectFile("gradle/wrapper/gradle-wrapper.jar", ""))
            files.add(BuildProjectScanner.ProjectFile("gradle/wrapper/gradle-wrapper.properties", "distributionUrl=gradle-$gradleVersion-bin.zip"))
        }
        return files
    }

    @Test fun validProjectIsBuildable() {
        val report = BuildProjectScanner.scan("/tmp/jarvis", project())
        assertTrue(report.buildable)
        assertEquals("Jarvis", report.projectName)
        assertEquals(listOf("app"), report.modules)
        assertEquals("8.9", report.wrapperVersion)
        assertEquals("8.5.0", report.agpVersion)
        assertEquals(34, report.compileSdk)
        assertEquals(26, report.minSdk)
        assertEquals("com.jarvis.assistant", report.applicationId)
        assertEquals(1, report.kotlinFiles)
    }

    @Test fun missingWrapperIsABlocker() {
        val report = BuildProjectScanner.scan("/tmp/jarvis", project(withWrapper = false))
        assertFalse(report.buildable)
        assertTrue(report.blockers.any { it.message.contains("wrapper") })
    }

    @Test fun agpSevenOnGradleEightIsABlocker() {
        val report = BuildProjectScanner.scan("/tmp/jarvis", project(agp = "7.4.2", gradleVersion = "8.9"))
        assertFalse(report.buildable)
        assertTrue(report.blockers.any { it.message.contains("cannot run on Gradle") })
    }

    @Test fun remoteScriptsAreReported() {
        val files = project()
        files.add(BuildProjectScanner.ProjectFile("build.gradle.kts", "apply from: \"https://example.com/extra.gradle\""))
        val report = BuildProjectScanner.scan("/tmp/jarvis", files)
        assertEquals(1, report.remoteScripts.size)
        assertTrue(report.issues.any { it.message.contains("remote") })
    }

    @Test fun variantsCoverDebugAndRelease() {
        val report = BuildProjectScanner.scan("/tmp/jarvis", project())
        assertTrue(report.variants.any { it.name == "debug" && it.debuggable })
        assertTrue(report.variants.any { it.name == "release" && !it.debuggable })
    }
}

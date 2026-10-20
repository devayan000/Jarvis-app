package com.jarvis.assistant.build

import org.junit.Assert.*
import org.junit.Test

class BuildLogParserTest {

    @Test fun kotlinErrorsCarryKindFileAndFix() {
        val snapshot = BuildLogParser.parse("e: file:///tmp/app/src/main/java/Foo.kt:12:34 Unresolved reference: userName")
        assertEquals(1, snapshot.compileErrors)
        val issue = snapshot.issues.first()
        assertEquals("ERROR", issue.severity)
        assertEquals("unresolved_reference", issue.kind)
        assertEquals("Foo.kt", issue.file)
        assertEquals(12, issue.line)
        assertEquals(34, issue.column)
        assertNotNull(issue.fix)
    }

    @Test fun failedTaskAndOutcomeAreRead() {
        val snapshot = BuildLogParser.parse("> Task :app:compileDebugKotlin\n> Task :app:compileDebugKotlin FAILED\nBUILD FAILED in 3s")
        assertEquals("FAILED", snapshot.outcome)
        assertEquals(":app:compileDebugKotlin", snapshot.failedTask)
        assertTrue(snapshot.tasksRun.contains(":app:compileDebugKotlin"))
    }

    @Test fun successfulBuildIsReported() {
        val snapshot = BuildLogParser.parse("> Task :app:assembleDebug\nBUILD SUCCESSFUL in 1m 2s")
        assertEquals("SUCCESS", snapshot.outcome)
        assertFalse(snapshot.hasErrors)
    }

    @Test fun missingSdkIsDiagnosedWithAdvice() {
        val snapshot = BuildLogParser.parse("FAILURE: Build failed with an exception.\n* What went wrong:\nSDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable.")
        val issue = snapshot.issues.firstOrNull { it.kind == "sdk_missing" }
        assertNotNull(issue)
        assertNotNull(issue!!.fix)
    }

    @Test fun commonFailuresAreClassified() {
        assertEquals("dependency", BuildLogParser.kindOf("Could not resolve all dependencies for configuration ':app:debugCompileClasspath'."))
        assertEquals("dependency", BuildLogParser.kindOf("Could not GET 'https://dl.google.com/dl/android/maven2/x.pom'."))
        assertEquals("memory", BuildLogParser.kindOf("java.lang.OutOfMemoryError: Java heap space"))
        assertEquals("jdk_mismatch", BuildLogParser.kindOf("Unsupported class file major version 61"))
        assertEquals("wrapper", BuildLogParser.kindOf("sh: gradlew: Permission denied"))
    }

    @Test fun accumulatorTracksLiveProgress() {
        val accumulator = BuildLogParser.Accumulator()
        accumulator.feed("> Task :app:preBuild")
        accumulator.feed("> Task :app:compileDebugKotlin")
        accumulator.feed("e: file:///tmp/Foo.kt:3:1 Type mismatch: inferred type is String but Int was expected")
        val snapshot = accumulator.snapshot()
        assertEquals(1, snapshot.compileErrors)
        assertEquals("RUNNING", snapshot.outcome)
        assertEquals(":app:compileDebugKotlin", snapshot.currentTask)
        assertTrue(accumulator.tailText().contains("Type mismatch"))
    }
}

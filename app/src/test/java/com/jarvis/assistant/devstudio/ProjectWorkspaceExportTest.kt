package com.jarvis.assistant.devstudio

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [28])
class ProjectWorkspaceExportTest {
    @Test fun generatedReactSourcesArePreservedInTheExportZip() {
        val workspace = ProjectWorkspace(ApplicationProvider.getApplicationContext<Application>())
        val name = "export-regression"
        workspace.projectDir(name).deleteRecursively()
        val result = workspace.writeFiles(name, listOf(
            ProjectFile("package.json", "{\"name\":\"export-regression\"}"),
            ProjectFile("src/App.jsx", "export const greeting = 'Hello';"),
            ProjectFile("../escaped.txt", "blocked"),
            ProjectFile("/absolute.txt", "blocked")
        ), emptyList())
        assertEquals(2, result.first.size)
        assertEquals(2, result.second.size)
        val zip = workspace.buildZip(name)
        try {
            assertTrue(zip.length() > 0)
            assertEquals(setOf("package.json", "src/App.jsx"), workspace.zipEntryNames(zip).toSet())
            assertEquals("export const greeting = 'Hello';", workspace.readFile(name, "src/App.jsx"))
        } finally { zip.delete(); workspace.projectDir(name).deleteRecursively() }
    }
}

package com.jarvis.assistant.devstudio

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test

class DevStudioManifestTest {
    @Test fun allDeveloperScreensAndJobServicesAreRegistered() {
        val file = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml"))
            .first { it.isFile }
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val expected = mapOf(
            "activity" to listOf(".ui.devstudio.DevStudioActivity", ".ui.devstudio.GitHubConnectActivity", ".ui.devstudio.VercelConnectActivity", ".ui.devstudio.ProjectStudioActivity", ".ui.devstudio.BrowserAutomationActivity"),
            "service" to listOf(".devstudio.ProjectJobService", ".terminal.TerminalTaskService")
        )
        expected.forEach { (tag, names) ->
            val nodes = document.getElementsByTagName(tag)
            names.forEach { name ->
                val matches = (0 until nodes.length).map { nodes.item(it).attributes }
                    .filter { it.getNamedItem("android:name")?.nodeValue == name }
                assertEquals(name + " must be declared once", 1, matches.size)
                assertEquals(name + " must be private", "false", matches.single().getNamedItem("android:exported").nodeValue)
            }
        }
    }
}

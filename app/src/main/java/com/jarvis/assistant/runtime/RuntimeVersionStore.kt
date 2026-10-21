package com.jarvis.assistant.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Durable pointer journal. Payload directories are immutable and never overwritten. */
class RuntimeVersionStore(val root: File) {
    init { require(root.mkdirs() || root.isDirectory) }
    val versions = File(root, "versions").apply { mkdirs() }
    private val pointer = File(root, "state.json")
    fun state(): JSONObject = if (pointer.isFile) JSONObject(pointer.readText()) else JSONObject().put("active", "").put("previous", "").put("highest", "0").put("pending", false).put("history", JSONArray())
    fun active(): String { val s = state(); return if (s.optBoolean("pending")) s.optString("previous") else s.optString("active") }
    fun directory(version: String): File { require(RuntimeProtocol.versionPattern.matches(version)); return File(versions, version) }
    private fun write(s: JSONObject) {
        val tmp = File(root, "state.next")
        FileOutputStream(tmp).use { it.write(s.toString().toByteArray(Charsets.UTF_8)); it.fd.sync() }
        Files.move(tmp.toPath(), pointer.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
    fun recoverPending() {
        val s = state()
        if (s.optBoolean("pending")) { s.put("active", s.optString("previous")).put("previous", "").put("pending", false); record(s, "Interrupted activation rolled back"); write(s) }
    }
    fun rollbackInvalidActive(valid: (File) -> Boolean) {
        val s = state(); val active = s.optString("active")
        if (active.isBlank() || valid(directory(active))) return
        val previous = s.optString("previous")
        val restore = if (previous.isNotBlank() && valid(directory(previous))) previous else ""
        s.put("active", restore).put("previous", "").put("pending", false)
        record(s, "Invalid active runtime rolled back"); write(s)
    }
    fun activate(version: String, validate: () -> Unit, healthCheck: () -> Unit) {
        recoverPending()
        val before = state()
        require(FeatureCodec.compareVersions(version, before.optString("highest", "0")) > 0) { "Replay or runtime downgrade rejected" }
        require(directory(version).isDirectory)
        validate()
        val next = JSONObject(before.toString()).put("previous", before.optString("active")).put("active", version).put("pending", true)
        write(next)
        try {
            healthCheck()
            next.put("pending", false).put("highest", version); record(next, "Installed " + version); write(next)
        } catch (e: Throwable) {
            record(before, "Rolled back " + version); write(before); throw e
        }
        val keep = setOf(next.optString("active"), next.optString("previous"))
        versions.listFiles()?.filter { it.name !in keep }?.forEach { it.deleteRecursively() }
    }
    private fun record(s: JSONObject, message: String) {
        val old = s.optJSONArray("history") ?: JSONArray(); val items = (0 until old.length()).map { old.getJSONObject(it) }.takeLast(19)
        s.put("history", JSONArray(items).put(JSONObject().put("time", System.currentTimeMillis()).put("message", message)))
    }
}

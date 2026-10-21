package com.jarvis.assistant.runtime

import android.content.Context
import com.jarvis.assistant.plugins.PluginCodec
import com.jarvis.assistant.plugins.PluginManifest
import org.json.JSONArray
import java.io.File

object RuntimeModuleRegistry {
    fun store(context: Context) = RuntimeVersionStore(File(context.filesDir, "signed_runtime_v2"))
    fun version(context: Context): String = store(context).active().ifBlank { "Built-in runtime" }
    private fun modules(context: Context): List<Pair<RuntimeModule, File>> {
        val s = store(context)
        val active = s.active()
        if (active.isBlank()) return emptyList()
        return runCatching {
            val dir = s.directory(active)
            val manifest = UpdateManifestRepository(context).verify(File(dir, "manifest.json").readText())
            manifest.modules.map { m ->
                val f = File(dir, m.id + ".json")
                RuntimeModuleValidator.validate(f, m)
                m to f
            }
        }.getOrElse { emptyList() }
    }
    fun commands(context: Context): List<PluginManifest> = modules(context).filter { it.first.type == "commands" }.map { PluginCodec.parse(it.second.readText()) }
    /** Bounded, signed behavior profiles are data, never commands or security policy. */
    fun promptProfile(context: Context): String = modules(context)
        .filter { it.first.type == "prompt_pack" }
        .flatMap { (_, file) ->
            val a = JSONArray(file.readText())
            (0 until a.length()).map { a.getJSONObject(it).getString("content") }
        }
        .joinToString("\n\n")
        .take(16000)
}

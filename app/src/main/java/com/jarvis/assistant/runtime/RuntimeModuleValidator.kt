package com.jarvis.assistant.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

object RuntimeModuleValidator {
    fun digest(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val b = ByteArray(16384); var n = input.read(b); while (n >= 0) { if (n > 0) md.update(b, 0, n); n = input.read(b) } }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    fun validate(file: File, module: RuntimeModule) {
        require(file.isFile && file.length() == module.size) { "Payload size mismatch" }
        require(digest(file) == module.sha256) { "Payload checksum mismatch" }
        validateJson(file.readText(Charsets.UTF_8), module)
    }
    fun validateJson(text: String, module: RuntimeModule) {
        require(text.toByteArray(Charsets.UTF_8).size <= RuntimeProtocol.MAX_MODULE_BYTES)
        RuntimeProtocol.validateJsonDepth(text)
        if (module.type == "commands") {
            val p = JSONObject(text)
            RuntimeProtocol.requireKeys(p, setOf("id", "name", "version", "description", "author", "commands"))
            require(p.getString("id") == module.id)
            RuntimeProtocol.string(p, "name", 120); RuntimeProtocol.string(p, "description", 1000); RuntimeProtocol.string(p, "author", 120)
            require(RuntimeProtocol.integer(p, "version") in 1..999)
            val commands = p.getJSONArray("commands"); require(commands.length() in 1..32)
            for (i in 0 until commands.length()) {
                val c = commands.getJSONObject(i)
                RuntimeProtocol.requireKeys(c, setOf("pattern", "isRegex", "reply", "action"))
                RuntimeProtocol.string(c, "pattern", 120); RuntimeProtocol.string(c, "reply", 2000)
                require(c.get("isRegex") == false) { "Remote regular expressions are not allowed" }
                val a = c.getJSONObject("action"); RuntimeProtocol.requireKeys(a, setOf("type", "value"))
                require(a.getString("type") == "speak" && a.getString("value").isEmpty()) { "Unauthorized workflow action; only explicit speak is permitted" }
            }
        } else if (module.type == "prompt_pack") {
            val prompts = JSONArray(text); require(prompts.length() in 1..32)
            for (i in 0 until prompts.length()) {
                val p = prompts.getJSONObject(i)
                RuntimeProtocol.requireKeys(p, setOf("name", "content", "tags", "task_type", "provider"))
                RuntimeProtocol.string(p, "name", 120); RuntimeProtocol.string(p, "content", 12000)
                RuntimeProtocol.string(p, "task_type", 120); RuntimeProtocol.string(p, "provider", 120)
                val tags = p.getJSONArray("tags"); require(tags.length() <= 12)
                for (j in 0 until tags.length()) require(tags.getString(j).length in 1..40)
            }
        } else error("Unsupported executable runtime payload")
    }
}

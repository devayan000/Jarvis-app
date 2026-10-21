package com.jarvis.assistant.runtime

import org.json.JSONObject

/** Schema 2: signed, canonical JSON; only inert JSON modules, no downloaded code. */
data class RuntimeModule(val id: String, val type: String, val url: String, val size: Long, val sha256: String, val dependencies: List<String>)
data class VerifiedRuntimeManifest internal constructor(
    val version: String, val title: String, val notes: String, val updateType: String,
    val required: Boolean, val modules: List<RuntimeModule>, val envelope: String,
    val minimumAppVersion: String, val publishedAt: Long
) { val size: Long get() = modules.sumOf { it.size } }

object RuntimeProtocol {
    const val MAX_MODULE_BYTES = 1024L * 1024
    const val MAX_TOTAL_BYTES = 8L * 1024 * 1024
    const val DQUOTE = '\u0022'
    const val BSLASH = '\u005C'
    val versionPattern = Regex("[0-9]{1,6}([.][0-9]{1,6}){0,3}")
    val idPattern = Regex("[a-z][a-z0-9-]{1,31}")
    fun requireKeys(o: JSONObject, keys: Set<String>) {
        require(o.keys().asSequence().toSet() == keys) { "Unknown or missing fields" }
    }
    fun string(o: JSONObject, key: String, max: Int): String {
        val v = o.get(key)
        require(v is String && v.isNotBlank() && v.length <= max) { "Invalid " + key }
        return v
    }
    fun integer(o: JSONObject, key: String): Long {
        val v = o.get(key)
        require(v is Int || v is Long) { "Integer required: " + key }
        return (v as Number).toLong()
    }
    fun validateJsonDepth(text: String) {
        var depth = 0
        var quoted = false
        var escaped = false
        for (c in text) {
            if (quoted) {
                if (escaped) escaped = false else if (c == BSLASH) escaped = true else if (c == DQUOTE) quoted = false
            } else when (c) {
                DQUOTE -> quoted = true
                '{', '[' -> {
                    depth++
                    require(depth <= 12) { "JSON nesting limit" }
                }
                '}', ']' -> {
                    depth--
                    require(depth >= 0) { "Malformed JSON" }
                }
            }
        }
        require(!quoted && depth == 0) { "Malformed JSON" }
    }
    /** Canonical subset: sorted ASCII keys, integral numbers, UTF-8 strings, no whitespace. */
    fun canonical(v: Any?, depth: Int = 0): String {
        require(depth <= 12) { "JSON nesting limit" }
        return when (v) {
            null, JSONObject.NULL -> "null"
            is JSONObject -> v.keys().asSequence().toList().sorted().joinToString(",", "{", "}") { k ->
                require(Regex("[a-z_][a-z0-9_]*").matches(k))
                quote(k) + ":" + canonical(v.get(k), depth + 1)
            }
            is org.json.JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canonical(v.get(it), depth + 1) }
            is String -> quote(v)
            is Int, is Long, is Boolean -> v.toString()
            else -> error("Unsupported canonical JSON value")
        }
    }
    private fun quote(s: String): String {
        val out = StringBuilder(s.length + 2)
        out.append(DQUOTE)
        for (c in s) {
            when (c) {
                DQUOTE -> out.append(BSLASH).append(DQUOTE)
                BSLASH -> out.append(BSLASH).append(BSLASH)
                else -> if (c.code < 32) out.append(BSLASH).append('u').append(c.code.toString(16).padStart(4, '0')) else out.append(c)
            }
        }
        out.append(DQUOTE)
        return out.toString()
    }
}

package com.jarvis.assistant.runtime

import org.json.JSONObject
import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import java.util.Base64

object RuntimeUpdateVerifier {
    fun verify(envelope: String, publicKey: String, keyId: String, appVersion: String,
               sdk: Int, now: Instant = Instant.now()): VerifiedRuntimeManifest {
        require(envelope.toByteArray(Charsets.UTF_8).size <= 131072) { "Manifest too large" }
        require(publicKey.isNotBlank() && keyId.isNotBlank()) { "Trusted runtime signing key not configured" }
        RuntimeProtocol.validateJsonDepth(envelope)
        val e = JSONObject(envelope)
        RuntimeProtocol.requireKeys(e, setOf("signed_payload", "signing_key_id", "signature"))
        require(e.getString("signing_key_id") == keyId) { "Untrusted signing key" }
        val bytes = Base64.getDecoder().decode(e.getString("signed_payload"))
        require(bytes.size <= 65536) { "Signed metadata too large" }
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKey))) as RSAPublicKey
        require(key.modulus.bitLength() >= 2048) { "Signing key too weak" }
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(key); verifier.update(bytes)
        require(verifier.verify(Base64.getDecoder().decode(e.getString("signature")))) { "Invalid manifest signature" }
        val signedText = String(bytes, Charsets.UTF_8)
        RuntimeProtocol.validateJsonDepth(signedText)
        val p = JSONObject(signedText)
        require(RuntimeProtocol.canonical(p).toByteArray(Charsets.UTF_8).contentEquals(bytes)) { "Noncanonical manifest" }
        RuntimeProtocol.requireKeys(p, setOf("schema_version", "runtime_version", "minimum_supported_app_version", "release_title", "release_notes", "published_at", "expires_at", "update_type", "required_security_update", "compatibility", "modules", "signing_key_id"))
        require(RuntimeProtocol.integer(p, "schema_version") == 2L) { "Unsupported schema version" }
        require(p.getString("signing_key_id") == keyId) { "Signing key mismatch" }
        val version = RuntimeProtocol.string(p, "runtime_version", 28)
        val minimum = RuntimeProtocol.string(p, "minimum_supported_app_version", 28)
        require(RuntimeProtocol.versionPattern.matches(version) && RuntimeProtocol.versionPattern.matches(minimum))
        require(FeatureCodec.compareVersions(appVersion, minimum) >= 0) { "Requires an APK update first" }
        val published = Instant.parse(p.getString("published_at")); val expires = Instant.parse(p.getString("expires_at"))
        require(!published.isAfter(now.plusSeconds(300)) && expires.isAfter(now) && expires.isAfter(published)) { "Expired or future-dated manifest" }
        require(expires.epochSecond - published.epochSecond <= 2592000) { "Manifest validity exceeds 30 days" }
        val compatibility = p.getJSONObject("compatibility")
        RuntimeProtocol.requireKeys(compatibility, setOf("application_id", "min_sdk", "max_sdk", "engine_version"))
        require(compatibility.getString("application_id") == "com.jarvis.assistant") { "Wrong application" }
        require(RuntimeProtocol.integer(compatibility, "engine_version") == 1L) { "Unsupported runtime engine" }
        require(sdk.toLong() in RuntimeProtocol.integer(compatibility, "min_sdk")..RuntimeProtocol.integer(compatibility, "max_sdk")) { "Unsupported Android version" }
        val type = p.getString("update_type"); require(type in setOf("runtime", "apk")) { "Unknown update classification" }
        val list = p.getJSONArray("modules"); require(list.length() in 1..8)
        val modules = (0 until list.length()).map { i ->
            val m = list.getJSONObject(i)
            RuntimeProtocol.requireKeys(m, setOf("id", "type", "url", "size_bytes", "sha256", "dependencies"))
            val id = RuntimeProtocol.string(m, "id", 32); require(RuntimeProtocol.idPattern.matches(id))
            val moduleType = m.getString("type")
            require(if (type == "runtime") moduleType in setOf("commands", "prompt_pack") else moduleType == "apk") { "Native code requires an APK update" }
            val size = RuntimeProtocol.integer(m, "size_bytes")
            require(size in 1..(if (type == "apk") 300L * 1024 * 1024 else RuntimeProtocol.MAX_MODULE_BYTES))
            val digest = m.getString("sha256"); require(Regex("[a-f0-9]{64}").matches(digest))
            val deps = m.getJSONArray("dependencies"); require(deps.length() <= 8)
            RuntimeModule(id, moduleType, RuntimeProtocol.string(m, "url", 2048), size, digest, (0 until deps.length()).map { deps.getString(it) })
        }
        require(modules.map { it.id }.distinct().size == modules.size) { "Duplicate module IDs" }
        require(modules.all { m -> m.dependencies.distinct().size == m.dependencies.size && m.dependencies.all { d -> d != m.id && modules.any { it.id == d } } }) { "Invalid dependencies" }
        fun visit(id: String, path: Set<String>) { require(id !in path) { "Dependency cycle" }; modules.first { it.id == id }.dependencies.forEach { visit(it, path + id) } }
        modules.forEach { visit(it.id, emptySet()) }
        if (type == "runtime") require(modules.sumOf { it.size } <= RuntimeProtocol.MAX_TOTAL_BYTES)
        require(p.get("required_security_update") is Boolean)
        return VerifiedRuntimeManifest(version, RuntimeProtocol.string(p, "release_title", 120), RuntimeProtocol.string(p, "release_notes", 4000), type,
            p.getBoolean("required_security_update"), modules, envelope, minimum, published.toEpochMilli())
    }
}

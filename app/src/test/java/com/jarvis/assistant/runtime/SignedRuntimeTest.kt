package com.jarvis.assistant.runtime

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.Signature
import java.time.Instant
import java.util.Base64

class SignedRuntimeTest {
    private val now = Instant.parse("2026-10-21T12:00:00Z")
    private val pair by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
    private fun manifest(): JSONObject = JSONObject()
        .put("schema_version", 2).put("runtime_version", "1.0.0").put("minimum_supported_app_version", "3.4.2")
        .put("release_title", "Test release").put("release_notes", "Signed resources only.\nNo native changes.")
        .put("published_at", "2026-10-21T11:00:00Z").put("expires_at", "2026-10-28T12:00:00Z")
        .put("update_type", "runtime").put("required_security_update", false).put("signing_key_id", "test-key")
        .put("compatibility", JSONObject().put("application_id", "com.jarvis.assistant").put("min_sdk", 26).put("max_sdk", 40).put("engine_version", 1))
        .put("modules", JSONArray().put(JSONObject().put("id", "hello-pack").put("type", "commands")
            .put("url", "https://github.com/devayan000/Jarvis-app/releases/download/test/hello.json")
            .put("size_bytes", 10).put("sha256", "a".repeat(64)).put("dependencies", JSONArray())))
    private fun envelope(p: JSONObject): String {
        val bytes = RuntimeProtocol.canonical(p).toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withRSA"); signer.initSign(pair.private); signer.update(bytes)
        return JSONObject().put("signed_payload", Base64.getEncoder().encodeToString(bytes)).put("signing_key_id", "test-key")
            .put("signature", Base64.getEncoder().encodeToString(signer.sign())).toString()
    }
    private fun verify(p: JSONObject) = RuntimeUpdateVerifier.verify(envelope(p), Base64.getEncoder().encodeToString(pair.public.encoded), "test-key", "3.5.0", 34, now)
    private fun rejected(block: () -> Unit) { try { block(); fail("Update should have been rejected") } catch (_: IllegalArgumentException) {} }
    @Test fun validSignedManifest() { assertEquals("1.0.0", verify(manifest()).version) }
    @Test fun canonicalOrderAndControls() { assertEquals("{\"a\":1,\"z\":\"line\\u000ab\"}", RuntimeProtocol.canonical(JSONObject().put("z", "line\nb").put("a", 1))) }
    @Test fun rejectsUnsignedEnvelope() { rejected { RuntimeUpdateVerifier.verify("{}", "", "", "3.5.0", 34, now) } }
    @Test fun rejectsTampering() {
        val e = JSONObject(envelope(manifest())); e.put("signed_payload", Base64.getEncoder().encodeToString(RuntimeProtocol.canonical(manifest().put("runtime_version", "2.0.0")).toByteArray()))
        rejected { RuntimeUpdateVerifier.verify(e.toString(), Base64.getEncoder().encodeToString(pair.public.encoded), "test-key", "3.5.0", 34, now) }
    }
    @Test fun rejectsWrongKeyId() { val e = envelope(manifest()); rejected { RuntimeUpdateVerifier.verify(e, Base64.getEncoder().encodeToString(pair.public.encoded), "another-key", "3.5.0", 34, now) } }
    @Test fun rejectsUnsupportedSchema() { rejected { verify(manifest().put("schema_version", 3)) } }
    @Test fun rejectsExpiredRelease() { rejected { verify(manifest().put("expires_at", "2026-10-20T12:00:00Z")) } }
    @Test fun rejectsFutureRelease() { rejected { verify(manifest().put("published_at", "2026-10-22T12:00:00Z")) } }
    @Test fun rejectsIncompatibleApp() { rejected { verify(manifest().put("minimum_supported_app_version", "99.0.0")) } }
    @Test fun rejectsWrongApplication() { val p = manifest(); p.getJSONObject("compatibility").put("application_id", "other.app"); rejected { verify(p) } }
    @Test fun rejectsUnsupportedEngine() { val p = manifest(); p.getJSONObject("compatibility").put("engine_version", 2); rejected { verify(p) } }
    @Test fun rejectsDuplicateModules() { val p = manifest(); p.getJSONArray("modules").put(p.getJSONArray("modules").getJSONObject(0)); rejected { verify(p) } }
    @Test fun rejectsMissingDependency() { val p = manifest(); p.getJSONArray("modules").getJSONObject(0).getJSONArray("dependencies").put("missing"); rejected { verify(p) } }
    @Test fun rejectsNativeRuntimePayload() { val p = manifest(); p.getJSONArray("modules").getJSONObject(0).put("type", "dex"); rejected { verify(p) } }
    @Test fun classifiesNativeAsApk() { val p = manifest().put("update_type", "apk"); p.getJSONArray("modules").getJSONObject(0).put("type", "apk"); assertEquals("apk", verify(p).updateType) }
    @Test fun rejectsTraversalModuleId() { val p = manifest(); p.getJSONArray("modules").getJSONObject(0).put("id", "../escape"); rejected { verify(p) } }
    @Test fun rejectsOversizedPayload() { val p = manifest(); p.getJSONArray("modules").getJSONObject(0).put("size_bytes", 999999999); rejected { verify(p) } }
    private fun command(type: String = "speak") = JSONObject().put("id", "hello-pack").put("name", "Hello").put("version", 1).put("description", "Test").put("author", "Test")
        .put("commands", JSONArray().put(JSONObject().put("pattern", "hello jarvis").put("isRegex", false).put("reply", "Hello").put("action", JSONObject().put("type", type).put("value", ""))))
    private fun module() = RuntimeModule("hello-pack", "commands", "", 1, "a".repeat(64), emptyList())
    @Test fun acceptsBoundedSpeakWorkflow() { RuntimeModuleValidator.validateJson(command().toString(), module()) }
    @Test fun rejectsShellWorkflow() { rejected { RuntimeModuleValidator.validateJson(command("terminal").toString(), module()) } }
    @Test fun rejectsNetworkWorkflow() { rejected { RuntimeModuleValidator.validateJson(command("call_api").toString(), module()) } }
    @Test fun rejectsRegexWorkflow() { val p = command(); p.getJSONArray("commands").getJSONObject(0).put("isRegex", true); rejected { RuntimeModuleValidator.validateJson(p.toString(), module()) } }
    @Test fun detectsCorruptDownload() {
        val f = File.createTempFile("runtime", ".json")
        try { f.writeText("bad"); rejected { RuntimeModuleValidator.validate(f, module().copy(size = 3)) } } finally { f.delete() }
    }
    @Test fun rejectsNonHttpsDestination() { rejected { RuntimeUrlPolicy.validate("http://github.com/devayan000/Jarvis-app/releases/download/v/a.json") } }
    @Test fun rejectsUnapprovedHost() { rejected { RuntimeUrlPolicy.validate("https://evil.example/a.json") } }
    @Test fun rejectsCredentialBearingUrl() { rejected { RuntimeUrlPolicy.validate("https://secret@github.com/devayan000/Jarvis-app/releases/download/v/a.json") } }
    private fun store(test: (RuntimeVersionStore) -> Unit) { val dir = Files.createTempDirectory("runtime-store").toFile(); try { test(RuntimeVersionStore(dir)) } finally { dir.deleteRecursively() } }
    @Test fun atomicActivationPreservesPrevious() = store { s ->
        s.directory("1.0.0").mkdirs(); s.activate("1.0.0", {}, {})
        s.directory("2.0.0").mkdirs(); s.activate("2.0.0", {}, {})
        assertEquals("2.0.0", s.active()); assertEquals("1.0.0", s.state().getString("previous")); assertTrue(s.directory("1.0.0").exists())
    }
    @Test fun rollbackAfterHealthFailure() = store { s ->
        s.directory("1.0.0").mkdirs(); s.activate("1.0.0", {}, {}); s.directory("2.0.0").mkdirs()
        try { s.activate("2.0.0", {}, { error("health failure") }); fail() } catch (_: IllegalStateException) {}
        assertEquals("1.0.0", s.active()); assertTrue(s.directory("1.0.0").exists())
    }
    @Test fun validationCannotChangeActiveRuntime() = store { s ->
        s.directory("1.0.0").mkdirs(); s.activate("1.0.0", {}, {}); s.directory("2.0.0").mkdirs()
        rejected { s.activate("2.0.0", { require(false) }, {}) }; assertEquals("1.0.0", s.active())
    }
    @Test fun interruptedActivationRecovers() = store { s ->
        File(s.root, "state.json").writeText(JSONObject().put("active", "2.0.0").put("previous", "1.0.0").put("pending", true).put("highest", "1.0.0").toString())
        assertEquals("1.0.0", s.active()); s.recoverPending(); assertEquals("1.0.0", s.active()); assertFalse(s.state().getBoolean("pending"))
    }
    @Test fun blocksReplayAndDowngrade() = store { s -> s.directory("2.0.0").mkdirs(); s.activate("2.0.0", {}, {}); s.directory("1.0.0").mkdirs(); rejected { s.activate("1.0.0", {}, {}) } }
    @Test fun retainsOnlyTwoHealthyVersions() = store { s -> for (v in listOf("1.0.0", "2.0.0", "3.0.0")) { s.directory(v).mkdirs(); s.activate(v, {}, {}) }; assertFalse(s.directory("1.0.0").exists()); assertTrue(s.directory("2.0.0").exists()) }
}

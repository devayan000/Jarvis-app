package com.jarvis.assistant.security.cyberlab

import java.util.Locale

/**
 * Cyber Lab engine.
 * Offline static auditing (manifest and source), the defensive learning topics,
 * and the single passive HTTPS check that Authorized Assessment Mode allows.
 */
object CyberLabEngine {

    data class AssessmentResult(
        val ok: Boolean,
        val message: String,
        val findings: List<FindingsStore.Finding>
    )

    private val Q: String = 34.toChar().toString()
    private const val NL = "\n"

    val learningTopics: Map<String, String> = linkedMapOf(
        "Findings, severity and confidence" to ("Every finding carries an id, a severity (CRITICAL to INFO), a confidence level and a lifecycle status, so a guess is never reported as a fact." + NL + NL + "Severity is the damage if exploited; confidence is how sure the check is."),
        "Attack surface of an Android app" to "Exported activities, services, receivers and providers, deep links, file providers, backup and debug flags. Each exported entry point is reachable by anything on the device.",
        "Least privilege" to "Request only the permissions the feature needs, and review the cost of every dangerous permission before shipping it.",
        "Secrets hygiene" to "Never ship API keys in the APK. Prefer server-side relays, scoped keys and rotation, because anything in the APK is extractable in minutes.",
        "Transport security" to "HTTPS everywhere, certificate pinning for sensitive calls, no cleartext fallback, correct hostname verification, and HSTS on the server side.",
        "Storage" to "Keep tokens in keystore-backed encryption, avoid world-readable files, and never leave secrets in logs or screenshots.",
        "WebView safety" to "JavaScript bridges expose native methods to page content. Keep them off unless the content is first-party and the interface is minimal.",
        "Evidence handling" to "Store the minimum snippet, redact secrets, and keep an audit trail of every status change so remediation can be proven later.",
        "Authorization" to "Only test what you own or have written permission to test, and record the authorization reference, scope and limits before the first request.",
        "Supply chain" to "Know every dependency and SDK, pin versions, review what the build pulls in, and treat embedded third-party binaries as untrusted code."
    )

    fun auditManifest(xml: String): List<FindingsStore.Finding> {
        val out = ArrayList<FindingsStore.Finding>()
        val component = "AndroidManifest.xml"
        val source = xml
        if (matches(source, "(?i)android:debuggable[ ]*=[ ]*" + Q + "true" + Q)) {
            out.add(
                FindingsStore.create(
                    "Debuggable build flag is enabled (debuggable)", "HIGH", "CONFIRMED", component, "MANIFEST",
                    evidence(source, "debuggable"),
                    "A debuggable build lets anyone holding the APK attach a debugger, read process memory and inject code; every secret in the process becomes recoverable.",
                    "Remove android:debuggable from the release manifest and ship release variants only.",
                    "Search the manifest for android:debuggable and confirm it is absent."
                )
            )
        }
        if (matches(source, "(?i)android:allowBackup[ ]*=[ ]*" + Q + "true" + Q)) {
            out.add(
                FindingsStore.create(
                    "Application data can be backed up (allowBackup)", "MEDIUM", "CONFIRMED", component, "MANIFEST",
                    evidence(source, "allowBackup"),
                    "Android backup can copy application data, including stored tokens and keys, off the device through adb or cloud backup.",
                    "Set android:allowBackup to false, or keep it on with a strict fullBackupContent or dataExtractionRules exclusion list.",
                    "Run adb backup for the package on a test device and confirm no sensitive file is included."
                )
            )
        }
        if (matches(source, "(?i)android:usesCleartextTraffic[ ]*=[ ]*" + Q + "true" + Q)) {
            out.add(
                FindingsStore.create(
                    "Cleartext HTTP traffic is permitted (usesCleartextTraffic)", "HIGH", "CONFIRMED", component, "MANIFEST",
                    evidence(source, "usesCleartextTraffic"),
                    "Any network call can fall back to plain HTTP, so traffic can be read or modified on the path.",
                    "Remove the flag and ship a network security config that blocks cleartext for every domain.",
                    "Confirm android:networkSecurityConfig is set and cleartextTrafficPermitted is false."
                )
            )
        }
        exportedComponents(source).forEach { entry ->
            out.add(
                FindingsStore.create(
                    "Exported component without a permission guard (" + entry + ")", "HIGH", "LIKELY", component, "MANIFEST",
                    evidence(source, entry.substringAfter(" ")),
                    "Any application on the device can start or bind this component, so its inputs are attacker-controlled.",
                    "Add an android:permission with a signature protection level, or set android:exported to false.",
                    "Use adb shell am start or am broadcast from another package and confirm the call is refused."
                )
            )
        }
        if (matches(source, "(?i)android:sharedUserId")) {
            out.add(
                FindingsStore.create(
                    "sharedUserId weakens application isolation", "HIGH", "CONFIRMED", component, "MANIFEST",
                    evidence(source, "sharedUserId"),
                    "Sharing a user id gives every package in that group access to the same data directory and process privileges.",
                    "Remove android:sharedUserId and use a content provider with a signature permission instead.",
                    "Confirm the manifest no longer declares android:sharedUserId."
                )
            )
        }
        if (matches(source, "(?i)android:requestLegacyExternalStorage[ ]*=[ ]*" + Q + "true" + Q)) {
            out.add(
                FindingsStore.create(
                    "Legacy external storage is requested", "MEDIUM", "CONFIRMED", component, "MANIFEST",
                    evidence(source, "requestLegacyExternalStorage"),
                    "Scoped storage protections are bypassed, so shared storage is reachable much more freely.",
                    "Drop the flag and use scoped storage with the media store or app-specific directories.",
                    "Confirm the flag is gone and file access still works on API 30 and above."
                )
            )
        }
        if (matches(source, "(?i)<intent-filter") && !matches(source, "(?i)android:exported")) {
            out.add(
                FindingsStore.create(
                    "Components with intent filters lack an explicit android:exported", "MEDIUM", "POSSIBLE", component, "MANIFEST",
                    evidence(source, "intent-filter"),
                    "On modern Android every component with an intent filter must state android:exported explicitly; an implicit default is easy to get wrong.",
                    "Declare android:exported on each activity, service and receiver that has an intent filter.",
                    "Read every intent-filter block and confirm the exported attribute is present and intended."
                )
            )
        }
        sensitivePermissions(source).forEach { permission ->
            out.add(
                FindingsStore.create(
                    "Sensitive permission declared: " + permission, "LOW", "CONFIRMED", component, "MANIFEST",
                    evidence(source, permission.substringAfterLast(".")),
                    "Sensitive permissions widen what the app can reach and what an attacker gains if the app is compromised.",
                    "Drop the permission if no shipped feature needs it; otherwise keep runtime checks and a clear user-facing purpose.",
                    "Justify each sensitive permission against a shipped feature, or remove it from the manifest."
                )
            )
        }
        if (!matches(source, "(?i)android:networkSecurityConfig")) {
            out.add(
                FindingsStore.create(
                    "No network security configuration is declared", "LOW", "POSSIBLE", component, "MANIFEST",
                    evidence(source, "application"),
                    "Without a network security config the platform defaults apply, which may allow cleartext on older API levels.",
                    "Add android:networkSecurityConfig with cleartextTrafficPermitted set to false.",
                    "Confirm the referenced xml resource pins the cleartext policy."
                )
            )
        }
        return out
    }

    fun auditSource(component: String, code: String): List<FindingsStore.Finding> {
        val out = ArrayList<FindingsStore.Finding>()
        val label = if (component.trim().isEmpty()) "pasted file" else component.trim()

        val credential = Regex("(?i)(api[_-]?key|apikey|secret|token|password|passwd|pwd|client[_-]?secret|access[_-]?key|private[_-]?key|auth[_-]?token)[ ]*[:=][ ]*" + Q + "[^" + Q + "]{8,}" + Q).find(code)
        if (credential != null) {
            flag(out, code, label, "Hardcoded credential in source", "CRITICAL", "LIKELY", credential.value,
                "Anyone who unpacks the APK can read this value and use it as if they were the app.",
                "Move the value behind a server-side relay or secret store, rotate the exposed credential, and keep only reference ids in the app.",
                "Search the source and the packaged APK for the old value after rotation.")
        }
        if (matches(code, "-{5}BEGIN[ ]+[A-Z ]*PRIVATE KEY-{5}")) {
            flag(out, code, label, "Private key material committed in source", "CRITICAL", "CONFIRMED", "PRIVATE KEY",
                "A committed private key lets anyone impersonate the service it belongs to, and it stays in every clone.",
                "Remove the key, rotate it, and load keys at runtime instead of embedding them.",
                "Confirm the key is gone from source and from the built artifact.")
        }
        if (matches(code, "AKIA[0-9A-Z]{16}")) {
            flag(out, code, label, "AWS access key id in source", "HIGH", "CONFIRMED", "AKIA",
                "An access key id paired with a leaked secret gives direct access to cloud resources.",
                "Rotate the key pair and move cloud access behind a backend.",
                "Confirm the old key id is deactivated in the cloud console.")
        }
        if (matches(code, "AIza[0-9A-Za-z_-]{35}")) {
            flag(out, code, label, "Google API key in source", "HIGH", "CONFIRMED", "AIza",
                "API keys in the APK are extractable and can be abused against the enabled APIs.",
                "Restrict the key to the required APIs and package, or proxy the call through your backend.",
                "Check the key restrictions in the cloud console.")
        }
        if (matches(code, "(ghp_|github_pat_|xox[baprs]-)[A-Za-z0-9_-]{10,}")) {
            flag(out, code, label, "Service token in source", "HIGH", "CONFIRMED", "ghp_",
                "A repository or chat token in the app can be used to read and modify your accounts.",
                "Revoke the token and keep such tokens on a server you control.",
                "Confirm the token is revoked and no code path still references it.")
        }
        val cleartext = Regex(Q + "http://[^" + Q + "]{6,}" + Q).find(code)
        if (cleartext != null) {
            flag(out, code, label, "Cleartext URL in source", "MEDIUM", "LIKELY", cleartext.value,
                "Traffic to this URL can be read or modified on the network path.",
                "Use https for every endpoint and block cleartext in the network security config.",
                "Confirm the endpoint responds on https and the http URL is gone.")
        }
        if (matches(code, "addJavascriptInterface")) {
            flag(out, code, label, "WebView JavaScript bridge exposed", "HIGH", "LIKELY", "addJavascriptInterface",
                "A JavaScript bridge lets page content call native methods; with untrusted content that is remote code execution.",
                "Remove the bridge, or serve only first-party content and expose the smallest possible interface.",
                "Confirm no remote content can load in that WebView.")
        }
        if (matches(code, "(?i)setJavaScriptEnabled[(][ ]*true")) {
            flag(out, code, label, "JavaScript enabled in a WebView", "LOW", "POSSIBLE", "setJavaScriptEnabled",
                "Enabled JavaScript makes any content-loading mistake exploitable inside the app.",
                "Enable JavaScript only for trusted first-party content and keep the WebView locked down.",
                "Confirm only bundled or allow-listed origins are loaded.")
        }
        if (matches(code, "(?i)Cipher.getInstance[(][ ]*" + Q + "[^" + Q + "]*(ECB|DES|RC4)") || matches(code, "(?i)MessageDigest.getInstance[(][ ]*" + Q + "(MD5|SHA-1)")) {
            flag(out, code, label, "Weak cryptography in source", "MEDIUM", "LIKELY", "getInstance",
                "ECB mode and broken primitives such as MD5, SHA-1, DES or RC4 do not protect confidentiality or integrity.",
                "Use AES in GCM mode through the platform keystore, and SHA-256 or better for hashing.",
                "Confirm new code paths use AES/GCM and a 256-bit digest.")
        }
        if (matches(code, "ALLOW_ALL_HOSTNAME_VERIFIER") || matches(code, "TrustAllCerts") || matches(code, "(?i)checkServerTrusted[(][^)]*[)][ ]*[{]")) {
            flag(out, code, label, "TLS verification can be bypassed", "CRITICAL", "LIKELY", "checkServerTrusted",
                "If certificate or hostname checks are emptied, a network attacker can impersonate your server.",
                "Never override the trust manager; rely on the platform trust store, or pin intentionally with a documented fallback.",
                "Confirm no X509TrustManager or HostnameVerifier override remains.")
        }
        if (matches(code, "MODE_WORLD_READABLE") || matches(code, "MODE_WORLD_WRITEABLE")) {
            flag(out, code, label, "World readable or writable storage mode", "HIGH", "CONFIRMED", "MODE_WORLD",
                "Any application on the device can read or overwrite these files.",
                "Use Context.MODE_PRIVATE and keep sensitive values encrypted.",
                "Confirm the mode constant is gone from the code base.")
        }
        if (matches(code, "(?i)Runtime.getRuntime[(][)][ ]*[.]exec[(][^)]*[+]") || matches(code, "(?i)ProcessBuilder[(][^)]*[+]")) {
            flag(out, code, label, "Command built from concatenated input", "HIGH", "LIKELY", "exec(",
                "Concatenating untrusted text into a shell command allows command injection.",
                "Pass fixed arguments as a list, validate every input, and never build a command from raw text.",
                "Confirm no exec call receives a dynamically concatenated string.")
        }
        if (matches(code, "(?i)(rawQuery|execSQL)[(][^)]*[+]")) {
            flag(out, code, label, "SQL built by string concatenation", "MEDIUM", "LIKELY", "rawQuery",
                "Concatenated SQL allows injection and corrupts on malformed input.",
                "Use parameterised queries with selection arguments for every value.",
                "Confirm all queries use placeholders.")
        }
        if (matches(code, "ObjectInputStream")) {
            flag(out, code, label, "Java deserialisation of input", "MEDIUM", "POSSIBLE", "ObjectInputStream",
                "Deserialising attacker-controlled bytes can lead to remote code execution.",
                "Replace Java serialisation with JSON or protobuf and validate the schema.",
                "Confirm no ObjectInputStream call remains on untrusted data.")
        }
        val logged = Regex("(?i)Log[.][dvie][(][^)]*(password|token|secret|apikey)").find(code)
        if (logged != null) {
            flag(out, code, label, "Secret may be written to the log", "LOW", "POSSIBLE", logged.value,
                "Logs can be read by other tooling on the device and are often shared in bug reports.",
                "Remove secrets from log statements and log identifiers instead of values.",
                "Confirm the log statement no longer receives a secret value.")
        }
        return out
    }

    fun authorizedHeaderCheck(host: String, key: String): AssessmentResult {
        if (host.trim().isEmpty()) {
            return AssessmentResult(false, "Enter the host you own, for example example.com", emptyList())
        }
        val app = runCatching { com.jarvis.assistant.JarvisApp.instance }.getOrNull()
        val verified = app != null && com.jarvis.assistant.security.CreatorAuthenticationService.verify(app, key)
        if (!verified) {
            return AssessmentResult(false, "Creator master key rejected. Authorized Assessment Mode stays locked.", emptyList())
        }
        val declaration = AuthorizedAssessmentMode.Attestation(
            "creator", "creator-master-key", "One passive HTTPS request to a host the creator owns or is authorized to test.", System.currentTimeMillis()
        )
        val authorization = AuthorizedAssessmentMode.authorize(host, declaration)
        if (!authorization.allowed) return AssessmentResult(false, authorization.reason, emptyList())
        val gate = AuthorizedAssessmentMode.gate(host)
        if (!gate.allowed) return AssessmentResult(false, gate.reason, emptyList())
        return runPassiveCheck(AuthorizedAssessmentMode.normalizeHost(host))
    }

    private fun runPassiveCheck(host: String): AssessmentResult {
        val findings = ArrayList<FindingsStore.Finding>()
        var received = 0
        try {
            val limits = AuthorizedAssessmentMode.currentLimits()
            val connection = java.net.URL("https://" + host + "/").openConnection() as java.net.HttpURLConnection
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = limits.connectTimeoutMillis
            connection.readTimeout = limits.readTimeoutMillis
            connection.setRequestProperty("User-Agent", "JarvisCyberLab/1.0 (authorized passive check)")
            connection.connect()
            val status = connection.responseCode
            val headers = LinkedHashMap<String, String>()
            connection.headerFields.forEach { entry ->
                val name = entry.key
                if (name != null) headers[name.toLowerCase(Locale.ROOT)] = entry.value.joinToString(", ")
            }
            val body = runCatching {
                val stream = if (status >= 400) connection.errorStream else connection.inputStream
                val text = if (stream == null) "" else readLimited(stream, limits.maxResponseBytes)
                stream?.close()
                text
            }.getOrDefault("")
            received = body.length

            if (!headers.containsKey("strict-transport-security")) {
                findings.add(FindingsStore.create("Missing HSTS header", "MEDIUM", "CONFIRMED", host, "NETWORK",
                    "no Strict-Transport-Security header in the response",
                    "A client can be downgraded to plain HTTP on the first request to this host.",
                    "Send Strict-Transport-Security with a long max-age, and include subdomains once every host supports HTTPS.",
                    "Request the site over http and confirm it is redirected and then pinned to https."))
            }
            if (!headers.containsKey("content-security-policy")) {
                findings.add(FindingsStore.create("Missing Content-Security-Policy header", "MEDIUM", "CONFIRMED", host, "NETWORK",
                    "no Content-Security-Policy header in the response",
                    "Without a policy, any injected script on the site runs with full page privileges.",
                    "Publish a Content-Security-Policy that disallows inline script and unexpected origins.",
                    "Load the site and confirm the policy is present and not permissive."))
            }
            val contentTypeOptions = headers["x-content-type-options"] ?: ""
            if (!contentTypeOptions.contains("nosniff")) {
                findings.add(FindingsStore.create("X-Content-Type-Options is not nosniff", "LOW", "CONFIRMED", host, "NETWORK",
                    "x-content-type-options: " + (if (contentTypeOptions.isEmpty()) "absent" else contentTypeOptions),
                    "A response can be interpreted as a different type than intended, which enables some script-injection paths.",
                    "Send X-Content-Type-Options: nosniff on every response.",
                    "Re-check the header after the change."))
            }
            if (!headers.containsKey("x-frame-options")) {
                findings.add(FindingsStore.create("Clickjacking protection is not apparent", "LOW", "POSSIBLE", host, "NETWORK",
                    "no X-Frame-Options header and no frame-ancestors directive seen",
                    "The site may be framed by another page and used for clickjacking.",
                    "Send X-Frame-Options: DENY or a CSP frame-ancestors directive.",
                    "Embed the site in an iframe on a test page and confirm it is refused."))
            }
            val server = headers["server"] ?: ""
            if (server.matches(Regex(".*[0-9]+[.][0-9]+.*"))) {
                findings.add(FindingsStore.create("Server header exposes a version", "LOW", "CONFIRMED", host, "NETWORK",
                    "server: " + server,
                    "Version banners help an attacker match the exact known vulnerabilities of that build.",
                    "Suppress or genericise the Server header at the edge.",
                    "Re-request the host and confirm the banner no longer carries a version."))
            }
            AuthorizedAssessmentMode.record(host, true, "passive header check", received)
            return AssessmentResult(true, "HTTPS " + status + " | " + headers.size + " headers read | body capped at " + received + " characters", findings)
        } catch (error: Throwable) {
            AuthorizedAssessmentMode.record(host, false, "request failed", 0)
            val reason = error.message ?: error.javaClass.simpleName
            return AssessmentResult(false, "The passive request failed: " + reason, findings)
        }
    }

    private fun readLimited(stream: java.io.InputStream, limit: Int): String {
        val builder = StringBuilder()
        val reader = java.io.BufferedReader(java.io.InputStreamReader(stream, Charsets.UTF_8))
        val buffer = CharArray(1024)
        var total = 0
        while (total < limit) {
            val read = reader.read(buffer, 0, buffer.size)
            if (read <= 0) break
            builder.append(buffer, 0, read)
            total += read
        }
        return builder.toString()
    }

    private fun flag(
        out: MutableList<FindingsStore.Finding>,
        code: String,
        component: String,
        title: String,
        severity: String,
        confidence: String,
        needle: String,
        impact: String,
        remediation: String,
        verification: String
    ) {
        out.add(
            FindingsStore.create(
                title, severity, confidence, component, "CODE",
                evidence(code, needle), impact, remediation, verification
            )
        )
    }

    private fun evidence(code: String, needle: String): String {
        val line = code.split(NL).firstOrNull { it.contains(needle, ignoreCase = true) } ?: needle
        val trimmed = line.trim()
        val clipped = if (trimmed.length > 160) trimmed.substring(0, 160) + "..." else trimmed
        return ExecutionGateway.redact(clipped)
    }

    private fun matches(source: String, pattern: String): Boolean = Regex(pattern).containsMatchIn(source)

    private fun exportedComponents(source: String): List<String> {
        val results = ArrayList<String>()
        val tagPattern = Regex("(?i)<(activity|service|receiver|provider)[^>]*android:exported[ ]*=[ ]*" + Q + "true" + Q + "[^>]*>")
        tagPattern.findAll(source).forEach { match ->
            val tag = match.value
            if (!tag.contains("android:permission")) {
                val name = Regex("(?i)android:name[ ]*=[ ]*" + Q + "([^" + Q + "]+)" + Q).find(tag)?.groupValues?.get(1)
                results.add(match.groupValues[1] + " " + (name ?: "unnamed component"))
            }
        }
        return results
    }

    private fun sensitivePermissions(source: String): List<String> {
        val watched = listOf(
            "SYSTEM_ALERT_WINDOW", "REQUEST_INSTALL_PACKAGES", "MANAGE_EXTERNAL_STORAGE", "QUERY_ALL_PACKAGES",
            "READ_SMS", "RECEIVE_SMS", "READ_CALL_LOG", "PROCESS_OUTGOING_CALLS", "READ_CONTACTS",
            "ACCESS_FINE_LOCATION", "RECORD_AUDIO", "CAMERA", "BIND_ACCESSIBILITY_SERVICE", "WRITE_SETTINGS"
        )
        return watched.filter { source.contains(it) }
    }
}

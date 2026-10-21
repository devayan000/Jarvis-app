package com.jarvis.assistant.runtime

import com.jarvis.assistant.BuildConfig
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

object RuntimeUrlPolicy {
    fun validate(url: String) {
        require(url.length <= 4096) { "URL too long" }
        val u = URI(url)
        val approved = BuildConfig.RUNTIME_APPROVED_HOSTS.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
        require(u.scheme == "https" && u.host in approved && u.userInfo == null && u.fragment == null && u.port in setOf(-1, 443)) { "Unapproved HTTPS destination" }
        if (u.host == "api.github.com") require(u.path.startsWith("/repos/devayan000/Jarvis-app/releases/")) { "Unexpected GitHub API path" }
        if (u.host == "github.com") require(u.path.startsWith("/devayan000/Jarvis-app/releases/download/")) { "Not an official release asset" }
    }
}

class RuntimeUpdateDownloader(private val githubToken: String = "",
    private val client: OkHttpClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS).build()) {
    suspend fun download(url: String, output: File, expected: Long?, limit: Long, progress: (Long) -> Unit = {}) = withContext(Dispatchers.IO) {
        var attempt = 0
        while (true) {
            try { transfer(url, output, expected, limit, progress); break }
            catch (e: IOException) { if (++attempt >= 3) throw e; delay(1000L shl (attempt - 1)) }
        }
    }
    private suspend fun transfer(source: String, output: File, expected: Long?, limit: Long, progress: (Long) -> Unit) = coroutineScope {
        var url = source
        for (hop in 0..4) {
            RuntimeUrlPolicy.validate(url)
            val request = Request.Builder().url(url).header("User-Agent", "Jarvis-SignedRuntime/2").header("Accept-Encoding", "identity")
            if (URI(url).host == "api.github.com") {
                request.header("Accept", "application/octet-stream")
                if (githubToken.isNotBlank()) request.header("Authorization", "Bearer " + githubToken)
            }
            val call = client.newCall(request.build())
            val cancellation = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
            try {
                call.execute().use { response ->
                    if (response.code in setOf(301, 302, 303, 307, 308)) {
                        require(hop < 4) { "Too many redirects" }
                        val next = response.header("Location") ?: error("Missing redirect destination")
                        url = URI(url).resolve(next).toString(); RuntimeUrlPolicy.validate(url)
                    } else {
                        if (!response.isSuccessful) throw IOException("Update server HTTP " + response.code)
                        val body = response.body ?: throw IOException("Empty update download")
                        require(body.contentLength() <= limit && (expected == null || body.contentLength() < 0 || body.contentLength() == expected)) { "Unexpected payload size" }
                        output.parentFile?.mkdirs()
                        var received = 0L
                        body.byteStream().use { input -> output.outputStream().use { out ->
                            val buffer = ByteArray(16384); var n = input.read(buffer)
                            while (n >= 0) {
                                ensureActive()
                                if (n > 0) { received += n; require(received <= limit && (expected == null || received <= expected)) { "Download size limit exceeded" }; out.write(buffer, 0, n); progress(received) }
                                n = input.read(buffer)
                            }
                        } }
                        require(expected == null || received == expected) { "Incomplete payload" }
                        return@coroutineScope
                    }
                }
            } finally { cancellation.cancel() }
        }
        error("Redirect limit exceeded")
    }
}

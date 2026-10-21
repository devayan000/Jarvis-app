package com.jarvis.assistant.runtime

import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class RuntimeDownloadTest {
    private val url = "https://github.com/devayan000/Jarvis-app/releases/download/test/module.json"
    private fun client(body: (Interceptor.Chain) -> Response) = OkHttpClient.Builder().followRedirects(false).addInterceptor(Interceptor { body(it) }).build()
    private fun ok(chain: Interceptor.Chain, text: String) = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(text.toResponseBody()).build()
    private fun temp() = File.createTempFile("runtime-download-", ".part")
    @Test fun downloadsRealByteProgress() = runBlocking {
        val f = temp(); val bytes = mutableListOf<Long>()
        try { RuntimeUpdateDownloader(client = client { ok(it, "hello") }).download(url, f, 5, 50) { bytes.add(it) }; assertEquals("hello", f.readText()); assertEquals(5L, bytes.last()) } finally { f.delete() }
    }
    @Test fun offlineRetriesAreBounded() = runBlocking {
        val attempts = AtomicInteger(); val f = temp()
        try { RuntimeUpdateDownloader(client = client { attempts.incrementAndGet(); throw IOException("Offline") }).download(url, f, 5, 50); fail() }
        catch (_: IOException) { assertEquals(3, attempts.get()) } finally { f.delete() }
    }
    @Test fun rejectsFalsePayloadSize() = runBlocking {
        val f = temp()
        try { RuntimeUpdateDownloader(client = client { ok(it, "hello") }).download(url, f, 2, 50); fail() } catch (_: IllegalArgumentException) {} finally { f.delete() }
    }
    @Test fun cancellationDuringStreamingStopsDownload() = runBlocking {
        val f = temp(); val text = "a".repeat(200000)
        val task = launch { RuntimeUpdateDownloader(client = client { ok(it, text) }).download(url, f, text.length.toLong(), 1000000) { cancel() } }
        task.join(); assertTrue(task.isCancelled); assertTrue(f.length() < text.length); f.delete()
    }
    @Test fun rejectsRedirectToUnapprovedHost() = runBlocking {
        val f = temp(); val mock = client { Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(302).message("Redirect").header("Location", "https://evil.example/module").body("".toResponseBody()).build() }
        try { RuntimeUpdateDownloader(client = mock).download(url, f, 5, 50); fail() } catch (_: IllegalArgumentException) {} finally { f.delete() }
    }
    @Test fun optionalDismissalAvoidsDuplicatePopup() { assertFalse(RuntimeDiscoveryPolicy.shouldOffer("1.0.0", false, "1.0.0")); assertTrue(RuntimeDiscoveryPolicy.shouldOffer("1.0.1", false, "1.0.0")) }
    @Test fun requiredSecurityUpdateIsNotSilenced() { assertTrue(RuntimeDiscoveryPolicy.shouldOffer("1.0.0", true, "1.0.0")) }
    @Test fun startupCheckIsThrottled() { assertFalse(RuntimeDiscoveryPolicy.due(1000, 0, 2000)); assertTrue(RuntimeDiscoveryPolicy.due(1000, 0, 21601001)) }
    @Test fun offlineBackoffIncreases() { assertTrue(RuntimeDiscoveryPolicy.due(0, 1, 120001)); assertFalse(RuntimeDiscoveryPolicy.due(0, 3, 120001)) }
}

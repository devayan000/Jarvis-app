package com.jarvis.assistant.runtime

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.data.preferences.GithubPreferences
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Talks to GitHub Releases: reads the feature manifest from the latest
 * published release of the configured repository and decides which features
 * are new, updated or blocked behind an app update. Public repositories need
 * no token; a private repository uses the token the user stores in Runtime
 * Feature Updates (encrypted, on-device, never hardcoded).
 */
object RuntimeUpdateManager {

    const val MANIFEST_ASSET = "feature-manifest.json"
    private const val DEFAULT_REPO = "devayan000/Jarvis-app"
    private const val PREFS = "runtime_feature_updates"
    private const val KEY_LAST_CHECKED = "last_checked"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun repo(context: Context): String = GithubPreferences(context).selectedRepo.ifBlank { DEFAULT_REPO }
    fun token(context: Context): String = GithubPreferences(context).token
    fun saveToken(context: Context, value: String) { GithubPreferences(context).token = value }
    fun saveRepo(context: Context, value: String) { GithubPreferences(context).selectedRepo = value }

    fun lastChecked(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_CHECKED, 0L)

    class UpdateCheckException(message: String) : Exception(message)

    /** Checks the latest published release and computes the update list. */
    fun check(context: Context): UpdateCheckResult {
        val repo = repo(context)
        val requestHeaders = mutableMapOf(
            "Accept" to "application/vnd.github+json",
            "User-Agent" to "Jarvis-RuntimeUpdates/1.0"
        )
        val savedToken = token(context)
        if (savedToken.isNotBlank()) requestHeaders["Authorization"] = "Bearer " + savedToken
        val release = fetchJson("https://api.github.com/repos/" + repo + "/releases/latest", requestHeaders)
        if (release.optBoolean("draft") || release.optBoolean("prerelease"))
            throw UpdateCheckException("The latest release is not published yet. Publish it on GitHub first.")
        val assets = release.optJSONArray("assets")
            ?: throw UpdateCheckException("The latest release has no feature manifest asset.")
        var manifestUrl: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            if (a.optString("name") == MANIFEST_ASSET) {
                manifestUrl = a.optString("browser_download_url")
                break
            }
        }
        if (manifestUrl.isNullOrBlank())
            throw UpdateCheckException("No '" + MANIFEST_ASSET + "' asset on the latest release.")
        val parsed = FeatureCodec.parseReleaseManifest(fetchText(manifestUrl, requestHeaders))
        val valid = parsed.filter { FeatureCodec.validate(it) == null }
        val result = FeatureCodec.computeUpdates(valid, FeatureRegistry.all(context), currentAppVersion())
            .copy(releaseName = release.optString("name", ""))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong(KEY_LAST_CHECKED, System.currentTimeMillis()).apply()
        return result
    }

    fun currentAppVersion(): String = try {
        JarvisApp.instance.packageManager.getPackageInfo(JarvisApp.instance.packageName, 0).versionName ?: "0.0.0"
    } catch (_: Exception) { "0.0.0" }

    private fun fetchText(url: String, requestHeaders: Map<String, String>): String {
        val builder = Request.Builder().url(url)
        requestHeaders.forEach { (name, value) -> builder.header(name, value) }
        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 404)
                throw UpdateCheckException("Not found (404). Check the repository name; a private repo needs a token.")
            if (response.code == 401)
                throw UpdateCheckException("GitHub rejected the saved token (401). Re-enter it in Runtime Feature Updates.")
            if (!response.isSuccessful) throw UpdateCheckException("GitHub returned HTTP " + response.code + ".")
            return response.body?.string() ?: throw UpdateCheckException("Empty response from GitHub.")
        }
    }

    private fun fetchJson(url: String, requestHeaders: Map<String, String>): JSONObject {
        val body = fetchText(url, requestHeaders)
        return runCatching { JSONObject(body) }
            .getOrElse { throw UpdateCheckException("GitHub returned an unexpected response.") }
    }
}

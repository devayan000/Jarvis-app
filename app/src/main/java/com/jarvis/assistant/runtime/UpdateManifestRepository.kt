package com.jarvis.assistant.runtime

import android.content.Context
import android.os.Build
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.data.preferences.GithubPreferences
import java.io.File

class UpdateManifestRepository(private val context: Context) {
    suspend fun fetch(): VerifiedRuntimeManifest {
        require(BuildConfig.RUNTIME_MANIFEST_URL.isNotBlank() && BuildConfig.RUNTIME_PUBLIC_KEY.isNotBlank() && BuildConfig.RUNTIME_SIGNING_KEY_ID.isNotBlank()) {
            "Signed update source is not configured yet. Your current app stays unchanged."
        }
        val file = File.createTempFile("manifest-", ".json", context.cacheDir)
        try {
            RuntimeUpdateDownloader(GithubPreferences(context).token).download(BuildConfig.RUNTIME_MANIFEST_URL, file, null, 131072)
            val verified = verify(file.readText(Charsets.UTF_8))
            verified.modules.forEach { RuntimeUrlPolicy.validate(it.url) }
            return verified
        } finally { file.delete() }
    }
    fun verify(text: String): VerifiedRuntimeManifest = RuntimeUpdateVerifier.verify(text, BuildConfig.RUNTIME_PUBLIC_KEY,
        BuildConfig.RUNTIME_SIGNING_KEY_ID, BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT)
}

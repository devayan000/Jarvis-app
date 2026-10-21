package com.jarvis.assistant.runtime

import android.content.Context
import com.jarvis.assistant.data.preferences.GithubPreferences
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

class RuntimeUpdateInstaller(private val context: Context) {
    suspend fun install(manifest: VerifiedRuntimeManifest, progress: (Long, Long) -> Unit) {
        val verified = UpdateManifestRepository(context).verify(manifest.envelope)
        require(verified.updateType == "runtime") { "This release requires a native APK update; runtime installation is blocked" }
        val store = RuntimeModuleRegistry.store(context)
        store.recoverPending()
        require(FeatureCodec.compareVersions(verified.version, store.state().optString("highest", "0")) > 0) { "Runtime replay rejected" }
        val staging = File(store.root, "staging").apply { deleteRecursively(); require(mkdirs()) }
        val destination = store.directory(verified.version)
        require(!destination.exists()) { "Version already staged. Check for a newer release" }
        var completed = 0L
        try {
            val downloader = RuntimeUpdateDownloader(GithubPreferences(context).token)
            for (m in verified.modules) {
                currentCoroutineContext().ensureActive()
                val part = File(staging, m.id + ".part")
                downloader.download(m.url, part, m.size, RuntimeProtocol.MAX_MODULE_BYTES) { bytes -> progress(completed + bytes, verified.size) }
                RuntimeModuleValidator.validate(part, m)
                require(part.renameTo(File(staging, m.id + ".json"))) { "Cannot stage module" }; completed += m.size
            }
            File(staging, "manifest.json").writeText(verified.envelope, Charsets.UTF_8)
            currentCoroutineContext().ensureActive()
            require(staging.renameTo(destination)) { "Cannot prepare runtime version" }
            fun validateAll() { UpdateManifestRepository(context).verify(File(destination, "manifest.json").readText()); verified.modules.forEach { RuntimeModuleValidator.validate(File(destination, it.id + ".json"), it) } }
            store.activate(verified.version, { validateAll() }, { validateAll() })
        } catch (e: Throwable) {
            if (store.active() != verified.version) destination.deleteRecursively()
            throw e
        } finally { staging.deleteRecursively() }
    }
}

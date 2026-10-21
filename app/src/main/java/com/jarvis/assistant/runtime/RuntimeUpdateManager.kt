package com.jarvis.assistant.runtime

import android.content.Context
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.data.preferences.GithubPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object RuntimeUpdateManager {
    private val mutex = Mutex()
    private fun prefs(c: Context) = c.getSharedPreferences("signed_runtime_discovery", Context.MODE_PRIVATE)
    fun repo(context: Context): String = "devayan000/Jarvis-app"
    fun token(context: Context): String = GithubPreferences(context).token // Never a token embedded in the APK.
    fun currentAppVersion(): String = BuildConfig.VERSION_NAME
    fun lastChecked(c: Context): Long = prefs(c).getLong("checked", 0)
    fun dismiss(c: Context, m: VerifiedRuntimeManifest) { if (!m.required) prefs(c).edit().putString("dismissed", m.version).apply() }
    fun shouldOffer(c: Context, m: VerifiedRuntimeManifest): Boolean = m.required || prefs(c).getString("dismissed", "") != m.version
    fun due(c: Context): Boolean {
        val p = prefs(c); val delay = if (p.getInt("failures", 0) == 0) 21600000L else (60000L shl p.getInt("failures", 0).coerceAtMost(8)).coerceAtMost(21600000L)
        return System.currentTimeMillis() - p.getLong("attempt", 0) >= delay
    }
    suspend fun check(c: Context): VerifiedRuntimeManifest? = mutex.withLock { withContext(Dispatchers.IO) {
        val p = prefs(c); p.edit().putLong("attempt", System.currentTimeMillis()).apply()
        RuntimeUpdateRollbackManager.recover(c)
        try {
            val m = UpdateManifestRepository(c).fetch()
            p.edit().putLong("checked", System.currentTimeMillis()).putInt("failures", 0).apply()
            if (m.updateType == "runtime" && FeatureCodec.compareVersions(m.version, RuntimeModuleRegistry.store(c).state().optString("highest", "0")) <= 0) null else m
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { p.edit().putInt("failures", (p.getInt("failures", 0) + 1).coerceAtMost(8)).apply(); throw e }
    } }
    suspend fun install(c: Context, m: VerifiedRuntimeManifest, progress: (Long, Long) -> Unit) = mutex.withLock {
        withContext(Dispatchers.IO) { RuntimeUpdateInstaller(c).install(m, progress) }
    }
}

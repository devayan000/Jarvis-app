package com.jarvis.assistant.runtime

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class RuntimeUpdateState(val message: String = "Check for signed updates when you are ready.", val busy: Boolean = false,
    val manifest: VerifiedRuntimeManifest? = null, val downloaded: Long = 0, val total: Long = 0, val error: Boolean = false)

class RuntimeUpdateViewModel(application: Application) : AndroidViewModel(application) {
    private val mutable = MutableStateFlow(RuntimeUpdateState())
    val state = mutable.asStateFlow()
    private var operation: Job? = null
    fun check() {
        if (state.value.busy) return
        operation = viewModelScope.launch {
            mutable.value = RuntimeUpdateState("Checking signed release metadata…", true)
            try {
                val m = RuntimeUpdateManager.check(getApplication())
                mutable.value = RuntimeUpdateState(if (m == null) "No newer compatible runtime update." else if (m.updateType == "apk") "This feature needs a native APK release. Runtime installation is blocked." else "Signed update available.", manifest = m)
            } catch (e: CancellationException) { mutable.update { it.copy(message = "Update check cancelled.", busy = false) }; throw e }
            catch (e: Exception) { mutable.value = RuntimeUpdateState(e.message ?: "Offline: check your connection and retry.", error = true) }
        }
    }
    fun install() {
        val m = state.value.manifest ?: return
        if (state.value.busy || m.updateType != "runtime") return
        operation = viewModelScope.launch {
            mutable.update { it.copy(message = "Preparing private staging…", busy = true, downloaded = 0, total = m.size, error = false) }
            try {
                RuntimeUpdateManager.install(getApplication(), m) { bytes, total -> mutable.update { it.copy(downloaded = bytes, total = total, message = if (bytes == total) "Verifying and validating runtime…" else "Downloading runtime resources…") } }
                mutable.value = RuntimeUpdateState("Runtime " + m.version + " installed after validation. Previous runtime preserved.")
            } catch (e: CancellationException) { mutable.update { it.copy(message = if (RuntimeModuleRegistry.version(getApplication()) == m.version) "Runtime " + m.version + " is active." else "Download cancelled. Current runtime is unchanged.", busy = false, downloaded = 0, total = 0) }; throw e }
            catch (e: Exception) { mutable.update { it.copy(message = e.message ?: "Update failed. Previous runtime preserved.", busy = false, error = true) } }
        }
    }
    fun cancel() { operation?.cancel() }
    fun dismiss() { state.value.manifest?.let { RuntimeUpdateManager.dismiss(getApplication(), it) } }
}

package com.jarvis.assistant.runtime

import android.content.Context
import java.io.File

object RuntimeUpdateRollbackManager {
    /** Called under the update manager mutex before discovery or installation. */
    fun recover(context: Context) {
        val store = RuntimeModuleRegistry.store(context)
        store.recoverPending()
        store.rollbackInvalidActive { dir -> runCatching {
            val m = UpdateManifestRepository(context).verify(File(dir, "manifest.json").readText())
            m.modules.forEach { RuntimeModuleValidator.validate(File(dir, it.id + ".json"), it) }
            true
        }.getOrDefault(false) }
        File(store.root, "staging").deleteRecursively()
        val s = store.state(); val keep = setOf(s.optString("active"), s.optString("previous"))
        store.versions.listFiles()?.filter { it.name !in keep }?.forEach { it.deleteRecursively() }
    }
}

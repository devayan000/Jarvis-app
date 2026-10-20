package com.jarvis.assistant.devstudio

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Publishes completed generated ZIPs to Downloads, not an app-private folder. */
object ProjectDownloads {
    fun save(context: Context, zip: File): String {
        require(zip.isFile && zip.length() > 0) { "No project ZIP to save." }
        check(Build.VERSION.SDK_INT >= 29) { "Use Export ZIP to choose Downloads on this Android version." }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, zip.name)
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/JarvisProjects")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Downloads could not create the ZIP.")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IllegalStateException("Downloads could not open the ZIP.")
            output.use { target -> zip.inputStream().use { it.copyTo(target) } }
            val published = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            check(resolver.update(uri, published, null, null) > 0) { "Downloads could not finish saving the ZIP." }
        } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
        return Environment.DIRECTORY_DOWNLOADS + "/JarvisProjects/" + zip.name
    }
}

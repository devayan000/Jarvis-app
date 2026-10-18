package com.jarvis.assistant.data.memory

import android.util.Log
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.data.repository.ChatRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The owner's long-term memory: facts, played songs, birthdays and routines.
 * Reads are served from an in-memory cache so callers never block the UI
 * thread; every write refreshes the cache in the background.
 */
class MemoryManager(
    private val repository: MemoryRepository,
    private val preferences: AppPreferences,
    private val chatRepository: ChatRepository,
    private val scope: CoroutineScope
) {

    private companion object {
        const val TAG = "MemoryManager"
        const val CATEGORY_MUSIC = "music"
        const val CATEGORY_ROUTINE = "routine"
        const val CATEGORY_BIRTHDAY = "birthday"
        const val KEY_LAST_SONG = "last_song"
        const val KEY_FAVORITE_SONG = "favorite_song"
        const val KEY_BIRTHDAY = "birthday"
        const val KEY_ROUTINE = "routine"
    }

    @Volatile
    private var facts: List<MemoryEntity> = emptyList()

    init {
        scope.launch { reload() }
    }

    private suspend fun reload() {
        try {
            facts = repository.getAllMemories()
        } catch (e: Exception) {
            Log.w(TAG, "Memory reload failed: " + e.message)
        }
    }

    private fun refresh() {
        scope.launch { reload() }
    }

    private fun matched(vararg keywords: String): List<MemoryEntity> {
        return facts.filter { entity ->
            val blob = (entity.key + " " + entity.value + " " + entity.rawText + " " + entity.category).lowercase()
            keywords.any { blob.contains(it) }
        }
    }

    fun resolveSongQuery(query: String): String {
        val asked = query.lowercase()
        val wantsFavourite = asked.contains("favorite") || asked.contains("favourite") || asked.contains("my song")
        if (wantsFavourite) {
            val favourite = facts.firstOrNull { it.key == KEY_FAVORITE_SONG && it.value.isNotBlank() }
            if (favourite != null) return favourite.value
        }
        val clean = query.replace(Regex("(?i)(play|song|songs|music|gana|gane|track|video)"), " ")
            .replace(Regex("\\s+"), " ").trim()
        return clean.ifBlank { query.trim() }
    }

    fun trackSongPlay(song: String) {
        if (song.isBlank()) return
        scope.launch {
            try {
                repository.saveMemory(
                    rawText = "Played song: " + song,
                    category = CATEGORY_MUSIC,
                    key = KEY_LAST_SONG,
                    value = song
                )
                reload()
            } catch (e: Exception) {
                Log.w(TAG, "Song tracking failed: " + e.message)
            }
        }
    }

    fun rememberFact(text: String): String {
        if (text.isBlank()) return "Nothing to remember, Sir."
        scope.launch {
            try {
                repository.saveMemory(rawText = text, category = MemoryEntity.CATEGORY_NOTES)
                reload()
            } catch (e: Exception) {
                Log.w(TAG, "Remember failed: " + e.message)
            }
        }
        return "Noted, Sir: " + text
    }

    fun forgetFact(query: String): String {
        if (query.isBlank()) return "What should I forget?"
        scope.launch {
            try {
                repository.deleteMemoriesByKeyword(query)
                reload()
            } catch (e: Exception) {
                Log.w(TAG, "Forget failed: " + e.message)
            }
        }
        return "Anything I knew about " + query + " is gone."
    }

    fun getWhatDoYouRemember(): String {
        val recent = facts.sortedByDescending { it.timestamp }.take(6)
        if (recent.isEmpty()) return "My memory is empty so far, Sir."
        val lines = recent.joinToString("\n") { "- " + it.rawText }
        return "Here is what I remember:\n" + lines
    }

    fun getBirthdayResponse(): String {
        val birthday = matched(KEY_BIRTHDAY, CATEGORY_BIRTHDAY).firstOrNull()
        if (birthday == null) return "Your birthday is not saved yet, Sir. Tell me and I will remember it."
        return "Your birthday is saved as: " + birthday.value
    }

    fun getFavoriteSongResponse(): String {
        val favourite = facts.firstOrNull { it.key == KEY_FAVORITE_SONG && it.value.isNotBlank() }
        if (favourite != null) return "Your favourite song is " + favourite.value + "."
        val played = facts.firstOrNull { it.key == KEY_LAST_SONG || it.category == CATEGORY_MUSIC }
        if (played != null) return "The last song I played for you was " + played.value + "."
        return "You have not told me your favourite song yet, Sir."
    }

    fun getRoutineResponse(): String {
        val routine = matched(KEY_ROUTINE, CATEGORY_ROUTINE).firstOrNull()
        if (routine == null) return "No routine saved yet, Sir. Tell me your schedule and I will remember it."
        return "Your routine: " + routine.value
    }
}

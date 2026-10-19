package com.jarvis.assistant.media

import android.content.Context
import android.content.Intent

/**
 * Plays music inside JARVIS itself: a song stored on the device first, otherwise the
 * in-app media viewer. It never switches to the YouTube app or any other player.
 */
object InAppMediaPlayer {

    data class Outcome(val success: Boolean, val title: String?, val message: String)

    fun playSong(context: Context, query: String, background: Boolean = false): Outcome {
        val clean = query.trim()
        if (clean.isBlank()) return Outcome(false, null, "No song was given.")

        val tracks = runCatching { MusicStore(context).songs() }.getOrDefault(emptyList())
        val words = clean.lowercase().split(Regex("\\s+")).filter { it.length > 2 }
        val match = tracks.firstOrNull { it.title.contains(clean, true) || it.artist.contains(clean, true) }
            ?: tracks.firstOrNull { track -> words.any { w -> track.title.contains(w, true) || track.artist.contains(w, true) } }

        if (match != null) {
            val index = tracks.indexOf(match)
            JarvisMusicPlayer.play(context, tracks, index)
            if (!background) {
                runCatching {
                    context.startActivity(
                        Intent(context, MusicPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
            return Outcome(true, match.title, "Playing \"" + match.title + "\" by " + match.artist + " inside JARVIS's own music player.")
        }

        val online = resolveOnline(context, clean)
            ?: return Outcome(false, null, "Nothing on this device matched \"$clean\" and no online match was found.")

        val media = com.jarvis.assistant.media.web.MediaResolver.Media.YouTube(online.first, null)
        runCatching {
            context.startActivity(
                com.jarvis.assistant.media.web.MediaResolver.intent(context, media)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        return Outcome(true, online.second, "Playing \"" + online.second + "\" inside JARVIS's own in-app player.")
    }

    private fun resolveOnline(context: Context, query: String): Pair<String, String>? {
        val key = runCatching { com.jarvis.assistant.JarvisApp.instance.youTubePreferences.youtubeApiKey }.getOrDefault("")
        return runCatching { com.jarvis.assistant.automation.youtube.YouTubeApiClient.searchTopVideo(key, query) }
            .getOrNull()
            ?.takeIf { it.videoId.isNotBlank() }
            ?.let { it.videoId to it.title }
    }
}

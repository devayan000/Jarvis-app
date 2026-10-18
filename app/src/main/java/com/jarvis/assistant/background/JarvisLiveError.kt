package com.jarvis.assistant.background

/**
 * A user-visible failure raised by the live conversation pipeline
 * (bad endpoint, microphone unavailable, recognition failure...).
 */
data class JarvisLiveError(
    val message: String,
    val atMillis: Long = System.currentTimeMillis()
) {
    val text: String get() = message
}

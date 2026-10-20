package com.jarvis.assistant.ui.home

/** Shared source of truth for the saved appearance and the asset the home loads. */
object HomeAppearance {
    val keys = listOf("anime_girl", "holographic_plasma", "cosmic_pulsar", "quantum_core", "cyber_ring", "siri_glow")
    val labels = listOf("Anime Girl", "Holographic Plasma", "Cosmic Pulsar", "Quantum Core", "Cyber Ring", "Siri Glow")
    fun normalize(key: String?): String = key?.takeIf { it in keys } ?: "anime_girl"
    fun assetUrl(key: String?): String {
        val selected = normalize(key)
        return if (selected == "anime_girl") "file:///android_asset/avatar.html?embedded=1"
        else "file:///android_asset/orb.html?embedded=1&style=$selected"
    }
}

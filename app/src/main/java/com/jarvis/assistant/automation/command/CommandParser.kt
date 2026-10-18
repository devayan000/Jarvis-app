package com.jarvis.assistant.automation.command

import java.util.Locale

/**
 * Turns one spoken or typed request into exactly one device command.
 * Returns a null command when the request matches nothing known - the caller
 * then answers with its own "I did not understand" line.
 */
object CommandParser {

    data class Parsed(val command: JarvisCommand?, val transcript: String)

    private val appPackages = mapOf(
        "youtube" to "com.google.android.youtube",
        "whatsapp" to "com.whatsapp",
        "chrome" to "com.android.chrome",
        "camera" to "com.android.camera",
        "gallery" to "com.android.gallery3d",
        "settings" to "com.android.settings",
        "maps" to "com.google.android.apps.maps",
        "gmail" to "com.google.android.gm",
        "spotify" to "com.spotify.music"
    )

    fun parse(text: String): Parsed {
        val raw = text.trim()
        val lower = raw.lowercase(Locale.ROOT)
        return Parsed(commandFor(raw, lower), raw)
    }

    private fun commandFor(raw: String, lower: String): JarvisCommand? {
        val body = stripPoliteness(lower)

        Regex("https?://\\S+").find(raw)?.let { match ->
            val urls = Regex("https?://\\S+").findAll(raw).map { it.value }.toList()
            if (urls.isNotEmpty() && (body.contains("open") || body.contains("browse") || body.startsWith("http"))) {
                return JarvisCommand.OpenWebUrls(urls)
            }
        }

        if (body.contains("what do you remember") || body.contains("ki mone ache") || body.contains("what do you know about me")) {
            return JarvisCommand.WhatDoYouRemember
        }
        if (body.startsWith("remember")) {
            val memo = raw.substringAfter("remember", "").trim()
            if (memo.isNotBlank()) return JarvisCommand.Remember(memo)
        }
        if (body.startsWith("forget")) {
            val query = raw.substringAfter("forget", "").trim()
            if (query.isNotBlank()) return JarvisCommand.Forget(query)
        }
        if (body.contains("subscribe") && body.contains("channel")) return JarvisCommand.SubscribeChannel
        if (body.contains("fullscreen") || body.contains("full screen")) return JarvisCommand.ToggleFullscreen
        if (body == "pause" || body.contains("pause music") || body.contains("pause the video")) return JarvisCommand.PauseMedia

        Regex("(?:whatsapp|wa)\\s+call\\s+(.+)").find(body)?.let {
            return JarvisCommand.WhatsAppCall(it.groupValues[1].trim(), body.contains("video"))
        }
        Regex("video\\s+call\\s+(.+)").find(body)?.let {
            return JarvisCommand.WhatsAppCall(it.groupValues[1].trim(), true)
        }
        Regex("(?:whatsapp|wa)\\s+(?:message\\s+)?(.+?)\\s+(?:saying|bolo|likho|:)\\s+(.+)").find(body)?.let {
            return JarvisCommand.WhatsAppMessage(it.groupValues[1].trim(), it.groupValues[2].trim())
        }
        Regex("(?:message|msg)\\s+(.+?)\\s+(?:saying|bolo|likho|:)\\s+(.+)").find(body)?.let {
            return JarvisCommand.WhatsAppMessage(it.groupValues[1].trim(), it.groupValues[2].trim())
        }
        Regex("(?:delete|remove)\\s+(?:the\\s+)?(?:last\\s+)?whatsapp\\s+message").find(body)?.let {
            return JarvisCommand.WhatsAppDeleteMessage(null, body.contains("everyone"))
        }
        Regex("(?:whatsapp|wa)\\s+delete\\s+(.+?)\\s+message").find(body)?.let {
            return JarvisCommand.WhatsAppDeleteMessage(it.groupValues[1].trim(), body.contains("everyone"))
        }

        Regex("(?:play|bajao|chalao)\\s+(?:youtube\\s+)?(?:song\\s+)?(.+)").find(body)?.let {
            val query = it.groupValues[1].trim()
            if (query.isNotBlank()) return JarvisCommand.PlayYouTube(query)
        }
        Regex("(?:search|find)\\s+(?:on\\s+)?youtube\\s+(.+)").find(body)?.let {
            return JarvisCommand.SearchYouTube(it.groupValues[1].trim())
        }
        Regex("(?:search|google|khujo)\\s+(?:for\\s+)?(.+)").find(body)?.let {
            val query = it.groupValues[1].trim()
            if (query.isNotBlank()) return JarvisCommand.SearchWeb(query)
        }

        Regex("(?:call|phone|dial)\\s+(.+)").find(body)?.let {
            val contact = it.groupValues[1].trim()
            if (contact.isNotBlank() && !contact.startsWith("whatsapp")) return JarvisCommand.PhoneCall(contact)
        }

        if (body.contains("flash") || body.contains("torch")) {
            val on = body.contains("on") || body.contains("chalu") || body.contains("start")
            val off = body.contains("off") || body.contains("band") || body.contains("stop")
            if (on && !off) return JarvisCommand.Flash(true)
            if (off && !on) return JarvisCommand.Flash(false)
        }

        Regex("volume\\s*(\\d{1,3})").find(body)?.let {
            val level = it.groupValues[1].toIntOrNull() ?: return@let
            return JarvisCommand.Volume(level.coerceIn(0, 100), false)
        }
        if (body.contains("volume up") || body.contains("increase volume") || body.contains("volume bar") || body.contains("volume high")) {
            return JarvisCommand.Volume(0, true, 1)
        }
        if (body.contains("volume down") || body.contains("decrease volume") || body.contains("volume kom") || body.contains("volume low")) {
            return JarvisCommand.Volume(0, true, -1)
        }
        if (body.contains("mute") && body.contains("volume")) return JarvisCommand.Volume(0, false)

        Regex("brightness\\s*(\\d{1,3})").find(body)?.let {
            val level = it.groupValues[1].toIntOrNull() ?: return@let
            return JarvisCommand.Brightness(level.coerceIn(0, 100), false)
        }
        if (body.contains("brightness up") || body.contains("brighter") || body.contains("brightness high")) {
            return JarvisCommand.Brightness(0, true, 1)
        }
        if (body.contains("brightness down") || body.contains("dimmer") || body.contains("brightness low")) {
            return JarvisCommand.Brightness(0, true, -1)
        }

        Regex("(?:open|launch|start|khulo)\\s+(.+)").find(body)?.let {
            val name = it.groupValues[1].trim().substringBefore(" ").trim()
            val pkg = appPackages[name] ?: name.takeIf { value -> value.contains('.') }
            if (pkg != null) return JarvisCommand.OpenApp(pkg)
        }

        return null
    }

    private fun stripPoliteness(lower: String): String {
        var value = lower
        for (prefix in listOf("hey jarvis", "ok jarvis", "jarvis", "please", "plz")) {
            if (value.startsWith(prefix)) value = value.removePrefix(prefix).trim()
        }
        return value.trim().trimEnd('?', '!', '.')
    }
}

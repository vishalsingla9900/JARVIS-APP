package com.vishu.jarvis2

import java.net.URI

/** Converts display-oriented assistant text into concise, natural speech input. */
object VoiceText {
    fun forSpeech(raw: String): String {
        if (raw.isBlank()) return ""
        var text = raw
            .replace(Regex("(?s)[\\x60]{3}.*?[\\x60]{3}"), " code omitted ")
            .replace(Regex("\\[([^\\]]+)]\\((https?://[^)]+)\\)"), "\\$1")
            .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
            .replace(Regex("(?m)^\\s*[-*•]+\\s*"), "")
            .replace(Regex("[*_~\\x60]"), "")
        text = Regex("(?i)https?://[^\\s<>]+").replace(text) { match ->
            val host = try { URI(match.value.trimEnd('.', ',', ')', ']')).host } catch (_: Exception) { null }
            host?.removePrefix("www.")?.replace(".", " dot ") ?: "link"
        }
        return text.replace(Regex("[<>]"), " ").replace(Regex("\\s+"), " ").trim()
    }
}

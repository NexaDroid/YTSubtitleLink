package com.ytsub.downloader.core

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Extracts a YouTube 11-character video ID from standard URLs, short links,
 * Shorts, Live, Embed, Music URLs, raw IDs, or text shared from the YouTube app.
 */
object YouTubeUrlParser {

    private val VIDEO_ID_REGEX = Regex("^[a-zA-Z0-9_-]{11}$")
    private val URL_IN_TEXT_REGEX = Regex("https?://[^\\s\"'<>]+")
    private val PATH_PREFIXES = listOf("/shorts/", "/embed/", "/live/", "/v/", "/e/")

    fun extractVideoId(input: String?): String? {
        if (input.isNullOrBlank()) return null
        val trimmed = input.trim()

        // Direct 11-character video ID
        if (VIDEO_ID_REGEX.matches(trimmed)) {
            return trimmed
        }

        // First look for URLs embedded in shared text (e.g. "Title https://youtu.be/...")
        val urls = URL_IN_TEXT_REGEX.findAll(trimmed).map { it.value }.toList()
        if (urls.isNotEmpty()) {
            for (rawUrl in urls) {
                parseFromUrl(rawUrl)?.let { return it }
            }
            return null
        }

        // Handle scheme-less URLs like "youtu.be/dQw4w9WgXcQ" or "youtube.com/watch?v=..."
        if (trimmed.contains("youtu.be/", ignoreCase = true) ||
            trimmed.contains("youtube.com/", ignoreCase = true) ||
            trimmed.contains("youtube-nocookie.com/", ignoreCase = true)
        ) {
            return parseFromUrl("https://$trimmed")
        }

        return null
    }

    fun normalizeWatchUrl(videoId: String): String =
        "https://www.youtube.com/watch?v=$videoId"

    fun thumbnailUrl(videoId: String): String =
        "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    private fun parseFromUrl(rawUrl: String): String? {
        val cleaned = rawUrl.trimEnd('.', ',', ')', ']', ';', '!', '?')
        val uri = try {
            URI(cleaned)
        } catch (_: Exception) {
            return null
        }

        val host = uri.host?.lowercase() ?: return null
        val isYouTubeShort = host == "youtu.be" || host.endsWith(".youtu.be")
        val isYouTubeHost = host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" ||
            host.endsWith(".youtube-nocookie.com")

        if (!isYouTubeShort && !isYouTubeHost) return null

        val path = uri.rawPath ?: ""

        if (isYouTubeShort) {
            val candidate = path.trim('/').substringBefore('/').substringBefore('?')
            return candidate.takeIf { VIDEO_ID_REGEX.matches(it) }
        }

        // Check ?v= query parameter (including /watch and /attribution_link?u=...)
        val queryParams = parseQueryParams(uri.rawQuery)
        queryParams["v"]?.takeIf { VIDEO_ID_REGEX.matches(it) }?.let { return it }

        // Handle attribution_link where nested watch URL is inside ?u=...
        queryParams["u"]?.let { nested ->
            val nestedUri = if (nested.startsWith("/")) "https://www.youtube.com$nested" else nested
            parseFromUrl(nestedUri)?.let { return it }
        }

        // Handle /shorts/<id>, /live/<id>, /embed/<id>, /v/<id>
        for (prefix in PATH_PREFIXES) {
            if (path.startsWith(prefix)) {
                val candidate = path.removePrefix(prefix).substringBefore('/').substringBefore('?')
                if (VIDEO_ID_REGEX.matches(candidate)) return candidate
            }
        }

        return null
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val key = decode(pair.substring(0, idx))
            val value = decode(pair.substring(idx + 1))
            if (key !in result) {
                result[key] = value
            }
        }
        return result
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    } catch (_: Exception) {
        value
    }
}

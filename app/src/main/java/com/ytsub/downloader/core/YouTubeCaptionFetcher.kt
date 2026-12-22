package com.ytsub.downloader.core

import com.ytsub.downloader.model.CaptionTrack
import com.ytsub.downloader.model.TranslationLanguage
import com.ytsub.downloader.model.VideoCaptionsResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Fetches YouTube video metadata and subtitle/caption tracks directly from YouTube's
 * player endpoints (InnerTube Android client first, then watch-page HTML fallback).
 */
object YouTubeCaptionFetcher {

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 20_000

    private const val ANDROID_USER_AGENT =
        "com.google.android.youtube/20.10.38 (Linux; U; Android 15; en_US) gzip"
    private const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private const val INNERTUBE_PLAYER_URL =
        "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"

    class CaptionFetchException(message: String, cause: Throwable? = null) : IOException(message, cause)

    fun fetchVideoCaptions(videoId: String): VideoCaptionsResult {
        var lastError: String?
        var metadataCandidate: VideoCaptionsResult? = null

        // Strategy 1: InnerTube ANDROID client (returns clean unencrypted timedtext baseUrls)
        try {
            val responseJson = postInnerTubePlayer(videoId)
            val parsed = parsePlayerResponse(videoId, responseJson, source = "InnerTube Android")
            if (parsed.tracks.isNotEmpty()) {
                return parsed
            }
            metadataCandidate = parsed
            lastError = extractPlayabilityError(responseJson)
        } catch (e: Exception) {
            lastError = e.message
        }

        // Strategy 2: Watch page HTML ytInitialPlayerResponse fallback
        try {
            val html = httpGet(
                url = "https://www.youtube.com/watch?v=$videoId&hl=en&bpctr=9999999999&has_verified=1",
                userAgent = DESKTOP_USER_AGENT,
                extraHeaders = mapOf(
                    "Accept-Language" to "en-US,en;q=0.9",
                    "Cookie" to "CONSENT=YES+cb.20240101-17-p0.en+FX+917"
                )
            )
            val playerJsonText = extractJsonObjectAfterMarker(html, "ytInitialPlayerResponse =")
                ?: extractJsonObjectAfterMarker(html, "ytInitialPlayerResponse=")
                ?: throw CaptionFetchException("Could not find player data on the YouTube page.")

            val parsed = parsePlayerResponse(videoId, playerJsonText, source = "Watch Page")
            if (parsed.tracks.isNotEmpty()) {
                return parsed
            }
            if (metadataCandidate == null || metadataCandidate.title == videoId) {
                metadataCandidate = parsed
            }
            val htmlPlayability = extractPlayabilityError(playerJsonText)
            if (!htmlPlayability.isNullOrBlank()) {
                lastError = htmlPlayability
            }
        } catch (e: Exception) {
            if (lastError.isNullOrBlank()) {
                lastError = e.message
            }
        }

        // Return video info with empty track list if video exists but has no subtitles
        if (metadataCandidate != null && metadataCandidate.title.isNotBlank()) {
            return metadataCandidate
        }

        throw CaptionFetchException(
            lastError?.takeIf { it.isNotBlank() }
                ?: "Unable to fetch subtitles. Check your internet connection and verify the video URL."
        )
    }

    fun downloadSubtitlePayload(
        track: CaptionTrack,
        preferredFmt: String,
        translateToLang: String? = null
    ): String {
        val candidates = ArrayList<String>()
        candidates.add(SubtitleLinkBuilder.buildFetchUrl(track, preferredFmt, translateToLang))
        if (preferredFmt != "json3") {
            candidates.add(SubtitleLinkBuilder.buildFetchUrl(track, "json3", translateToLang))
        }
        if (preferredFmt != "vtt") {
            candidates.add(SubtitleLinkBuilder.buildFetchUrl(track, "vtt", translateToLang))
        }
        candidates.add(SubtitleLinkBuilder.buildFetchUrl(track, "", translateToLang))

        var lastException: Exception? = null
        for (url in candidates.distinct()) {
            try {
                val body = httpGet(
                    url = url,
                    userAgent = DESKTOP_USER_AGENT,
                    extraHeaders = mapOf("Accept-Language" to "en-US,en;q=0.9")
                )
                if (body.isNotBlank()) {
                    return body
                }
            } catch (e: Exception) {
                lastException = e
            }
        }

        throw CaptionFetchException(
            "YouTube returned an empty subtitle file for ${track.displayLabel}.",
            lastException
        )
    }

    fun downloadBytes(url: String): ByteArray {
        val connection = openConnection(url, DESKTOP_USER_AGENT, emptyMap())
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    fun parsePlayerResponse(
        videoId: String,
        playerJsonText: String,
        source: String
    ): VideoCaptionsResult {
        val root = JSONObject(playerJsonText)
        val details = root.optJSONObject("videoDetails")

        val title = details?.optString("title").orEmpty().ifBlank { "YouTube Video ($videoId)" }
        val author = details?.optString("author").orEmpty().ifBlank { "Unknown channel" }
        val durationSeconds = details?.optString("lengthSeconds")?.toLongOrNull() ?: 0L

        val thumbnails = details?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val thumbUrl = pickBestThumbnail(thumbnails) ?: YouTubeUrlParser.thumbnailUrl(videoId)

        val renderer = root
            .optJSONObject("captions")
            ?.optJSONObject("playerCaptionsTracklistRenderer")

        val tracks = parseCaptionTracks(renderer?.optJSONArray("captionTracks"))
        val translationLanguages = parseTranslationLanguages(renderer?.optJSONArray("translationLanguages"))

        return VideoCaptionsResult(
            videoId = videoId,
            title = title,
            author = author,
            durationSeconds = durationSeconds,
            thumbnailUrl = thumbUrl,
            tracks = tracks,
            translationLanguages = translationLanguages,
            sourceUsed = source
        )
    }

    private fun parseCaptionTracks(array: JSONArray?): List<CaptionTrack> {
        if (array == null) return emptyList()
        val tracks = ArrayList<CaptionTrack>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val baseUrl = obj.optString("baseUrl").replace("\\u0026", "&").trim()
            if (baseUrl.isEmpty()) continue
            val langCode = obj.optString("languageCode").ifBlank { "und" }
            val name = extractTextField(obj.optJSONObject("name")).ifBlank { langCode.uppercase() }
            val kind = obj.optString("kind")
            val isTranslatable = obj.optBoolean("isTranslatable", false)
            val vssId = obj.optString("vssId")
            tracks.add(
                CaptionTrack(
                    baseUrl = baseUrl,
                    languageCode = langCode,
                    name = name,
                    kind = kind,
                    isTranslatable = isTranslatable,
                    vssId = vssId
                )
            )
        }
        // Manual tracks first, then auto-generated tracks; sorted alphabetically within each group
        return tracks.sortedWith(
            compareBy<CaptionTrack> { it.isAutoGenerated }
                .thenBy { it.name.lowercase() }
        )
    }

    private fun parseTranslationLanguages(array: JSONArray?): List<TranslationLanguage> {
        if (array == null) return emptyList()
        val languages = ArrayList<TranslationLanguage>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val code = obj.optString("languageCode").trim()
            if (code.isEmpty()) continue
            val name = extractTextField(obj.optJSONObject("languageName")).ifBlank { code }
            languages.add(TranslationLanguage(code, name))
        }
        return languages.sortedBy { it.name.lowercase() }
    }

    private fun extractTextField(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText")
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        return buildString {
            for (i in 0 until runs.length()) {
                append(runs.optJSONObject(i)?.optString("text").orEmpty())
            }
        }.trim()
    }

    private fun pickBestThumbnail(thumbnails: JSONArray?): String? {
        if (thumbnails == null || thumbnails.length() == 0) return null
        var bestUrl: String? = null
        var bestWidth = 0
        for (i in 0 until thumbnails.length()) {
            val t = thumbnails.optJSONObject(i) ?: continue
            val url = t.optString("url")
            val width = t.optInt("width", 0)
            if (url.startsWith("https://") && width >= bestWidth && width <= 1280) {
                bestUrl = url
                bestWidth = width
            }
        }
        return bestUrl ?: thumbnails.optJSONObject(thumbnails.length() - 1)?.optString("url")
            ?.takeIf { it.isNotBlank() }
    }

    private fun extractPlayabilityError(playerJsonText: String): String? {
        return try {
            val statusObj = JSONObject(playerJsonText).optJSONObject("playabilityStatus") ?: return null
            val status = statusObj.optString("status")
            if (status.equals("OK", ignoreCase = true)) {
                null
            } else {
                statusObj.optString("reason").takeIf { it.isNotBlank() } ?: "Video status: $status"
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun extractJsonObjectAfterMarker(text: String, marker: String): String? {
        val markerIdx = text.indexOf(marker)
        if (markerIdx < 0) return null
        val startBrace = text.indexOf('{', markerIdx + marker.length)
        if (startBrace < 0) return null

        var depth = 0
        var inString = false
        var escaped = false
        for (i in startBrace until text.length) {
            val ch = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return text.substring(startBrace, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun postInnerTubePlayer(videoId: String): String {
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "ANDROID")
                    put("clientVersion", "20.10.38")
                    put("androidSdkVersion", 35)
                    put("hl", "en")
                    put("gl", "US")
                })
            })
        }.toString()

        val conn = openConnection(
            url = INNERTUBE_PLAYER_URL,
            userAgent = ANDROID_USER_AGENT,
            extraHeaders = mapOf(
                "Content-Type" to "application/json",
                "X-YouTube-Client-Name" to "3",
                "X-YouTube-Client-Version" to "20.10.38"
            )
        )
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(payload)
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val response = stream?.let { readStreamUtf8(it) }.orEmpty()
            if (code !in 200..299) {
                throw CaptionFetchException("YouTube API returned HTTP $code.")
            }
            return response
        } finally {
            conn.disconnect()
        }
    }

    private fun httpGet(
        url: String,
        userAgent: String,
        extraHeaders: Map<String, String>
    ): String {
        val conn = openConnection(url, userAgent, extraHeaders)
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { readStreamUtf8(it) }.orEmpty()
            if (code !in 200..299) {
                throw CaptionFetchException("Request failed with HTTP $code.")
            }
            return body
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnection(
        url: String,
        userAgent: String,
        extraHeaders: Map<String, String>
    ): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = READ_TIMEOUT_MS
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", userAgent)
        for ((k, v) in extraHeaders) {
            conn.setRequestProperty(k, v)
        }
        return conn
    }

    private fun readStreamUtf8(stream: java.io.InputStream): String {
        return BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
    }
}

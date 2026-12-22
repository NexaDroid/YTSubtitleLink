package com.ytsub.downloader.core

import com.ytsub.downloader.model.SubtitleFormat
import org.json.JSONObject

/**
 * Converts YouTube timedtext responses (JSON3, SRV1/XML, SRV3/XML, VTT)
 * into clean SRT, WebVTT, plain TXT (with or without timestamps), JSON3, or XML.
 */
object SubtitleConverter {

    data class Cue(
        val startMs: Long,
        val endMs: Long,
        val text: String
    )

    fun convert(
        rawPayload: String,
        targetFormat: SubtitleFormat,
        includeTimestampsInTxt: Boolean = true
    ): String {
        val trimmed = rawPayload.trim()
        if (trimmed.isEmpty()) return ""

        // If user asked for raw JSON3 or XML and payload already matches, return directly.
        if (targetFormat == SubtitleFormat.JSON3 && trimmed.startsWith("{")) {
            return trimmed
        }
        if (targetFormat == SubtitleFormat.XML && trimmed.startsWith("<")) {
            return trimmed
        }
        if (targetFormat == SubtitleFormat.VTT && trimmed.startsWith("WEBVTT")) {
            return trimmed
        }

        val cues = parseCues(trimmed)
        if (cues.isEmpty()) {
            // Fall back to returning raw payload rather than silently dropping data
            return trimmed
        }

        return when (targetFormat) {
            SubtitleFormat.SRT -> toSrt(cues)
            SubtitleFormat.VTT -> toVtt(cues)
            SubtitleFormat.TXT -> toTxt(cues, includeTimestampsInTxt)
            SubtitleFormat.JSON3 -> trimmed
            SubtitleFormat.XML -> toXml(cues)
        }
    }

    fun parseCues(rawPayload: String): List<Cue> {
        val trimmed = rawPayload.trim()
        if (trimmed.isEmpty()) return emptyList()
        return when {
            trimmed.startsWith("{") -> parseJson3(trimmed)
            trimmed.startsWith("<") -> parseXml(trimmed)
            trimmed.startsWith("WEBVTT") -> parseVtt(trimmed)
            else -> emptyList()
        }
    }

    fun parseJson3(jsonText: String): List<Cue> {
        val root = try {
            JSONObject(jsonText)
        } catch (_: Exception) {
            return emptyList()
        }
        val events = root.optJSONArray("events") ?: return emptyList()
        val rawCues = ArrayList<Cue>(events.length())

        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            val segs = event.optJSONArray("segs") ?: continue
            val textBuilder = StringBuilder()
            for (j in 0 until segs.length()) {
                val seg = segs.optJSONObject(j) ?: continue
                textBuilder.append(seg.optString("utf8", ""))
            }
            val cleanedText = normalizeCueText(textBuilder.toString())
            if (cleanedText.isEmpty()) continue

            val startMs = event.optLong("tStartMs", 0L).coerceAtLeast(0L)
            val durationMs = event.optLong("dDurationMs", 0L).coerceAtLeast(0L)
            val endMs = if (durationMs > 0L) startMs + durationMs else startMs + 2500L
            rawCues.add(Cue(startMs, endMs, cleanedText))
        }

        return fixOverlappingEndTimes(rawCues)
    }

    fun parseXml(xmlText: String): List<Cue> {
        val cues = ArrayList<Cue>()

        // srv1 format: <text start="1.23" dur="2.50">Hello &amp; world</text>
        val textTagRegex = Regex(
            "<text\\s+([^>]*)>(.*?)</text>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        for (match in textTagRegex.findAll(xmlText)) {
            val attrs = match.groupValues[1]
            val body = match.groupValues[2]
            val startSec = extractAttr(attrs, "start")?.toDoubleOrNull() ?: continue
            val durSec = extractAttr(attrs, "dur")?.toDoubleOrNull() ?: 2.5
            val text = normalizeCueText(stripTagsAndDecode(body))
            if (text.isEmpty()) continue
            val startMs = (startSec * 1000.0).toLong().coerceAtLeast(0L)
            val endMs = startMs + (durSec * 1000.0).toLong().coerceAtLeast(500L)
            cues.add(Cue(startMs, endMs, text))
        }

        if (cues.isNotEmpty()) return fixOverlappingEndTimes(cues)

        // srv3 format: <p t="1230" d="2500"><s>Hello</s><s> world</s></p>
        val pTagRegex = Regex(
            "<p\\s+([^>]*)>(.*?)</p>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        for (match in pTagRegex.findAll(xmlText)) {
            val attrs = match.groupValues[1]
            val body = match.groupValues[2]
            val startMs = extractAttr(attrs, "t")?.toLongOrNull() ?: continue
            val durMs = extractAttr(attrs, "d")?.toLongOrNull() ?: 2500L
            val text = normalizeCueText(stripTagsAndDecode(body))
            if (text.isEmpty()) continue
            cues.add(Cue(startMs.coerceAtLeast(0L), (startMs + durMs).coerceAtLeast(startMs + 500L), text))
        }

        return fixOverlappingEndTimes(cues)
    }

    fun parseVtt(vttText: String): List<Cue> {
        val cues = ArrayList<Cue>()
        val lines = vttText.replace("\r\n", "\n").split('\n')
        val timeLineRegex = Regex(
            "((?:\\d{2}:)?\\d{2}:\\d{2}\\.\\d{3})\\s*-->\\s*((?:\\d{2}:)?\\d{2}:\\d{2}\\.\\d{3})"
        )
        var i = 0
        while (i < lines.size) {
            val match = timeLineRegex.find(lines[i])
            if (match != null) {
                val startMs = parseTimestampMs(match.groupValues[1])
                val endMs = parseTimestampMs(match.groupValues[2])
                val textLines = ArrayList<String>()
                i++
                while (i < lines.size && lines[i].isNotBlank()) {
                    textLines.add(stripTagsAndDecode(lines[i]))
                    i++
                }
                val text = normalizeCueText(textLines.joinToString("\n"))
                if (text.isNotEmpty()) {
                    cues.add(Cue(startMs, maxOf(endMs, startMs + 500L), text))
                }
            } else {
                i++
            }
        }
        return cues
    }

    fun toSrt(cues: List<Cue>): String {
        val sb = StringBuilder()
        cues.forEachIndexed { index, cue ->
            if (index > 0) sb.append("\n\n")
            sb.append(index + 1).append('\n')
            sb.append(formatTimestamp(cue.startMs, ','))
                .append(" --> ")
                .append(formatTimestamp(cue.endMs, ','))
                .append('\n')
            sb.append(cue.text)
        }
        sb.append('\n')
        return sb.toString()
    }

    fun toVtt(cues: List<Cue>): String {
        val sb = StringBuilder("WEBVTT\n\n")
        cues.forEachIndexed { index, cue ->
            if (index > 0) sb.append("\n\n")
            sb.append(formatTimestamp(cue.startMs, '.'))
                .append(" --> ")
                .append(formatTimestamp(cue.endMs, '.'))
                .append('\n')
            sb.append(cue.text)
        }
        sb.append('\n')
        return sb.toString()
    }

    fun toTxt(cues: List<Cue>, includeTimestamps: Boolean): String {
        return buildString {
            cues.forEachIndexed { index, cue ->
                if (index > 0) append('\n')
                if (includeTimestamps) {
                    append('[')
                    append(formatShortTimestamp(cue.startMs))
                    append("] ")
                }
                append(cue.text.replace('\n', ' '))
            }
            append('\n')
        }
    }

    fun toXml(cues: List<Cue>): String {
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\" ?>\n<transcript>\n")
            for (cue in cues) {
                val startSec = String.format(java.util.Locale.US, "%.3f", cue.startMs / 1000.0)
                val durSec = String.format(
                    java.util.Locale.US,
                    "%.3f",
                    (cue.endMs - cue.startMs).coerceAtLeast(100L) / 1000.0
                )
                append("  <text start=\"").append(startSec).append("\" dur=\"").append(durSec).append("\">")
                append(escapeXml(cue.text))
                append("</text>\n")
            }
            append("</transcript>\n")
        }
    }

    fun formatTimestamp(ms: Long, decimalSeparator: Char): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000
        val minutes = (safe % 3_600_000) / 60_000
        val seconds = (safe % 60_000) / 1_000
        val millis = safe % 1_000
        return String.format(
            java.util.Locale.US,
            "%02d:%02d:%02d%c%03d",
            hours,
            minutes,
            seconds,
            decimalSeparator,
            millis
        )
    }

    fun formatShortTimestamp(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L)) / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatDuration(seconds: Long): String {
        if (seconds <= 0) return ""
        return formatShortTimestamp(seconds * 1000L)
    }

    private fun parseTimestampMs(raw: String): Long {
        val parts = raw.trim().replace(',', '.').split(':')
        return when (parts.size) {
            3 -> {
                val h = parts[0].toLongOrNull() ?: 0L
                val m = parts[1].toLongOrNull() ?: 0L
                val secParts = parts[2].split('.')
                val s = secParts[0].toLongOrNull() ?: 0L
                val ms = secParts.getOrNull(1)?.padEnd(3, '0')?.take(3)?.toLongOrNull() ?: 0L
                h * 3_600_000L + m * 60_000L + s * 1_000L + ms
            }
            2 -> {
                val m = parts[0].toLongOrNull() ?: 0L
                val secParts = parts[1].split('.')
                val s = secParts[0].toLongOrNull() ?: 0L
                val ms = secParts.getOrNull(1)?.padEnd(3, '0')?.take(3)?.toLongOrNull() ?: 0L
                m * 60_000L + s * 1_000L + ms
            }
            else -> 0L
        }
    }

    private fun fixOverlappingEndTimes(cues: List<Cue>): List<Cue> {
        if (cues.size <= 1) return cues
        val out = ArrayList<Cue>(cues.size)
        for (i in cues.indices) {
            val current = cues[i]
            val next = cues.getOrNull(i + 1)
            val end = if (next != null && current.endMs > next.startMs && next.startMs > current.startMs) {
                next.startMs
            } else {
                maxOf(current.endMs, current.startMs + 200L)
            }
            out.add(current.copy(endMs = end))
        }
        return out
    }

    private fun extractAttr(attrs: String, name: String): String? {
        val regex = Regex("""\b$name\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
        return regex.find(attrs)?.groupValues?.get(1)
    }

    private fun stripTagsAndDecode(raw: String): String {
        val noTags = raw
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
        return decodeHtmlEntities(noTags)
    }

    private fun normalizeCueText(raw: String): String {
        val normalizedLines = raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .map { line -> line.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
            .filter { it.isNotEmpty() }
        return normalizedLines.joinToString("\n").trim()
    }

    fun decodeHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        var result = input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")

        result = Regex("&#(\\d+);").replace(result) { match ->
            val code = match.groupValues[1].toIntOrNull()
            if (code != null && code in 1..0x10FFFF) {
                String(Character.toChars(code))
            } else {
                match.value
            }
        }
        result = Regex("&#x([0-9a-fA-F]+);").replace(result) { match ->
            val code = match.groupValues[1].toIntOrNull(16)
            if (code != null && code in 1..0x10FFFF) {
                String(Character.toChars(code))
            } else {
                match.value
            }
        }
        return result
    }

    private fun escapeXml(input: String): String {
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}

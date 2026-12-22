package com.ytsub.downloader.core

import com.ytsub.downloader.model.CaptionTrack
import com.ytsub.downloader.model.VideoCaptionsResult

/**
 * Formats YouTube subtitle cues into compact, structured prompts ready to paste or share
 * with AI assistants (ChatGPT, Gemini, Claude) for video editing, highlight selection,
 * viral Shorts/Reels cutting, rough-cut cleanup, and chapter generation.
 */
object AiEditingPromptBuilder {

    enum class EditingPreset(
        val id: String,
        val shortLabel: String,
        val title: String
    ) {
        VIRAL_SHORTS("shorts", "Shorts / Reels", "Viral Shorts & Reels Clips"),
        BEST_HIGHLIGHTS("highlights", "Highlights", "Best Highlights & Moments"),
        ROUGH_CUT("rough_cut", "Rough Cut", "Remove Fillers & Boring Parts"),
        CHAPTERS("chapters", "Chapters", "YouTube Chapters & Outline"),
        CUSTOM("custom", "Custom", "Custom AI Editing Prompt")
    }

    enum class ClipLength(val label: String, val instruction: String) {
        SHORT_15_30("15–30s", "15 to 30 seconds each"),
        STANDARD_30_60("30–60s", "30 to 60 seconds each"),
        MEDIUM_60_120("1–2 min", "60 to 120 seconds each"),
        ANY("Any length", "any natural length that preserves the full idea")
    }

    enum class OutputLanguage(val label: String, val instruction: String) {
        AUTO("Auto", "Reply in the same language as the transcript."),
        ENGLISH("English", "Reply in clear English."),
        HINDI("Hindi", "Reply in Hindi (Devanagari script)."),
        HINGLISH("Hinglish", "Reply in Hinglish (Hindi written in Roman/English letters).")
    }

    data class PromptOptions(
        val preset: EditingPreset = EditingPreset.VIRAL_SHORTS,
        val clipCount: Int = 5,
        val clipLength: ClipLength = ClipLength.STANDARD_30_60,
        val outputLanguage: OutputLanguage = OutputLanguage.HINGLISH,
        val customInstruction: String = "",
        val groupCues: Boolean = true,
        val includeVideoUrl: Boolean = true
    )

    /**
     * Merges short, fragmented YouTube caption lines into cleaner readable blocks
     * while preserving exact start/end timestamps so AI picks accurate cut points.
     */
    fun groupCues(
        cues: List<SubtitleConverter.Cue>,
        maxBlockMs: Long = 12_000L,
        maxGapMs: Long = 2_500L,
        maxChars: Int = 220
    ): List<SubtitleConverter.Cue> {
        if (cues.size <= 1) return cues

        val grouped = ArrayList<SubtitleConverter.Cue>()
        var blockStart = cues[0].startMs
        var blockEnd = cues[0].endMs
        val blockText = StringBuilder(cues[0].text.replace('\n', ' ').trim())

        fun flush() {
            val text = blockText.toString().replace(Regex("\\s+"), " ").trim()
            if (text.isNotEmpty()) {
                grouped.add(SubtitleConverter.Cue(blockStart, blockEnd, text))
            }
            blockText.clear()
        }

        for (i in 1 until cues.size) {
            val next = cues[i]
            val cleanNext = next.text.replace('\n', ' ').trim()
            if (cleanNext.isEmpty()) continue

            val gap = next.startMs - blockEnd
            val currentDuration = blockEnd - blockStart
            val projectedDuration = next.endMs - blockStart
            val projectedLength = blockText.length + 1 + cleanNext.length
            val endsSentence = blockText.isNotEmpty() && isSentenceEnd(blockText.last())

            val shouldSplit = gap > maxGapMs ||
                projectedDuration > maxBlockMs ||
                projectedLength > maxChars ||
                (endsSentence && currentDuration >= 5_000L)

            if (shouldSplit) {
                flush()
                blockStart = next.startMs
                blockEnd = next.endMs
                blockText.append(cleanNext)
            } else {
                if (blockText.isNotEmpty()) blockText.append(' ')
                blockText.append(cleanNext)
                blockEnd = maxOf(blockEnd, next.endMs)
            }
        }
        flush()

        return grouped
    }

    fun buildPrompt(
        video: VideoCaptionsResult,
        track: CaptionTrack,
        rawCues: List<SubtitleConverter.Cue>,
        options: PromptOptions,
        translateToLang: String? = null
    ): String {
        val cues = if (options.groupCues) groupCues(rawCues) else rawCues
        val duration = SubtitleConverter.formatDuration(video.durationSeconds).ifBlank { "Unknown" }
        val langLabel = if (!translateToLang.isNullOrBlank() &&
            !translateToLang.equals(track.languageCode, ignoreCase = true)
        ) {
            "${track.displayLabel} -> $translateToLang"
        } else {
            track.displayLabel
        }

        return buildString {
            appendLine(buildTaskInstructions(options))
            appendLine()
            appendLine("Language rule: ${options.outputLanguage.instruction}")
            appendLine("Use ONLY exact timestamps that appear in the transcript below. Do not invent timestamps.")
            appendLine()
            appendLine("## Video Info")
            appendLine("- Title: ${video.title}")
            appendLine("- Channel: ${video.author}")
            appendLine("- Duration: $duration")
            appendLine("- Subtitle Track: $langLabel")
            if (options.includeVideoUrl) {
                appendLine("- URL: ${YouTubeUrlParser.normalizeWatchUrl(video.videoId)}")
            }
            appendLine()
            appendLine("## Timestamped Transcript")
            if (cues.isEmpty()) {
                appendLine("(No subtitle cues found.)")
            } else {
                for (cue in cues) {
                    val start = SubtitleConverter.formatShortTimestamp(cue.startMs)
                    val end = SubtitleConverter.formatShortTimestamp(cue.endMs)
                    appendLine("[$start - $end] ${cue.text.replace('\n', ' ')}")
                }
            }
        }.trimEnd() + "\n"
    }

    private fun buildTaskInstructions(options: PromptOptions): String {
        val count = options.clipCount.coerceIn(1, 20)
        val length = options.clipLength.instruction

        return when (options.preset) {
            EditingPreset.VIRAL_SHORTS -> """
                You are an expert short-form video editor. Analyze the timestamped transcript below and pick the TOP $count best viral Shorts / Reels clips ($length) that can stand alone and hook viewers immediately.

                For each clip, provide:
                1. **Clip # & Catchy Hook Title**
                2. **Exact Time Range:** `MM:SS - MM:SS` (plus total duration)
                3. **Opening Hook Line:** exact first line to start the cut on
                4. **Why It Works:** emotional punch, curiosity, value, humor, or bold claim
                5. **Editing Notes:** suggested on-screen caption text, b-roll/zoom cue, and where to cut cleanly
                6. **Score:** Hook/Retention score out of 10
            """.trimIndent()

            EditingPreset.BEST_HIGHLIGHTS -> """
                You are a senior video editor. Read the timestamped transcript below and find the TOP $count best, most engaging moments/highlights ($length) for a highlight reel or promo teaser.

                For each highlight, provide:
                1. **Moment # & Label**
                2. **Exact Time Range:** `MM:SS - MM:SS`
                3. **Key Quote / Line**
                4. **Why Keep It:** what makes this part valuable or memorable
                5. **Suggested Use:** intro hook, highlight reel, teaser, or pull-quote
                6. **Rating:** Engagement score out of 10
            """.trimIndent()

            EditingPreset.ROUGH_CUT -> """
                You are a professional video editor creating a tight rough cut. Analyze the timestamped transcript below and identify:
                1. **Parts to CUT (Remove):** repetition, filler talk, off-topic tangents, weak intros, or slow sections — with exact `MM:SS - MM:SS` ranges and short reason.
                2. **Parts to KEEP (Best Core):** the strongest segments in order with exact `MM:SS - MM:SS` ranges.
                3. **Tightest Intro Hook:** which moment (`MM:SS - MM:SS`) could be moved to the very start (0:00) to boost retention.
                4. **Pacing Summary:** estimated time saved and overall editing tips.
            """.trimIndent()

            EditingPreset.CHAPTERS -> """
                You are a YouTube strategist and editor. From the timestamped transcript below, create clean, well-structured YouTube chapters covering the entire video.

                Provide:
                1. **Copy-paste Chapter List** formatted strictly as:
                   `00:00 Intro / Title`
                2. **Strongest Hook Segment** to tease in the first 10 seconds (`MM:SS - MM:SS`).
                3. **3–5 Key Takeaways** editors can highlight with on-screen text graphics.
            """.trimIndent()

            EditingPreset.CUSTOM -> {
                val custom = options.customInstruction.trim().ifBlank {
                    "Find the best parts of this video for editing, with exact start/end timestamps and brief editing suggestions."
                }
                """
                You are a helpful video editor assistant. Follow this exact request using the timestamped transcript below:

                $custom

                Include exact `MM:SS - MM:SS` timestamps for every moment you reference.
                """.trimIndent()
            }
        }
    }

    fun buildFileName(
        videoTitle: String,
        track: CaptionTrack,
        preset: EditingPreset
    ): String {
        val safeTitle = SubtitleLinkBuilder.sanitizeFileName(videoTitle)
            .ifBlank { "youtube_video" }
            .take(48)
        val safeLang = SubtitleLinkBuilder.sanitizeFileName(track.languageCode).ifBlank { "sub" }
        return "$safeTitle [AI-${preset.id}-$safeLang].txt"
    }

    fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        // Rough cross-script heuristic (~4 chars/token for Latin, slightly tighter for Devanagari)
        val nonAscii = text.count { it.code > 127 }
        val ascii = text.length - nonAscii
        return ((ascii / 4.0) + (nonAscii / 1.8)).toInt().coerceAtLeast(1)
    }

    private fun isSentenceEnd(ch: Char): Boolean =
        ch == '.' || ch == '?' || ch == '!' || ch == '।'
}

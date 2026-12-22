package com.ytsub.downloader

import com.ytsub.downloader.core.AiEditingPromptBuilder
import com.ytsub.downloader.core.SubtitleConverter
import com.ytsub.downloader.model.CaptionTrack
import com.ytsub.downloader.model.VideoCaptionsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEditingPromptBuilderTest {

    private val sampleVideo = VideoCaptionsResult(
        videoId = "dQw4w9WgXcQ",
        title = "How I Edit Viral Reels",
        author = "Creator Lab",
        durationSeconds = 420,
        thumbnailUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
        tracks = emptyList(),
        translationLanguages = emptyList(),
        sourceUsed = "InnerTube Android"
    )

    private val sampleTrack = CaptionTrack(
        baseUrl = "https://www.youtube.com/api/timedtext?v=dQw4w9WgXcQ&lang=hi",
        languageCode = "hi",
        name = "Hindi"
    )

    @Test
    fun groupsShortFragmentedCuesIntoCleanBlocks() {
        val cues = listOf(
            SubtitleConverter.Cue(0, 2_000, "Hey guys"),
            SubtitleConverter.Cue(2_000, 4_500, "today we are editing"),
            SubtitleConverter.Cue(4_500, 6_500, "a viral reel."),
            SubtitleConverter.Cue(6_500, 9_000, "First tip is pacing."),
            SubtitleConverter.Cue(15_000, 17_000, "After a long pause.")
        )

        val grouped = AiEditingPromptBuilder.groupCues(cues)

        assertEquals(3, grouped.size)
        assertEquals(0L, grouped[0].startMs)
        assertEquals(6_500L, grouped[0].endMs)
        assertEquals("Hey guys today we are editing a viral reel.", grouped[0].text)
        assertEquals("First tip is pacing.", grouped[1].text)
        assertEquals("After a long pause.", grouped[2].text)
    }

    @Test
    fun splitsOnDevanagariSentenceEndAfterFiveSeconds() {
        val cues = listOf(
            SubtitleConverter.Cue(0, 3_000, "यह बहुत ज़रूरी टिप है"),
            SubtitleConverter.Cue(3_000, 6_000, "ध्यान से सुनो।"),
            SubtitleConverter.Cue(6_000, 9_000, "अब अगला हिस्सा देखें।")
        )

        val grouped = AiEditingPromptBuilder.groupCues(cues)

        assertEquals(2, grouped.size)
        assertEquals("यह बहुत ज़रूरी टिप है ध्यान से सुनो।", grouped[0].text)
        assertEquals("अब अगला हिस्सा देखें।", grouped[1].text)
    }

    @Test
    fun buildsViralShortsPromptWithMetadataAndHinglishRule() {
        val cues = listOf(
            SubtitleConverter.Cue(10_000, 14_000, "Stop scrolling right now!"),
            SubtitleConverter.Cue(14_000, 18_000, "Here is the editing secret.")
        )
        val prompt = AiEditingPromptBuilder.buildPrompt(
            video = sampleVideo,
            track = sampleTrack,
            rawCues = cues,
            options = AiEditingPromptBuilder.PromptOptions(
                preset = AiEditingPromptBuilder.EditingPreset.VIRAL_SHORTS,
                clipCount = 3,
                clipLength = AiEditingPromptBuilder.ClipLength.SHORT_15_30,
                outputLanguage = AiEditingPromptBuilder.OutputLanguage.HINGLISH,
                groupCues = true
            )
        )

        assertTrue(prompt.contains("TOP 3 best viral Shorts / Reels clips"))
        assertTrue(prompt.contains("15 to 30 seconds each"))
        assertTrue(prompt.contains("Hinglish"))
        assertTrue(prompt.contains("Title: How I Edit Viral Reels"))
        assertTrue(prompt.contains("Channel: Creator Lab"))
        assertTrue(prompt.contains("Duration: 07:00"))
        assertTrue(prompt.contains("[00:10 - 00:18] Stop scrolling right now! Here is the editing secret."))
        assertTrue(prompt.contains("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun buildsCustomPromptAndSafeFileName() {
        val cues = listOf(SubtitleConverter.Cue(0, 5_000, "Funny joke here"))
        val prompt = AiEditingPromptBuilder.buildPrompt(
            video = sampleVideo,
            track = sampleTrack,
            rawCues = cues,
            options = AiEditingPromptBuilder.PromptOptions(
                preset = AiEditingPromptBuilder.EditingPreset.CUSTOM,
                customInstruction = "Sirf funny moments nikalo",
                outputLanguage = AiEditingPromptBuilder.OutputLanguage.HINDI,
                groupCues = false
            )
        )

        assertTrue(prompt.contains("Sirf funny moments nikalo"))
        assertTrue(prompt.contains("Hindi (Devanagari script)"))
        assertTrue(prompt.contains("[00:00 - 00:05] Funny joke here"))

        val fileName = AiEditingPromptBuilder.buildFileName(
            videoTitle = "Best: Cuts/2026?",
            track = sampleTrack,
            preset = AiEditingPromptBuilder.EditingPreset.ROUGH_CUT
        )
        assertEquals("Best_ Cuts_2026_ [AI-rough_cut-hi].txt", fileName)
    }

    @Test
    fun estimatesTokensPositively() {
        val tokens = AiEditingPromptBuilder.estimateTokens("Hello world this is a test transcript.")
        assertTrue(tokens in 5..20)
        assertEquals(0, AiEditingPromptBuilder.estimateTokens("   "))
    }
}

package com.ytsub.downloader

import com.ytsub.downloader.core.SubtitleLinkBuilder
import com.ytsub.downloader.model.CaptionTrack
import com.ytsub.downloader.model.SubtitleFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleLinkBuilderTest {

    private val sampleTrack = CaptionTrack(
        baseUrl = "https://www.youtube.com/api/timedtext?v=dQw4w9WgXcQ\\u0026lang=en\\u0026fmt=srv3\\u0026tlang=fr",
        languageCode = "en",
        name = "English",
        kind = "",
        isTranslatable = true
    )

    @Test
    fun replacesExistingFmtAndTlangWithoutDuplicating() {
        val link = SubtitleLinkBuilder.buildDirectLink(
            track = sampleTrack,
            format = SubtitleFormat.VTT,
            translateToLang = "hi"
        )
        assertTrue(link.contains("v=dQw4w9WgXcQ"))
        assertTrue(link.contains("lang=en"))
        assertTrue(link.contains("fmt=vtt"))
        assertTrue(link.contains("tlang=hi"))
        assertFalse(link.contains("\\u0026"))
        assertFalse(link.contains("tlang=fr"))
        assertFalse(link.contains("fmt=srv3"))
    }

    @Test
    fun omitsTlangWhenTranslatingToSameLanguage() {
        val link = SubtitleLinkBuilder.buildDirectLink(
            track = sampleTrack,
            format = SubtitleFormat.JSON3,
            translateToLang = "en"
        )
        assertTrue(link.contains("fmt=json3"))
        assertFalse(link.contains("tlang="))
    }

    @Test
    fun buildsSafeFileName() {
        val autoTrack = sampleTrack.copy(kind = "asr", vssId = "a.en")
        val name = SubtitleLinkBuilder.buildFileName(
            videoTitle = "How to: Build/Run *Apps*?",
            track = autoTrack,
            format = SubtitleFormat.SRT,
            translateToLang = "es"
        )
        assertEquals("How to_ Build_Run _Apps_ [en-to-es-auto].srt", name)
    }
}

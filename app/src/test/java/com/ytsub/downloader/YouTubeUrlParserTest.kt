package com.ytsub.downloader

import com.ytsub.downloader.core.YouTubeUrlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeUrlParserTest {

    @Test
    fun extractsFromStandardWatchUrl() {
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeUrlParser.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeUrlParser.extractVideoId("https://m.youtube.com/watch?t=42&v=dQw4w9WgXcQ&feature=share")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeUrlParser.extractVideoId("https://music.youtube.com/watch?v=dQw4w9WgXcQ")
        )
    }

    @Test
    fun extractsFromShortShortsLiveAndEmbedUrls() {
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://youtu.be/dQw4w9WgXcQ?si=abc123"))
        assertEquals("abcDEF_1234", YouTubeUrlParser.extractVideoId("https://www.youtube.com/shorts/abcDEF_1234"))
        assertEquals("abcDEF-1234", YouTubeUrlParser.extractVideoId("https://www.youtube.com/live/abcDEF-1234?feature=share"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ"))
    }

    @Test
    fun extractsFromSharedTextAndSchemeLessUrls() {
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeUrlParser.extractVideoId("Check out this cool video: https://youtu.be/dQw4w9WgXcQ!")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeUrlParser.extractVideoId("youtu.be/dQw4w9WgXcQ")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeUrlParser.extractVideoId("  dQw4w9WgXcQ  ")
        )
    }

    @Test
    fun rejectsInvalidInputs() {
        assertNull(YouTubeUrlParser.extractVideoId(""))
        assertNull(YouTubeUrlParser.extractVideoId("   "))
        assertNull(YouTubeUrlParser.extractVideoId("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertNull(YouTubeUrlParser.extractVideoId("not-a-valid-id"))
        assertNull(YouTubeUrlParser.extractVideoId("https://www.youtube.com/channel/UC123456"))
    }
}

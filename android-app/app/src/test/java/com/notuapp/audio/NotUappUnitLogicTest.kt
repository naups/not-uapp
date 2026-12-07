package com.notuapp.audio

import com.notuapp.audio.ui.SignalPathTelemetry
import com.notuapp.audio.ui.formatSampleRate
import com.notuapp.audio.ui.formatTimeMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotUappUnitLogicTest {

    @Test
    fun youtubeResolver_extractsAndClassifiesUrlsCorrectly() {
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            YouTubeResolver.extractUrl("Check this out https://www.youtube.com/watch?v=dQw4w9WgXcQ.")
        )
        assertTrue(YouTubeResolver.isPlaylistUrl("https://www.youtube.com/playlist?list=PL12345"))
        assertTrue(YouTubeResolver.isPlaylistUrl("https://music.youtube.com/playlist?list=RDCLAK5uy"))
        assertFalse(YouTubeResolver.isPlaylistUrl("https://www.youtube.com/watch?v=abc123&list=PL12345"))
        assertFalse(YouTubeResolver.isPlaylistUrl("https://youtu.be/abc123"))
    }

    @Test
    fun signalPathTelemetry_parsesNativeStatsStringAccurately() {
        val raw = "running=true frames=1152000 urbs=900 errs=0 underruns=0 lowBits=2292960 exactMatch=true dec=aaaa1111 usb=aaaa1111"
        val parsed = SignalPathTelemetry.parseNativeStats(raw)
        assertTrue(parsed.running)
        assertEquals(1_152_000L, parsed.framesSubmitted)
        assertEquals(900L, parsed.urbsSubmitted)
        assertEquals(0L, parsed.urbErrors)
        assertEquals(0L, parsed.underruns)
        assertEquals(2_292_960L, parsed.nonZeroLowBits)
        assertTrue(parsed.exactMatch)
        assertEquals("aaaa1111", parsed.decHash)
        assertEquals("aaaa1111", parsed.usbHash)
    }

    @Test
    fun formatters_renderExpectedTimestampsAndRates() {
        assertEquals("00:00", formatTimeMs(0L))
        assertEquals("01:24", formatTimeMs(84_000L))
        assertEquals("03:55", formatTimeMs(235_900L))
        assertEquals("96 kHz", formatSampleRate(96000))
        assertEquals("44.1 kHz", formatSampleRate(44100))
        assertEquals("-- kHz", formatSampleRate(0))
    }

    @Test
    fun appThemeId_roundTripsStorageKeysWithSafeFallback() {
        AppThemeId.entries.forEach { theme ->
            assertEquals(theme, AppThemeId.fromKey(theme.storageKey))
        }
        assertEquals(AppThemeId.MATERIAL_3_EXPRESSIVE, AppThemeId.fromKey("unknown_key"))
        assertEquals(AppThemeId.MATERIAL_3_EXPRESSIVE, AppThemeId.fromKey(null))
    }
}

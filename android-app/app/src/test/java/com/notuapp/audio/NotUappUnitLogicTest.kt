package com.notuapp.audio

import android.media.AudioFormat
import com.notuapp.audio.ui.DspEqPreset
import com.notuapp.audio.ui.NotUappUiState
import com.notuapp.audio.ui.SignalPathTelemetry
import com.notuapp.audio.ui.formatSampleRate
import com.notuapp.audio.ui.formatTimeMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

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
        assertFalse(YouTubeResolver.isPlaylistUrl("https://www.youtube.com/watch?list=PL12345&v=abc123"))
        assertFalse(YouTubeResolver.isPlaylistUrl("https://youtu.be/abc123?list=PL12345"))
        assertFalse(YouTubeResolver.isPlaylistUrl("https://youtu.be/abc123"))
    }

    @Test
    fun signalPathTelemetry_parsesNativeStatsStringIncludingPeqAndDisconnectedFlags() {
        val defaults = SignalPathTelemetry()
        assertEquals(-1, defaults.ifaceId)
        assertEquals(-1, defaults.clockSourceId)
        assertEquals(-1, defaults.featureUnitId)
        assertFalse(defaults.disconnected)

        val raw = "running=false frames=1152000 urbs=900 errs=1 underruns=0 lowBits=2292960 exactMatch=false peqActive=true disconnected=true dec=aaaa1111 usb=bbbb2222"
        val parsed = SignalPathTelemetry.parseNativeStats(raw)
        assertFalse(parsed.running)
        assertEquals(1_152_000L, parsed.framesSubmitted)
        assertEquals(900L, parsed.urbsSubmitted)
        assertEquals(1L, parsed.urbErrors)
        assertEquals(0L, parsed.underruns)
        assertEquals(2_292_960L, parsed.nonZeroLowBits)
        assertFalse(parsed.exactMatch)
        assertTrue(parsed.peqActive)
        assertTrue(parsed.disconnected)
        assertEquals("aaaa1111", parsed.decHash)
        assertEquals("bbbb2222", parsed.usbHash)
    }

    @Test
    fun formatters_renderExpectedTimestampsAndRatesAcrossLocales() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("00:00", formatTimeMs(0L))
            assertEquals("01:24", formatTimeMs(84_000L))
            assertEquals("03:55", formatTimeMs(235_900L))
            assertEquals("96 kHz", formatSampleRate(96000))
            assertEquals("44.1 kHz", formatSampleRate(44100))
            assertEquals("-- kHz", formatSampleRate(0))
            assertEquals("-65.6..0.0 dB", DacHardwareInfo(volMinDb = -65.625, volMaxDb = 0.0).volRangeLabel)
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test
    fun appThemeId_roundTripsStorageKeysWithSafeFallback() {
        AppThemeId.entries.forEach { theme ->
            assertEquals(theme, AppThemeId.fromKey(theme.storageKey))
        }
        assertEquals(AppThemeId.MATERIAL_3_EXPRESSIVE, AppThemeId.fromKey("unknown_key"))
        assertEquals(AppThemeId.MATERIAL_3_EXPRESSIVE, AppThemeId.fromKey(null))
    }

    @Test
    fun dspEqPreset_usesVerifiedOneUi85SamsungIndices() {
        assertEquals(0, DspEqPreset.OFF_BIT_PERFECT.samsungPresetIndex)
        assertEquals(0, DspEqPreset.FLAT.samsungPresetIndex)
        assertEquals(1, DspEqPreset.BASS_PLUS.samsungPresetIndex)
        assertEquals(2, DspEqPreset.HARMAN.samsungPresetIndex)
        assertEquals(4, DspEqPreset.VOCAL.samsungPresetIndex)
        assertEquals(5, DspEqPreset.CUSTOM.samsungPresetIndex)
        assertEquals("Balanced", SamsungDspController.presetLabelForIndex(0))
        assertEquals("Bass Boost", SamsungDspController.presetLabelForIndex(1))
        assertEquals("Smooth", SamsungDspController.presetLabelForIndex(2))
        assertEquals("Dynamic", SamsungDspController.presetLabelForIndex(3))
        assertEquals("Clear (Vocal)", SamsungDspController.presetLabelForIndex(4))
        assertEquals("Custom", SamsungDspController.presetLabelForIndex(5))
    }

    @Test
    fun uiState_defaultsAreHonestNotHardcodedAndReflectRouteState() {
        val idle = NotUappUiState()
        assertEquals(0, idle.sampleRateHz)
        assertEquals(0, idle.bitDepth)
        assertEquals("Standby (-- kHz)", idle.sampleRateDisplay)
        assertEquals("No Active Stream", idle.formatDepthDisplay)

        val alsaExternal = idle.copy(
            dacConnected = true,
            dacName = "Kinera Celest Ruyi",
            driverOwner = DriverOwner.ANDROID_ALSA,
            externalMedia = ExternalMediaState(
                isMusicActive = true,
                activeAppLabel = "YouTube Music Morphe",
                systemOutputSampleRateHz = 48000,
                usbCapabilityRates = listOf(44100, 48000, 96000, 192000)
            )
        )
        assertEquals("~48 kHz Mixer", alsaExternal.sampleRateDisplay)
        assertEquals("USB 44.1–192 kHz", alsaExternal.formatDepthDisplay)
        assertTrue(alsaExternal.dacBadgeSummary.contains("YouTube Music Morphe"))

        val direct = idle.copy(
            dacConnected = true,
            dacName = "Kinera Celest Ruyi",
            driverOwner = DriverOwner.NOT_UAPP_DIRECT,
            sampleRateHz = 96000,
            bitDepth = 24,
            bitPerfectActive = true
        )
        assertEquals("96 kHz", direct.sampleRateDisplay)
        assertEquals("24-bit Direct PCM", direct.formatDepthDisplay)
        assertTrue(direct.dacBadgeSummary.contains("Bit-Perfect"))
    }

    @Test
    fun appPreferences_serializesAndParsesPeqBandsSafelyInCommaDecimalLocale() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val encoded = AppPreferencesRepository.serializeBands(listOf(4.5f, 2.0f, 0.0f, -1.5f, 6.0f))
            assertEquals("4.5,2.0,0.0,-1.5,6.0", encoded)
            val decoded = AppPreferencesRepository.parseBands(encoded, listOf(0f, 0f, 0f, 0f, 0f))
            assertEquals(listOf(4.5f, 2.0f, 0.0f, -1.5f, 6.0f), decoded)
            assertEquals(
                listOf(1f, 1f, 1f, 1f, 1f),
                AppPreferencesRepository.parseBands("corrupted", listOf(1f, 1f, 1f, 1f, 1f))
            )
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test
    fun mediaCodecDecoder_normalizesNonFiniteFloatsWithoutThrowing() {
        val decoder = MediaCodecStreamDecoder()
        val buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        buf.putFloat(Float.NaN)
        buf.putFloat(Float.POSITIVE_INFINITY)
        val out = decoder.normalizeToStereo16Le(buf.array(), channels = 2, pcmEncoding = AudioFormat.ENCODING_PCM_FLOAT)
        assertEquals(4, out.size)
        assertEquals(0, out[0].toInt())
        assertEquals(0, out[1].toInt())
        assertEquals(0, out[2].toInt())
        assertEquals(0, out[3].toInt())
    }
}

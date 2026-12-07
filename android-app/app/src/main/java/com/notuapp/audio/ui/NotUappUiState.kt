package com.notuapp.audio.ui

import com.notuapp.audio.AppThemeId
import com.notuapp.audio.LocalAudioTrack
import com.notuapp.audio.ResolvedYouTubePlaylist
import com.notuapp.audio.SamsungDspSnapshot
import com.notuapp.audio.UserAppSettings
import com.notuapp.audio.YouTubeTrackItem

enum class AppTab(val label: String, val tag: String) {
    PLAYER("Player", "tab_player"),
    LIBRARY("Library", "tab_library"),
    DAC_DSP("DAC & DSP", "tab_dac_dsp"),
    SETTINGS("Settings", "tab_settings")
}

enum class LibraryFilter(val label: String) {
    SONGS("Songs"),
    HIRES("Hi-Res FLAC"),
    YOUTUBE("YouTube"),
    FOLDERS("Folders")
}

enum class DspProfileMode(val label: String) {
    USB_DAC("USB DAC"),
    PHONE_SPEAKER("Phone Speaker")
}

enum class DspEqPreset(val label: String, val samsungPresetIndex: Int, val gainsDb: List<Float>) {
    FLAT("Flat", 0, listOf(0f, 0f, 0f, 0f, 0f)),
    HARMAN("Harman", 0, listOf(2.5f, 1.0f, 0.0f, 1.5f, 3.0f)),
    VOCAL("Vocal", 3, listOf(-1.0f, 1.5f, 3.0f, 2.0f, 0.5f)),
    BASS_PLUS("Bass+", 1, listOf(4.0f, 2.5f, 0.0f, 0.5f, 1.0f))
}

enum class PlaybackSourceType {
    IDLE,
    LOCAL_FILE,
    YOUTUBE
}

data class SignalPathTelemetry(
    val running: Boolean = false,
    val framesSubmitted: Long = 0L,
    val urbsSubmitted: Long = 0L,
    val urbErrors: Long = 0L,
    val underruns: Long = 0L,
    val nonZeroLowBits: Long = 0L,
    val exactMatch: Boolean = false,
    val decHash: String = "",
    val usbHash: String = "",
    val ifaceId: Int = 2,
    val altSetting: Int = 2,
    val subslotBytes: Int = 3,
    val clockSourceId: Int = 30,
    val featureUnitId: Int = 16,
    val codecLabel: String = "FLAC Lossless",
    val decoderLabel: String = "dr_flac Pure Integer"
) {
    companion object {
        fun parseNativeStats(raw: String, previous: SignalPathTelemetry = SignalPathTelemetry()): SignalPathTelemetry {
            if (raw.isBlank()) return previous
            val tokens = raw.split(' ').mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx > 0) part.substring(0, idx) to part.substring(idx + 1) else null
            }.toMap()
            return previous.copy(
                running = tokens["running"] == "true",
                framesSubmitted = tokens["frames"]?.toLongOrNull() ?: previous.framesSubmitted,
                urbsSubmitted = tokens["urbs"]?.toLongOrNull() ?: previous.urbsSubmitted,
                urbErrors = tokens["errs"]?.toLongOrNull() ?: previous.urbErrors,
                underruns = tokens["underruns"]?.toLongOrNull() ?: previous.underruns,
                nonZeroLowBits = tokens["lowBits"]?.toLongOrNull() ?: previous.nonZeroLowBits,
                exactMatch = tokens["exactMatch"] == "true",
                decHash = tokens["dec"] ?: previous.decHash,
                usbHash = tokens["usb"] ?: previous.usbHash
            )
        }
    }
}

data class QueueEntry(
    val id: String,
    val title: String,
    val artist: String,
    val formatTag: String,
    val durationMs: Long,
    val sourceType: PlaybackSourceType,
    val localTrack: LocalAudioTrack? = null,
    val youtubeItem: YouTubeTrackItem? = null
)

data class NotUappUiState(
    val activeTab: AppTab = AppTab.PLAYER,
    val settings: UserAppSettings = UserAppSettings(),
    val dacConnected: Boolean = false,
    val dacName: String = "Kinera Celest Ruyi",
    val dacProductSubtitle: String = "Realtek USB2.0 Audio (0x0BDA:0x4BE2)",
    val sampleRateHz: Int = 96000,
    val bitDepth: Int = 24,
    val bitPerfectActive: Boolean = false,
    val sourceType: PlaybackSourceType = PlaybackSourceType.IDLE,
    val trackTitle: String = "Ready for Bit-Perfect USB",
    val trackArtist: String = "Connect USB DAC or select a track",
    val trackFormatBadge: String = "FLAC 24/96",
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatEnabled: Boolean = false,
    val favoriteTrackIds: Set<String> = emptySet(),
    val currentTrackId: String = "",
    val hardwareVolumePercent: Int = 30,
    val hardwareVolumeDb: Double? = -46.1,
    val isMuted: Boolean = false,
    val libraryFilter: LibraryFilter = LibraryFilter.SONGS,
    val searchOrUrlInput: String = "",
    val localTracks: List<LocalAudioTrack> = emptyList(),
    val hasMediaPermission: Boolean = false,
    val isScanningLibrary: Boolean = false,
    val isResolvingYouTube: Boolean = false,
    val scannedPlaylist: ResolvedYouTubePlaylist? = null,
    val recentYouTubeTracks: List<YouTubeTrackItem> = emptyList(),
    val queue: List<QueueEntry> = emptyList(),
    val queueIndex: Int = -1,
    val dspProfile: DspProfileMode = DspProfileMode.USB_DAC,
    val dspPreset: DspEqPreset = DspEqPreset.HARMAN,
    val peqBandsDb: List<Float> = DspEqPreset.HARMAN.gainsDb,
    val samsungDspSnapshot: SamsungDspSnapshot = SamsungDspSnapshot(),
    val telemetry: SignalPathTelemetry = SignalPathTelemetry(),
    val showSignalPathSheet: Boolean = false,
    val advancedDebugExpanded: Boolean = false,
    val statusBanner: String? = null,
    val debugLogs: List<String> = emptyList()
) {
    val activeTheme: AppThemeId get() = settings.theme

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val dacBadgeSummary: String
        get() {
            val khz = formatSampleRate(sampleRateHz)
            val mode = if (bitPerfectActive) "Bit-Perfect" else if (dacConnected) "USB Ready" else "USB Standby"
            return "$dacName · $khz/${bitDepth}-bit · $mode"
        }

    val filteredLocalTracks: List<LocalAudioTrack>
        get() {
            val q = searchOrUrlInput.trim()
            val byFilter = when (libraryFilter) {
                LibraryFilter.HIRES -> localTracks.filter { it.isLossless }
                else -> localTracks
            }
            if (q.isEmpty() || q.startsWith("http", ignoreCase = true)) return byFilter
            return byFilter.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.artist.contains(q, ignoreCase = true) ||
                    it.folderName.contains(q, ignoreCase = true) ||
                    it.displayName.contains(q, ignoreCase = true)
            }
        }
}

fun formatTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%02d:%02d".format(min, sec)
}

fun formatSampleRate(rateHz: Int): String {
    if (rateHz <= 0) return "-- kHz"
    return if (rateHz % 1000 == 0) "${rateHz / 1000} kHz" else "%.1f kHz".format(rateHz / 1000.0)
}

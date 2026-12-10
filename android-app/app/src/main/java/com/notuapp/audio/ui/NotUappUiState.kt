package com.notuapp.audio.ui

import com.notuapp.audio.AppThemeId
import com.notuapp.audio.DacHardwareInfo
import com.notuapp.audio.DriverOwner
import com.notuapp.audio.ExternalMediaState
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

/**
 * 6 presets shared identically across all 3 UI themes.
 * Samsung SoundAlive indices verified live on One UI 8.5 (SM-M156B):
 *   0=Balanced, 1=Bass Boost, 2=Smooth, 3=Dynamic, 4=Clear (Vocal), 5=Custom.
 * Native C++ 5-band PEQ frequencies: 60 Hz (LS), 230 Hz, 1 kHz, 3.6 kHz, 14 kHz (HS).
 */
enum class DspEqPreset(
    val label: String,
    val samsungPresetIndex: Int,
    val gainsDb: List<Float>,
    val isBitPerfectBypass: Boolean = false
) {
    OFF_BIT_PERFECT("Off (Bit-Perfect)", 0, listOf(0f, 0f, 0f, 0f, 0f), isBitPerfectBypass = true),
    FLAT("Flat", 0, listOf(0f, 0f, 0f, 0f, 0f)),
    HARMAN("Harman", 2, listOf(2.5f, 0.5f, 0.0f, 1.5f, 2.0f)),
    VOCAL("Vocal", 4, listOf(-1.5f, 0.5f, 2.5f, 3.0f, 1.0f)),
    BASS_PLUS("Bass+", 1, listOf(4.5f, 2.5f, 0.0f, 0.5f, 1.0f)),
    CUSTOM("Custom", 5, listOf(0f, 0f, 0f, 0f, 0f));

    companion object {
        val PEQ_BAND_LABELS = listOf("60Hz", "230Hz", "1kHz", "3.6kHz", "14kHz")

        fun fromKey(key: String?, fallback: DspEqPreset): DspEqPreset {
            return entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: fallback
        }
    }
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
    val peqActive: Boolean = false,
    val decHash: String = "",
    val usbHash: String = "",
    val ifaceId: Int = 2,
    val altSetting: Int = 0,
    val subslotBytes: Int = 0,
    val clockSourceId: Int = 30,
    val featureUnitId: Int = 16,
    val codecLabel: String = "Standby",
    val decoderLabel: String = "Idle"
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
                peqActive = tokens["peqActive"] == "true",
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
    val dacName: String = "No USB DAC",
    val dacProductSubtitle: String = "Connect a UAC2 USB DAC",
    val driverOwner: DriverOwner = DriverOwner.NONE,
    val dacHardwareInfo: DacHardwareInfo = DacHardwareInfo(),
    val externalMedia: ExternalMediaState = ExternalMediaState(),
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val bitPerfectActive: Boolean = false,
    val sourceType: PlaybackSourceType = PlaybackSourceType.IDLE,
    val trackTitle: String = "Ready for Direct USB",
    val trackArtist: String = "Connect USB DAC or select a track",
    val trackFormatBadge: String = "STANDBY",
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val isBuffering: Boolean = false,
    val autoReleasedForSystem: Boolean = false,
    val savedResumePositionMs: Long = 0L,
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
    val samsungDspSnapshot: SamsungDspSnapshot = SamsungDspSnapshot(),
    val telemetry: SignalPathTelemetry = SignalPathTelemetry(),
    val showSignalPathSheet: Boolean = false,
    val advancedDebugExpanded: Boolean = false,
    val statusBanner: String? = null,
    val debugLogs: List<String> = emptyList()
) {
    val activeTheme: AppThemeId get() = settings.theme

    val usbDacPreset: DspEqPreset
        get() = if (settings.bitPerfectOutput) {
            DspEqPreset.OFF_BIT_PERFECT
        } else {
            val parsed = DspEqPreset.fromKey(settings.usbDacPresetKey, DspEqPreset.HARMAN)
            if (parsed == DspEqPreset.OFF_BIT_PERFECT) DspEqPreset.HARMAN else parsed
        }

    val usbDacBandsDb: List<Float>
        get() = when (usbDacPreset) {
            DspEqPreset.CUSTOM -> settings.usbDacCustomBands
            else -> usbDacPreset.gainsDb
        }

    val speakerPreset: DspEqPreset
        get() = DspEqPreset.fromKey(settings.speakerPresetKey, DspEqPreset.BASS_PLUS)

    val speakerBandsDb: List<Float>
        get() = when (speakerPreset) {
            DspEqPreset.CUSTOM -> settings.speakerCustomBands
            else -> speakerPreset.gainsDb
        }

    val dspPreset: DspEqPreset
        get() = if (dspProfile == DspProfileMode.USB_DAC) usbDacPreset else speakerPreset

    val peqBandsDb: List<Float>
        get() = if (dspProfile == DspProfileMode.USB_DAC) usbDacBandsDb else speakerBandsDb

    val peqEngineActive: Boolean
        get() = !settings.bitPerfectOutput && usbDacPreset != DspEqPreset.OFF_BIT_PERFECT

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val sampleRateDisplay: String
        get() = when {
            driverOwner == DriverOwner.NOT_UAPP_DIRECT && sampleRateHz > 0 -> formatSampleRate(sampleRateHz)
            driverOwner == DriverOwner.ANDROID_ALSA && externalMedia.isMusicActive ->
                "~${formatSampleRate(externalMedia.systemOutputSampleRateHz)} Mixer"
            driverOwner == DriverOwner.ANDROID_ALSA -> "ALSA Ready"
            else -> "Standby (-- kHz)"
        }

    val formatDepthDisplay: String
        get() = when {
            driverOwner == DriverOwner.NOT_UAPP_DIRECT && bitDepth > 0 -> "${bitDepth}-bit Direct PCM"
            driverOwner == DriverOwner.ANDROID_ALSA -> {
                val capRates = externalMedia.usbCapabilityRates.ifEmpty { dacHardwareInfo.supportedRates }
                if (capRates.size >= 2) {
                    "USB ${formatCompactRate(capRates.first())}–${formatCompactRate(capRates.last())} kHz"
                } else {
                    "Android Mixer"
                }
            }
            else -> "No Active Stream"
        }

    val dacBadgeSummary: String
        get() = when (driverOwner) {
            DriverOwner.NOT_UAPP_DIRECT -> {
                val rateStr = if (sampleRateHz > 0) "${formatSampleRate(sampleRateHz)}/${bitDepth}-bit" else "Direct USB"
                val modeStr = if (peqEngineActive) "PEQ (${usbDacPreset.label})" else "Bit-Perfect"
                "$dacName · $rateStr · $modeStr"
            }
            DriverOwner.ANDROID_ALSA -> {
                val app = externalMedia.activeAppLabel
                if (externalMedia.isMusicActive && !app.isNullOrBlank()) {
                    "$app → $dacName · ALSA"
                } else if (externalMedia.isMusicActive) {
                    "External App → $dacName · ~${formatSampleRate(externalMedia.systemOutputSampleRateHz)}"
                } else {
                    "$dacName · Android ALSA Ready"
                }
            }
            DriverOwner.NONE -> "No USB DAC · Phone Speaker"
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

private fun formatCompactRate(rateHz: Int): String =
    if (rateHz % 1000 == 0) "${rateHz / 1000}" else "%.1f".format(rateHz / 1000.0)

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

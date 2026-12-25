package com.notuapp.audio.ui

import android.net.Uri
import com.notuapp.audio.DacHardwareInfo
import com.notuapp.audio.DriverOwner
import com.notuapp.audio.ExternalMediaState
import com.notuapp.audio.LocalAudioTrack
import com.notuapp.audio.ResolvedYouTubePlaylist
import com.notuapp.audio.SamsungDspSnapshot

data class PlaybackStartResult(
    val success: Boolean,
    val title: String = "",
    val artist: String = "",
    val formatBadge: String = "",
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 16,
    val durationMs: Long = 0L,
    val dacName: String = "USB Audio DAC",
    val bitPerfect: Boolean = false,
    val appliedVolumePercent: Int? = null,
    val appliedVolumeDb: Double? = null,
    val dacHardwareInfo: DacHardwareInfo? = null,
    val telemetry: SignalPathTelemetry? = null,
    val errorMessage: String? = null
)

data class HardwareStatusSnapshot(
    val dacConnected: Boolean,
    val dacName: String,
    val dacSubtitle: String,
    val driverOwner: DriverOwner = if (dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE,
    val dacHardwareInfo: DacHardwareInfo = DacHardwareInfo(connected = dacConnected, deviceName = dacName),
    val externalMedia: ExternalMediaState = ExternalMediaState(),
    val volumePercent: Int,
    val volumeDb: Double?,
    val dspSnapshot: SamsungDspSnapshot
)

data class TelemetryPollResult(
    val telemetry: SignalPathTelemetry,
    val positionMs: Long,
    val durationMs: Long,
    val isPaused: Boolean
)

interface AudioBackendGateway {
    suspend fun refreshHardwareStatus(): HardwareStatusSnapshot
    suspend fun scanLocalTracks(): List<LocalAudioTrack>
    suspend fun playLocalTrack(track: LocalAudioTrack, startupVolumeCap: Int): PlaybackStartResult
    suspend fun playLocalUri(uri: Uri, displayName: String, startupVolumeCap: Int): PlaybackStartResult
    suspend fun playLocalPath(path: String, startupVolumeCap: Int): PlaybackStartResult
    suspend fun resolveYouTubePlaylist(input: String): ResolvedYouTubePlaylist
    suspend fun playYouTubeUrl(
        input: String,
        preferOpus48k: Boolean,
        startupVolumeCap: Int,
        onProgress: (Long, Long) -> Unit,
        onCompleted: () -> Unit,
        onRuntimeError: (String) -> Unit = {}
    ): PlaybackStartResult

    suspend fun setPaused(paused: Boolean)
    suspend fun seekToMs(positionMs: Long)
    suspend fun setHardwareVolume(percent: Int): Double?
    suspend fun setNativePeq(enabled: Boolean, gainsDb: List<Float>)
    suspend fun stopAndRebind(tryRebind: Boolean = true): String
    suspend fun applyDspProfile(mode: DspProfileMode, preset: DspEqPreset): String
    suspend fun applyEqualizerPreset(mode: DspProfileMode, preset: DspEqPreset): Boolean
    suspend fun runDiagnosticProbe(probe: String): String
    suspend fun pollTelemetry(current: SignalPathTelemetry): TelemetryPollResult
}

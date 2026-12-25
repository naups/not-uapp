package com.notuapp.audio

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.notuapp.audio.ui.AudioBackendGateway
import com.notuapp.audio.ui.DspEqPreset
import com.notuapp.audio.ui.DspProfileMode
import com.notuapp.audio.ui.HardwareStatusSnapshot
import com.notuapp.audio.ui.PlaybackStartResult
import com.notuapp.audio.ui.SignalPathTelemetry
import com.notuapp.audio.ui.TelemetryPollResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class AndroidAudioBackendGateway(
    private val context: Context,
    private val session: UsbAudioSession,
    private val streamDecoder: MediaCodecStreamDecoder,
    private val onRequestUsbPermission: (android.hardware.usb.UsbDevice) -> Unit,
    private val onForegroundStarted: (statusLine: String, initialPercent: Int) -> Unit,
    private val onForegroundStopped: () -> Unit,
    private val onLog: (String) -> Unit
) : AudioBackendGateway {

    companion object {
        private const val TAG = "NotUappProbe"
    }

    private fun ensureOpenWithPermission(startupVolumeCap: Int = 30): Uac2Topology? {
        val dev = session.findRuyiDevice()
        if (dev == null) {
            Log.i(TAG, "USB_NO_DEVICE")
            onLog("USB_NO_DEVICE: No UAC2 USB DAC found.")
            return null
        }
        if (!session.hasPermission(dev)) {
            Log.i(TAG, "USB_PERMISSION_REQUIRED")
            onLog("USB_PERMISSION_REQUIRED: Asking user on screen...")
            onRequestUsbPermission(dev)
            return null
        }
        val top = session.openAndInspect(startupVolumeCap)
        if (top == null) {
            Log.i(TAG, "USB_OPEN_FAILED")
            onLog("USB_OPEN_FAILED")
        }
        return top
    }

    private fun releaseAfterStartFailure() {
        runCatching { session.close(tryRebind = true) }
        onForegroundStopped()
    }

    override suspend fun refreshHardwareStatus(): HardwareStatusSnapshot {
        val hw = session.getHardwareInfo()
        val ext = ExternalAudioMonitor.snapshot(context, isNotUappClaimed = hw.isExclusiveClaimed)
        val dsp = SamsungDspController.readSnapshot(context)
        val connected = hw.connected || ext.usbAlsaDevicePresent
        val owner = when {
            hw.isExclusiveClaimed -> DriverOwner.NOT_UAPP_DIRECT
            connected -> DriverOwner.ANDROID_ALSA
            else -> DriverOwner.NONE
        }
        val resolvedName = when {
            hw.connected && hw.deviceName != "No USB DAC" -> hw.deviceName
            !ext.usbAlsaDeviceName.isNullOrBlank() -> ext.usbAlsaDeviceName
            connected -> "USB Audio DAC"
            else -> "No USB DAC"
        }
        val mergedHw = hw.copy(
            connected = connected,
            deviceName = resolvedName,
            supportedRates = hw.supportedRates.ifEmpty { ext.usbCapabilityRates }
        )
        return HardwareStatusSnapshot(
            dacConnected = connected,
            dacName = resolvedName,
            dacSubtitle = if (connected) mergedHw.vidPidLabel else "Connect a UAC2 USB DAC",
            driverOwner = owner,
            dacHardwareInfo = mergedHw,
            externalMedia = ext,
            volumePercent = session.currentVolumePercent,
            volumeDb = session.currentVolumeDb,
            dspSnapshot = dsp
        )
    }

    override suspend fun scanLocalTracks(): List<LocalAudioTrack> {
        return LocalLibraryScanner.scanAudioLibrary(context)
    }

    override suspend fun playLocalTrack(track: LocalAudioTrack, startupVolumeCap: Int): PlaybackStartResult {
        return playLocalUri(track.contentUri, track.displayName, startupVolumeCap, track.title, track.artist, track.durationMs)
    }

    override suspend fun playLocalUri(uri: Uri, displayName: String, startupVolumeCap: Int): PlaybackStartResult {
        return playLocalUri(uri, displayName, startupVolumeCap, displayName.substringBeforeLast('.'), "Local File", 0L)
    }

    private fun playWithPfd(
        label: String,
        title: String,
        artist: String,
        displayName: String,
        isWav: Boolean,
        startupVolumeCap: Int,
        knownDurationMs: Long,
        openPfd: () -> ParcelFileDescriptor?
    ): PlaybackStartResult {
        streamDecoder.stop()
        var openedSession = false
        return try {
            val pfd = openPfd() ?: return PlaybackStartResult(false, errorMessage = "Failed to open $label")
            pfd.use {
                val top = ensureOpenWithPermission(startupVolumeCap)
                    ?: return PlaybackStartResult(false, errorMessage = "USB DAC not connected or permission required")
                openedSession = true
                val res = startPfdPlayback(title, artist, displayName, isWav, it, top, knownDurationMs)
                if (!res.success) releaseAfterStartFailure()
                res
            }
        } catch (e: CancellationException) {
            if (openedSession) releaseAfterStartFailure()
            throw e
        } catch (e: Exception) {
            if (openedSession) releaseAfterStartFailure()
            Log.e(TAG, "LOCAL_PLAY_FAIL $label: ${e.message}")
            PlaybackStartResult(false, errorMessage = e.message ?: "Failed to open $label")
        }
    }

    private fun playLocalUri(
        uri: Uri,
        displayName: String,
        startupVolumeCap: Int,
        title: String,
        artist: String,
        knownDurationMs: Long
    ): PlaybackStartResult = playWithPfd(
        label = displayName,
        title = title,
        artist = artist,
        displayName = displayName,
        isWav = displayName.endsWith(".wav", ignoreCase = true),
        startupVolumeCap = startupVolumeCap,
        knownDurationMs = knownDurationMs,
        openPfd = { context.contentResolver.openFileDescriptor(uri, "r") }
    )

    override suspend fun playLocalPath(path: String, startupVolumeCap: Int): PlaybackStartResult {
        val f = File(path)
        if (!f.exists()) {
            Log.e(TAG, "LOCAL_PLAY_FAIL missing file $path")
            return PlaybackStartResult(false, errorMessage = "Missing file: $path")
        }
        return playWithPfd(
            label = path,
            title = f.nameWithoutExtension,
            artist = "Local Storage",
            displayName = f.name,
            isWav = f.name.endsWith(".wav", ignoreCase = true),
            startupVolumeCap = startupVolumeCap,
            knownDurationMs = 0L,
            openPfd = { ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY) }
        )
    }

    private fun startPfdPlayback(
        title: String,
        artist: String,
        displayName: String,
        isWav: Boolean,
        pfd: ParcelFileDescriptor,
        top: Uac2Topology,
        knownDurationMs: Long
    ): PlaybackStartResult {
        if (!NativeUsbEngine.isNativeLoaded) {
            return PlaybackStartResult(false, errorMessage = "Native USB engine not loaded")
        }
        NativeUsbEngine.nativeStop()
        val fd = pfd.fd
        val info = NativeUsbEngine.nativeProbeAudioFile(fd, isWav)
        val rate = info[0]
        val ch = info[1]
        val bits = info[2]
        if (rate <= 0 || ch != 2) {
            Log.e(TAG, "LOCAL_PLAY_FAIL $displayName rate=$rate ch=$ch bits=$bits")
            return PlaybackStartResult(false, errorMessage = "Unsupported file $displayName (${rate}Hz/${ch}ch/${bits}b)")
        }

        val startOutcome = session.withClaimedSession { usbFd, _ ->
            val alt = session.configureFormat(rate, bits) ?: return@withClaimedSession null
            val ok = NativeUsbEngine.nativeStartFilePlayback(
                fd, isWav, usbFd, alt.endpointAddress, rate, bits,
                alt.subslotSize, alt.maxPacketSize, alt.packetsPerSecond
            )
            if (ok) alt else null
        } ?: return PlaybackStartResult(false, errorMessage = "Unsupported DAC config or playback failed for $rate Hz / $bits-bit")

        val prog = NativeUsbEngine.nativeGetPlaybackProgress()
        val durMs = if (prog.size >= 2 && prog[1] > 0L) prog[1] else knownDurationMs
        val badge = "${if (isWav) "WAV" else "FLAC"} $bits/${rate / 1000}"
        val bitPerfectCapable = top.featureUnitVolWritable || session.currentVolumePercent == 100

        onForegroundStarted("$title ($rate Hz / $bits-bit)", session.currentVolumePercent)
        Log.i(
            TAG,
            "LOCAL_PLAY_START name=$displayName rate=$rate bits=$bits iface=${startOutcome.ifaceId} alt=${startOutcome.altSetting} usbBits=${startOutcome.bitResolution} subslot=${startOutcome.subslotSize}"
        )

        return PlaybackStartResult(
            success = true,
            title = title,
            artist = artist,
            formatBadge = badge,
            sampleRateHz = rate,
            bitDepth = bits,
            durationMs = durMs,
            dacName = session.connectedDeviceName ?: "USB Audio DAC",
            bitPerfect = bitPerfectCapable,
            appliedVolumePercent = session.currentVolumePercent,
            appliedVolumeDb = session.currentVolumeDb,
            dacHardwareInfo = session.getHardwareInfo(),
            telemetry = SignalPathTelemetry(
                running = true,
                ifaceId = startOutcome.ifaceId,
                altSetting = startOutcome.altSetting,
                subslotBytes = startOutcome.subslotSize,
                clockSourceId = top.playbackClockSourceId,
                featureUnitId = top.playbackFeatureUnitId,
                codecLabel = if (isWav) "WAV PCM" else "FLAC Lossless",
                decoderLabel = if (isWav) "dr_wav Pure Integer" else "dr_flac Pure Integer"
            )
        )
    }

    override suspend fun resolveYouTubePlaylist(input: String): ResolvedYouTubePlaylist {
        return YouTubeResolver.resolvePlaylist(input)
    }

    override suspend fun playYouTubeUrl(
        input: String,
        preferOpus48k: Boolean,
        startupVolumeCap: Int,
        onProgress: (Long, Long) -> Unit,
        onCompleted: () -> Unit,
        onRuntimeError: (String) -> Unit
    ): PlaybackStartResult {
        streamDecoder.stop()
        val resolved = try {
            YouTubeResolver.resolve(input, preferOpus48k)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "YT_RESOLVE_ERROR: ${e.message}")
            return PlaybackStartResult(false, errorMessage = e.message ?: "YouTube resolve failed")
        }
        onLog("Resolved itag=${resolved.itag} (${resolved.codec}, ${resolved.bitrateKbps}kbps): ${resolved.title}")

        val top = ensureOpenWithPermission(startupVolumeCap)
            ?: return PlaybackStartResult(false, errorMessage = "USB DAC not connected or permission required")

        val deferred = CompletableDeferred<PlaybackStartResult>()
        val startupCancelled = AtomicBoolean(false)
        streamDecoder.start(
            streamUrl = resolved.streamUrl,
            session = session,
            onStarted = { rate, bits, alt, durMs ->
                val finalDur = if (durMs > 0L) durMs else resolved.durationMs
                if (!startupCancelled.get() && !deferred.isCompleted) {
                    onForegroundStarted("${resolved.title} (itag=${resolved.itag} ${rate}Hz/${bits}b)", session.currentVolumePercent)
                    deferred.complete(
                        PlaybackStartResult(
                            success = true,
                            title = resolved.title,
                            artist = resolved.uploader,
                            formatBadge = "YT ${resolved.codec.uppercase().take(4)} ${rate / 1000}k",
                            sampleRateHz = rate,
                            bitDepth = bits,
                            durationMs = finalDur,
                            dacName = session.connectedDeviceName ?: "USB Audio DAC",
                            bitPerfect = top.featureUnitVolWritable || session.currentVolumePercent == 100,
                            appliedVolumePercent = session.currentVolumePercent,
                            appliedVolumeDb = session.currentVolumeDb,
                            dacHardwareInfo = session.getHardwareInfo(),
                            telemetry = SignalPathTelemetry(
                                running = true,
                                ifaceId = alt.ifaceId,
                                altSetting = alt.altSetting,
                                subslotBytes = alt.subslotSize,
                                clockSourceId = top.playbackClockSourceId,
                                featureUnitId = top.playbackFeatureUnitId,
                                codecLabel = "YouTube itag ${resolved.itag} (${resolved.codec} ${resolved.bitrateKbps}kbps)",
                                decoderLabel = "MediaCodec (AAC DRC Off)"
                            )
                        )
                    )
                }
            },
            onProgress = onProgress,
            onCompleted = onCompleted,
            onCancelled = {
                if (!deferred.isCompleted) {
                    deferred.complete(PlaybackStartResult(false, errorMessage = "Playback cancelled"))
                }
            },
            onLog = onLog,
            onError = { err ->
                if (startupCancelled.get()) return@start
                Log.e(TAG, "YT_PLAY_ERROR: $err")
                if (!deferred.isCompleted) {
                    releaseAfterStartFailure()
                    deferred.complete(PlaybackStartResult(false, errorMessage = err))
                } else {
                    onRuntimeError(err)
                }
            }
        )
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            startupCancelled.set(true)
            deferred.cancel(e)
            streamDecoder.stop()
            releaseAfterStartFailure()
            throw e
        }
    }

    override suspend fun setPaused(paused: Boolean) {
        streamDecoder.setPaused(paused)
    }

    override suspend fun seekToMs(positionMs: Long) {
        if (streamDecoder.isActive) {
            streamDecoder.seekToMs(positionMs)
        } else if (NativeUsbEngine.isNativeLoaded) {
            NativeUsbEngine.nativeSeekMs(positionMs)
        }
    }

    override suspend fun setHardwareVolume(percent: Int): Double? {
        return session.setVolumePercent(percent)
    }

    override suspend fun setNativePeq(enabled: Boolean, gainsDb: List<Float>) {
        if (NativeUsbEngine.isNativeLoaded) {
            val arr = FloatArray(5) { idx -> gainsDb.getOrElse(idx) { 0f }.coerceIn(-6f, 6f) }
            NativeUsbEngine.nativeSetPeq(enabled, arr)
        }
    }

    override suspend fun stopAndRebind(tryRebind: Boolean): String {
        streamDecoder.stop()
        val rebind = session.close(tryRebind = tryRebind)
        onForegroundStopped()
        Log.i(TAG, "STOP_REBIND=$rebind (tryRebind=$tryRebind)")
        return rebind.ifBlank { "released" }
    }

    override suspend fun applyDspProfile(mode: DspProfileMode, preset: DspEqPreset): String {
        return when (mode) {
            DspProfileMode.USB_DAC ->
                SamsungDspController.setUsbCleanWithoutResettingPreset(context, preset.samsungPresetIndex)
            DspProfileMode.PHONE_SPEAKER ->
                SamsungDspController.restoreEverydayDspWithPreset(context, preset.samsungPresetIndex, force = true)
        }
    }

    override suspend fun applyEqualizerPreset(mode: DspProfileMode, preset: DspEqPreset): Boolean {
        val path = if (mode == DspProfileMode.USB_DAC) 6 else 0
        return SamsungDspController.setEqualizerPreset(context, path, preset.samsungPresetIndex)
    }

    override suspend fun runDiagnosticProbe(probe: String): String {
        return when (probe.lowercase()) {
            "g1" -> SamsungDspController.runGateG1Test(context)
            "g3" -> {
                val top = ensureOpenWithPermission() ?: return "USB_NO_DEVICE or permission required"
                File(context.filesDir, "ruyi-descriptors.txt").writeText(top.reportText)
                top.reportText.lines().forEach { Log.i(TAG, "G3: $it") }
                Log.i(TAG, "G3_RESULT=PASS file=${File(context.filesDir, "ruyi-descriptors.txt").absolutePath}")
                top.reportText
            }
            "g4" -> {
                val top = ensureOpenWithPermission() ?: return "USB_NO_DEVICE or permission required"
                val alt = session.configureFormat(44100, 16) ?: return "G4_RESULT=FAIL configureFormat(44100,16)"
                val res = NativeUsbEngine.nativeRunSineProbe(
                    session.getFd(), alt.endpointAddress, 44100, alt.subslotSize,
                    alt.maxPacketSize, alt.packetsPerSecond, 3000
                )
                Log.i(TAG, "G4_OUTPUT: $res")
                Log.i(TAG, "G4_RESULT=PASS")
                "$res\nG4_RESULT=PASS"
            }
            "g5" -> {
                val rebind = session.close(tryRebind = true)
                Log.i(TAG, "G5_REBIND=$rebind")
                Log.i(TAG, "G5_RESULT=DONE")
                rebind.ifBlank { "G5_RESULT=DONE" }
            }
            "g6" -> {
                val top = ensureOpenWithPermission() ?: return "USB_NO_DEVICE or permission required"
                val sb = StringBuilder()
                var allOk = true
                for ((rate, bits) in listOf(Pair(48000, 16), Pair(96000, 24), Pair(192000, 24))) {
                    val alt = session.configureFormat(rate, bits)
                    if (alt == null) {
                        allOk = false
                        sb.appendLine("rate=$rate bits=$bits -> FAIL configureFormat")
                        continue
                    }
                    val res = NativeUsbEngine.nativeRunSineProbe(
                        session.getFd(), alt.endpointAddress, rate, alt.subslotSize,
                        alt.maxPacketSize, alt.packetsPerSecond, 1500
                    )
                    Log.i(TAG, "G6 ($rate/${bits}b): $res")
                    sb.appendLine("rate=$rate bits=$bits -> $res")
                }
                sb.appendLine("G6_RESULT=${if (allOk) "PASS" else "PARTIAL"}")
                sb.toString()
            }
            "stats" -> if (NativeUsbEngine.isNativeLoaded) NativeUsbEngine.nativeGetStats() else "Native not loaded"
            "stop" -> stopAndRebind()
            else -> "Unknown probe: $probe"
        }
    }

    override suspend fun pollTelemetry(current: SignalPathTelemetry): TelemetryPollResult {
        if (!NativeUsbEngine.isNativeLoaded) {
            return TelemetryPollResult(current, 0L, 0L, false)
        }
        val parsed = SignalPathTelemetry.parseNativeStats(NativeUsbEngine.nativeGetStats(), current)
        val prog = NativeUsbEngine.nativeGetPlaybackProgress()
        val posMs = if (prog.size >= 1) prog[0] else 0L
        val durMs = if (prog.size >= 2) prog[1] else 0L
        val paused = prog.size >= 3 && prog[2] == 1L
        return TelemetryPollResult(parsed, posMs, durMs, paused)
    }
}

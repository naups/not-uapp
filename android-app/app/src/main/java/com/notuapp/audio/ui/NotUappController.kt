package com.notuapp.audio.ui

import android.net.Uri
import com.notuapp.audio.AppPreferencesRepository
import com.notuapp.audio.AppThemeId
import com.notuapp.audio.DacHardwareInfo
import com.notuapp.audio.DriverOwner
import com.notuapp.audio.ExternalMediaState
import com.notuapp.audio.LocalAudioTrack
import com.notuapp.audio.ResolvedYouTubePlaylist
import com.notuapp.audio.SamsungDspSnapshot
import com.notuapp.audio.YouTubeResolver
import com.notuapp.audio.YouTubeTrackItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class PlaybackStartResult(
    val success: Boolean,
    val title: String = "",
    val artist: String = "",
    val formatBadge: String = "",
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 16,
    val durationMs: Long = 0L,
    val dacName: String = "Kinera Celest Ruyi",
    val bitPerfect: Boolean = false,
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
        onCompleted: () -> Unit
    ): PlaybackStartResult

    suspend fun setPaused(paused: Boolean)
    suspend fun seekToMs(positionMs: Long)
    suspend fun setHardwareVolume(percent: Int): Double?
    suspend fun setNativePeq(enabled: Boolean, gainsDb: List<Float>)
    suspend fun stopAndRebind(): String
    suspend fun applyDspProfile(mode: DspProfileMode, preset: DspEqPreset): String
    suspend fun applyEqualizerPreset(mode: DspProfileMode, preset: DspEqPreset): Boolean
    suspend fun runDiagnosticProbe(probe: String): String
    suspend fun pollTelemetry(current: SignalPathTelemetry): Pair<SignalPathTelemetry, Triple<Long, Long, Boolean>>
}

private sealed class ResumeTarget {
    data class LocalTrackTarget(val track: LocalAudioTrack, val trackId: String) : ResumeTarget()
    data class LocalUriTarget(val uri: Uri, val displayName: String) : ResumeTarget()
    data class LocalPathTarget(val path: String) : ResumeTarget()
    data class YouTubeTarget(val url: String) : ResumeTarget()
}

class NotUappController(
    private val preferences: AppPreferencesRepository,
    private val backend: AudioBackendGateway,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pauseAutoReleaseDelayMs: Long = 2000L
) {
    private val _uiState = MutableStateFlow(NotUappUiState())
    val uiState: StateFlow<NotUappUiState> = _uiState.asStateFlow()

    private var preMuteVolume: Int = 30
    private var userManuallyPickedDspProfile: Boolean = false
    private var lastPlayedTarget: ResumeTarget? = null
    private var pauseReleaseJob: Job? = null

    init {
        scope.launch {
            preferences.settingsFlow.collect { loaded ->
                _uiState.update { st ->
                    val updated = st.copy(settings = loaded)
                    updated.copy(
                        bitPerfectActive = if (updated.driverOwner == DriverOwner.NOT_UAPP_DIRECT && (updated.isPlaying || updated.isPaused)) {
                            !updated.peqEngineActive
                        } else {
                            false
                        }
                    )
                }
                val st = _uiState.value
                scope.launch(ioDispatcher) {
                    runCatching { backend.setNativePeq(st.peqEngineActive, st.usbDacBandsDb) }
                }
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == AppTab.DAC_DSP || tab == AppTab.PLAYER) {
            refreshHardwareStatus()
        }
    }

    fun selectTheme(theme: AppThemeId) {
        _uiState.update { it.copy(settings = it.settings.copy(theme = theme)) }
        scope.launch { preferences.setTheme(theme) }
        appendLog("Theme switched -> ${theme.displayName}")
    }

    fun toggleSignalPathSheet(show: Boolean) {
        _uiState.update { it.copy(showSignalPathSheet = show) }
        if (show) refreshHardwareStatus()
    }

    fun toggleAdvancedDebug(expanded: Boolean? = null) {
        _uiState.update { st -> st.copy(advancedDebugExpanded = expanded ?: !st.advancedDebugExpanded) }
    }

    fun setLibraryFilter(filter: LibraryFilter) {
        _uiState.update { it.copy(libraryFilter = filter) }
    }

    fun updateSearchOrUrlInput(text: String) {
        _uiState.update { it.copy(searchOrUrlInput = text) }
    }

    fun setMediaPermissionState(granted: Boolean) {
        _uiState.update { it.copy(hasMediaPermission = granted) }
        if (granted) scanLocalLibrary()
    }

    fun refreshHardwareStatus() {
        scope.launch(ioDispatcher) {
            val snap = runCatching { backend.refreshHardwareStatus() }.getOrNull() ?: return@launch
            _uiState.update { cur ->
                val activeOwner = when {
                    snap.driverOwner == DriverOwner.NOT_UAPP_DIRECT -> DriverOwner.NOT_UAPP_DIRECT
                    cur.isPlaying || cur.isPaused -> DriverOwner.NOT_UAPP_DIRECT
                    else -> snap.driverOwner
                }
                val keepProfile = if (userManuallyPickedDspProfile) {
                    cur.dspProfile
                } else {
                    if (snap.dacConnected) DspProfileMode.USB_DAC else DspProfileMode.PHONE_SPEAKER
                }
                cur.copy(
                    dacConnected = snap.dacConnected,
                    dacName = snap.dacName,
                    dacProductSubtitle = snap.dacSubtitle,
                    driverOwner = activeOwner,
                    dacHardwareInfo = snap.dacHardwareInfo,
                    externalMedia = snap.externalMedia,
                    hardwareVolumePercent = snap.volumePercent,
                    hardwareVolumeDb = snap.volumeDb,
                    samsungDspSnapshot = snap.dspSnapshot,
                    dspProfile = keepProfile
                )
            }
        }
    }

    fun scanLocalLibrary() {
        scope.launch(ioDispatcher) {
            _uiState.update { it.copy(isScanningLibrary = true) }
            val tracks = runCatching { backend.scanLocalTracks() }.getOrElse { emptyList() }
            _uiState.update {
                it.copy(
                    isScanningLibrary = false,
                    localTracks = tracks,
                    statusBanner = if (tracks.isEmpty()) it.statusBanner else "Scanned ${tracks.size} local tracks"
                )
            }
            appendLog("Library scan finished: ${tracks.size} tracks")
        }
    }

    fun playLocalTrack(track: LocalAudioTrack, seekAfterStartMs: Long = 0L) {
        cancelPauseReleaseTimer()
        val allTracks = _uiState.value.localTracks.ifEmpty { listOf(track) }
        val entries = allTracks.map { t ->
            QueueEntry(
                id = "local_${t.id}",
                title = t.title,
                artist = t.artist,
                formatTag = t.formatBadge,
                durationMs = t.durationMs,
                sourceType = PlaybackSourceType.LOCAL_FILE,
                localTrack = t
            )
        }
        val idx = entries.indexOfFirst { it.id == "local_${track.id}" }.coerceAtLeast(0)
        val trackId = "local_${track.id}"
        lastPlayedTarget = ResumeTarget.LocalTrackTarget(track, trackId)
        _uiState.update {
            it.copy(
                queue = entries,
                queueIndex = idx,
                currentTrackId = entries[idx].id,
                activeTab = AppTab.PLAYER,
                isBuffering = true,
                autoReleasedForSystem = false
            )
        }
        scope.launch(ioDispatcher) {
            syncNativePeqToBackend()
            val cap = _uiState.value.settings.startupVolumeCap
            val res = backend.playLocalTrack(track, cap)
            applyPlaybackResult(res, PlaybackSourceType.LOCAL_FILE, trackId, seekAfterStartMs)
        }
    }

    fun playPickedUri(uri: Uri, displayName: String, seekAfterStartMs: Long = 0L) {
        cancelPauseReleaseTimer()
        lastPlayedTarget = ResumeTarget.LocalUriTarget(uri, displayName)
        _uiState.update { it.copy(activeTab = AppTab.PLAYER, isBuffering = true, autoReleasedForSystem = false) }
        scope.launch(ioDispatcher) {
            syncNativePeqToBackend()
            val cap = _uiState.value.settings.startupVolumeCap
            val res = backend.playLocalUri(uri, displayName, cap)
            applyPlaybackResult(res, PlaybackSourceType.LOCAL_FILE, uri.toString(), seekAfterStartMs)
        }
    }

    fun playLocalPath(path: String, seekAfterStartMs: Long = 0L) {
        cancelPauseReleaseTimer()
        lastPlayedTarget = ResumeTarget.LocalPathTarget(path)
        _uiState.update { it.copy(activeTab = AppTab.PLAYER, isBuffering = true, autoReleasedForSystem = false) }
        scope.launch(ioDispatcher) {
            syncNativePeqToBackend()
            val cap = _uiState.value.settings.startupVolumeCap
            val res = backend.playLocalPath(path, cap)
            applyPlaybackResult(res, PlaybackSourceType.LOCAL_FILE, path, seekAfterStartMs)
        }
    }

    fun submitYouTubeInput(rawInput: String = _uiState.value.searchOrUrlInput) {
        val text = rawInput.trim()
        if (text.isBlank()) {
            _uiState.update { it.copy(statusBanner = "Paste a YouTube video or playlist URL") }
            return
        }
        _uiState.update { it.copy(searchOrUrlInput = text, isResolvingYouTube = true, statusBanner = "Resolving YouTube...") }
        scope.launch(ioDispatcher) {
            try {
                if (YouTubeResolver.isPlaylistUrl(text)) {
                    val playlist = backend.resolveYouTubePlaylist(text)
                    val entries = playlist.items.mapIndexed { i, item ->
                        QueueEntry(
                            id = "yt_${item.url}_$i",
                            title = item.title,
                            artist = item.uploader,
                            formatTag = if (_uiState.value.settings.preferOpus48k) "OPUS 48k" else "AAC 44.1k",
                            durationMs = item.durationMs,
                            sourceType = PlaybackSourceType.YOUTUBE,
                            youtubeItem = item
                        )
                    }
                    _uiState.update {
                        it.copy(
                            isResolvingYouTube = false,
                            libraryFilter = LibraryFilter.YOUTUBE,
                            scannedPlaylist = playlist,
                            queue = entries,
                            queueIndex = if (entries.isNotEmpty()) 0 else -1,
                            statusBanner = "Loaded playlist: ${playlist.title} (${playlist.items.size} tracks)"
                        )
                    }
                    appendLog("Playlist scanned: ${playlist.title} (${playlist.items.size} tracks)")
                } else {
                    playYouTubeSingleInternal(text)
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isResolvingYouTube = false,
                        isBuffering = false,
                        statusBanner = "YouTube error: ${e.message}"
                    )
                }
                appendLog("YouTube resolve failed: ${e.message}")
            }
        }
    }

    fun playYouTubeItem(item: YouTubeTrackItem, fromPlaylist: Boolean = false) {
        cancelPauseReleaseTimer()
        if (fromPlaylist) {
            val pl = _uiState.value.scannedPlaylist
            if (pl != null) {
                val entries = pl.items.mapIndexed { i, t ->
                    QueueEntry(
                        id = "yt_${t.url}_$i",
                        title = t.title,
                        artist = t.uploader,
                        formatTag = if (_uiState.value.settings.preferOpus48k) "OPUS 48k" else "AAC 44.1k",
                        durationMs = t.durationMs,
                        sourceType = PlaybackSourceType.YOUTUBE,
                        youtubeItem = t
                    )
                }
                val idx = pl.items.indexOfFirst { it.url == item.url }.coerceAtLeast(0)
                _uiState.update { it.copy(queue = entries, queueIndex = idx, activeTab = AppTab.PLAYER, isBuffering = true, autoReleasedForSystem = false) }
            }
        } else {
            _uiState.update { it.copy(activeTab = AppTab.PLAYER, isBuffering = true, autoReleasedForSystem = false) }
        }
        scope.launch(ioDispatcher) {
            playYouTubeSingleInternal(item.url)
        }
    }

    fun playScannedPlaylistAll(shuffle: Boolean = false) {
        cancelPauseReleaseTimer()
        val pl = _uiState.value.scannedPlaylist ?: return
        if (pl.items.isEmpty()) return
        val ordered = if (shuffle) pl.items.shuffled() else pl.items
        val entries = ordered.mapIndexed { i, t ->
            QueueEntry(
                id = "yt_${t.url}_$i",
                title = t.title,
                artist = t.uploader,
                formatTag = if (_uiState.value.settings.preferOpus48k) "OPUS 48k" else "AAC 44.1k",
                durationMs = t.durationMs,
                sourceType = PlaybackSourceType.YOUTUBE,
                youtubeItem = t
            )
        }
        _uiState.update {
            it.copy(
                shuffleEnabled = shuffle,
                queue = entries,
                queueIndex = 0,
                activeTab = AppTab.PLAYER,
                isBuffering = true,
                autoReleasedForSystem = false
            )
        }
        scope.launch(ioDispatcher) {
            playYouTubeSingleInternal(ordered.first().url)
        }
    }

    private suspend fun playYouTubeSingleInternal(url: String, seekAfterStartMs: Long = 0L) {
        lastPlayedTarget = ResumeTarget.YouTubeTarget(url)
        syncNativePeqToBackend()
        val st = _uiState.value
        val res = backend.playYouTubeUrl(
            input = url,
            preferOpus48k = st.settings.preferOpus48k,
            startupVolumeCap = st.settings.startupVolumeCap,
            onProgress = { posMs, durMs ->
                _uiState.update { cur ->
                    cur.copy(positionMs = posMs, durationMs = if (durMs > 0L) durMs else cur.durationMs)
                }
            },
            onCompleted = {
                handleTrackFinishedNaturally(lastYouTubeUrl = url)
            }
        )
        _uiState.update { it.copy(isResolvingYouTube = false) }
        if (res.success) {
            val ytItem = YouTubeTrackItem(
                title = res.title,
                uploader = res.artist,
                url = url,
                durationMs = res.durationMs
            )
            _uiState.update { cur ->
                val updatedRecent = (listOf(ytItem) + cur.recentYouTubeTracks.filterNot { it.url == url }).take(15)
                cur.copy(recentYouTubeTracks = updatedRecent)
            }
        }
        applyPlaybackResult(res, PlaybackSourceType.YOUTUBE, "yt_$url", seekAfterStartMs)
    }

    private fun handleTrackFinishedNaturally(lastYouTubeUrl: String? = null) {
        val cur = _uiState.value
        if (cur.repeatEnabled) {
            if (lastYouTubeUrl != null) {
                scope.launch(ioDispatcher) { playYouTubeSingleInternal(lastYouTubeUrl) }
            } else {
                seekToMs(0L)
            }
            return
        }
        val hasNext = cur.queue.isNotEmpty() && (cur.shuffleEnabled && cur.queue.size > 1 || cur.queueIndex + 1 < cur.queue.size)
        if (hasNext) {
            skipNext()
        } else {
            // Queue finished -> cleanly release DAC back to Android ALSA instead of holding usbdevfs idle
            releaseDacForSystem(reason = "Playback finished — DAC released to Android", keepResumeState = false)
        }
    }

    private suspend fun applyPlaybackResult(
        res: PlaybackStartResult,
        source: PlaybackSourceType,
        trackId: String,
        seekAfterStartMs: Long = 0L
    ) {
        if (!res.success) {
            _uiState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    statusBanner = res.errorMessage ?: "Playback failed"
                )
            }
            appendLog("Playback failed: ${res.errorMessage}")
            return
        }
        val peqOn = _uiState.value.peqEngineActive
        val effectiveBitPerfect = res.bitPerfect && !peqOn
        _uiState.update {
            it.copy(
                dacConnected = true,
                dacName = res.dacName,
                driverOwner = DriverOwner.NOT_UAPP_DIRECT,
                dacHardwareInfo = res.dacHardwareInfo ?: it.dacHardwareInfo.copy(
                    connected = true,
                    deviceName = res.dacName,
                    isExclusiveClaimed = true,
                    currentSampleRate = res.sampleRateHz,
                    currentBitDepth = res.bitDepth
                ),
                sampleRateHz = res.sampleRateHz,
                bitDepth = res.bitDepth,
                bitPerfectActive = effectiveBitPerfect,
                sourceType = source,
                trackTitle = res.title,
                trackArtist = res.artist,
                trackFormatBadge = res.formatBadge,
                currentTrackId = trackId,
                isPlaying = true,
                isPaused = false,
                isBuffering = false,
                autoReleasedForSystem = false,
                positionMs = seekAfterStartMs,
                durationMs = res.durationMs,
                telemetry = (res.telemetry ?: it.telemetry).copy(peqActive = peqOn),
                statusBanner = if (peqOn) {
                    "Playing ${res.title} · PEQ (${it.usbDacPreset.label})"
                } else {
                    "Playing ${res.title} · Bit-Perfect"
                }
            )
        }
        if (seekAfterStartMs > 0L) {
            runCatching { backend.seekToMs(seekAfterStartMs) }
        }
        appendLog(
            "Playing [${source.name}] ${res.title} (${res.sampleRateHz}Hz/${res.bitDepth}b, bitPerfect=$effectiveBitPerfect, peq=$peqOn)"
        )
    }

    fun togglePlayPause() {
        val cur = _uiState.value
        if (cur.autoReleasedForSystem && lastPlayedTarget != null) {
            resumeFromAutoRelease()
            return
        }
        if (cur.sourceType == PlaybackSourceType.IDLE) {
            val firstLocal = cur.localTracks.firstOrNull()
            if (firstLocal != null) {
                playLocalTrack(firstLocal)
            } else {
                _uiState.update { it.copy(statusBanner = "Select a local FLAC/WAV or YouTube track first") }
            }
            return
        }
        val nextPaused = !cur.isPaused
        _uiState.update {
            it.copy(
                isPaused = nextPaused,
                isPlaying = !nextPaused,
                savedResumePositionMs = if (nextPaused) cur.positionMs else it.savedResumePositionMs
            )
        }
        scope.launch(ioDispatcher) {
            backend.setPaused(nextPaused)
        }
        if (nextPaused) {
            appendLog("Playback paused (position=${formatTimeMs(cur.positionMs)})")
            if (cur.settings.autoReleaseOnPause) {
                schedulePauseAutoRelease()
            }
        } else {
            cancelPauseReleaseTimer()
            appendLog("Playback resumed")
        }
    }

    private fun schedulePauseAutoRelease() {
        cancelPauseReleaseTimer()
        if (pauseAutoReleaseDelayMs <= 0L) {
            releaseDacForSystem("Paused — DAC released to Android", keepResumeState = true)
            return
        }
        pauseReleaseJob = scope.launch(ioDispatcher) {
            delay(pauseAutoReleaseDelayMs)
            val st = _uiState.value
            if (st.isPaused && st.settings.autoReleaseOnPause && st.driverOwner == DriverOwner.NOT_UAPP_DIRECT) {
                releaseDacForSystem("Paused idle — DAC released to Android", keepResumeState = true)
            }
        }
    }

    private fun cancelPauseReleaseTimer() {
        pauseReleaseJob?.cancel()
        pauseReleaseJob = null
    }

    fun onAppBackgrounded() {
        val cur = _uiState.value
        if (cur.isPaused && cur.settings.autoReleaseOnPause && cur.driverOwner == DriverOwner.NOT_UAPP_DIRECT) {
            cancelPauseReleaseTimer()
            releaseDacForSystem("App backgrounded while paused — DAC released to Android", keepResumeState = true)
        }
    }

    fun onAudioFocusLost(permanent: Boolean) {
        val cur = _uiState.value
        if (!cur.settings.autoReleaseDacOnFocusLoss) return
        if (cur.driverOwner != DriverOwner.NOT_UAPP_DIRECT && !cur.isPlaying && !cur.isPaused) return
        cancelPauseReleaseTimer()
        val reason = if (permanent) {
            "Audio focus lost — DAC released to Android"
        } else {
            "Transient audio focus lost — DAC released to Android"
        }
        releaseDacForSystem(reason, keepResumeState = true)
    }

    private fun releaseDacForSystem(reason: String, keepResumeState: Boolean) {
        val snapshotPos = _uiState.value.positionMs
        scope.launch(ioDispatcher) {
            val rebind = backend.stopAndRebind()
            _uiState.update { cur ->
                cur.copy(
                    isPlaying = false,
                    isPaused = false,
                    isBuffering = false,
                    bitPerfectActive = false,
                    autoReleasedForSystem = keepResumeState && lastPlayedTarget != null,
                    savedResumePositionMs = if (keepResumeState) snapshotPos else 0L,
                    positionMs = if (keepResumeState) snapshotPos else 0L,
                    sampleRateHz = 0,
                    bitDepth = 0,
                    driverOwner = if (cur.dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE,
                    dacHardwareInfo = cur.dacHardwareInfo.copy(
                        isExclusiveClaimed = false,
                        currentSampleRate = 0,
                        currentBitDepth = 0
                    ),
                    telemetry = cur.telemetry.copy(running = false),
                    sourceType = if (keepResumeState) cur.sourceType else PlaybackSourceType.IDLE,
                    statusBanner = "$reason ($rebind)"
                )
            }
            appendLog("AUTO-RELEASE: $reason [$rebind]")
            refreshHardwareStatus()
        }
    }

    private fun resumeFromAutoRelease() {
        val target = lastPlayedTarget ?: return
        val resumeMs = _uiState.value.savedResumePositionMs
        appendLog("Auto-reclaiming USB DAC & resuming at ${formatTimeMs(resumeMs)}")
        when (target) {
            is ResumeTarget.LocalTrackTarget -> playLocalTrack(target.track, seekAfterStartMs = resumeMs)
            is ResumeTarget.LocalUriTarget -> playPickedUri(target.uri, target.displayName, seekAfterStartMs = resumeMs)
            is ResumeTarget.LocalPathTarget -> playLocalPath(target.path, seekAfterStartMs = resumeMs)
            is ResumeTarget.YouTubeTarget -> {
                _uiState.update { it.copy(isBuffering = true, autoReleasedForSystem = false) }
                scope.launch(ioDispatcher) { playYouTubeSingleInternal(target.url, seekAfterStartMs = resumeMs) }
            }
        }
    }

    fun seekToFraction(fraction: Float) {
        val dur = _uiState.value.durationMs
        if (dur <= 0L) return
        val targetMs = (dur * fraction.coerceIn(0f, 1f)).toLong()
        seekToMs(targetMs)
    }

    fun seekToMs(positionMs: Long) {
        val dur = _uiState.value.durationMs
        val clamped = if (dur > 0L) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
        _uiState.update { it.copy(positionMs = clamped, savedResumePositionMs = clamped) }
        if (!_uiState.value.autoReleasedForSystem) {
            scope.launch(ioDispatcher) {
                backend.seekToMs(clamped)
            }
        }
    }

    fun skipNext() {
        val cur = _uiState.value
        if (cur.queue.isEmpty()) return
        val nextIdx = if (cur.shuffleEnabled && cur.queue.size > 1) {
            (cur.queue.indices - cur.queueIndex).random()
        } else {
            val candidate = cur.queueIndex + 1
            if (candidate < cur.queue.size) candidate else if (cur.repeatEnabled) 0 else return
        }
        playQueueIndex(nextIdx)
    }

    fun skipPrevious() {
        val cur = _uiState.value
        if (cur.positionMs > 4000L) {
            seekToMs(0L)
            return
        }
        if (cur.queue.isEmpty()) return
        val prevIdx = if (cur.queueIndex > 0) cur.queueIndex - 1 else cur.queue.lastIndex
        playQueueIndex(prevIdx)
    }

    private fun playQueueIndex(index: Int) {
        cancelPauseReleaseTimer()
        val cur = _uiState.value
        val entry = cur.queue.getOrNull(index) ?: return
        _uiState.update { it.copy(queueIndex = index, currentTrackId = entry.id, isBuffering = true, autoReleasedForSystem = false) }
        when (entry.sourceType) {
            PlaybackSourceType.LOCAL_FILE -> entry.localTrack?.let { track ->
                lastPlayedTarget = ResumeTarget.LocalTrackTarget(track, entry.id)
                scope.launch(ioDispatcher) {
                    syncNativePeqToBackend()
                    val res = backend.playLocalTrack(track, _uiState.value.settings.startupVolumeCap)
                    applyPlaybackResult(res, PlaybackSourceType.LOCAL_FILE, entry.id)
                }
            }
            PlaybackSourceType.YOUTUBE -> entry.youtubeItem?.let { item ->
                scope.launch(ioDispatcher) { playYouTubeSingleInternal(item.url) }
            }
            PlaybackSourceType.IDLE -> Unit
        }
    }

    fun toggleShuffle() {
        _uiState.update { it.copy(shuffleEnabled = !it.shuffleEnabled) }
    }

    fun toggleRepeat() {
        _uiState.update { it.copy(repeatEnabled = !it.repeatEnabled) }
    }

    fun toggleFavorite(trackId: String = _uiState.value.currentTrackId) {
        if (trackId.isBlank()) return
        _uiState.update { st ->
            val next = if (trackId in st.favoriteTrackIds) st.favoriteTrackIds - trackId else st.favoriteTrackIds + trackId
            st.copy(favoriteTrackIds = next)
        }
    }

    fun setHardwareVolume(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        if (clamped > 0) preMuteVolume = clamped
        _uiState.update { it.copy(hardwareVolumePercent = clamped, isMuted = clamped == 0) }
        scope.launch(ioDispatcher) {
            val db = backend.setHardwareVolume(clamped)
            if (db != null) {
                _uiState.update { it.copy(hardwareVolumeDb = db) }
            }
        }
    }

    fun toggleMute() {
        val cur = _uiState.value
        if (cur.isMuted || cur.hardwareVolumePercent == 0) {
            setHardwareVolume(preMuteVolume.coerceAtLeast(15))
        } else {
            preMuteVolume = cur.hardwareVolumePercent
            setHardwareVolume(0)
        }
    }

    fun stopAndRebind() {
        cancelPauseReleaseTimer()
        lastPlayedTarget = null
        scope.launch(ioDispatcher) {
            val msg = backend.stopAndRebind()
            _uiState.update { cur ->
                cur.copy(
                    isPlaying = false,
                    isPaused = false,
                    isBuffering = false,
                    autoReleasedForSystem = false,
                    savedResumePositionMs = 0L,
                    bitPerfectActive = false,
                    sampleRateHz = 0,
                    bitDepth = 0,
                    driverOwner = if (cur.dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE,
                    dacHardwareInfo = cur.dacHardwareInfo.copy(
                        isExclusiveClaimed = false,
                        currentSampleRate = 0,
                        currentBitDepth = 0
                    ),
                    telemetry = cur.telemetry.copy(running = false),
                    sourceType = PlaybackSourceType.IDLE,
                    positionMs = 0L,
                    statusBanner = "DAC released to Android ($msg)"
                )
            }
            appendLog("STOP + REBIND: $msg")
            refreshHardwareStatus()
        }
    }

    /**
     * Audit Fix #1: Switching between USB DAC and Phone Speaker NEVER wipes the saved preset.
     * Each profile restores its own persisted preset & PEQ bands cleanly.
     */
    fun selectDspProfile(mode: DspProfileMode) {
        userManuallyPickedDspProfile = true
        _uiState.update { it.copy(dspProfile = mode) }
        val targetPreset = if (mode == DspProfileMode.USB_DAC) {
            _uiState.value.usbDacPreset
        } else {
            _uiState.value.speakerPreset
        }
        scope.launch(ioDispatcher) {
            val msg = backend.applyDspProfile(mode, targetPreset)
            val snap = runCatching { backend.refreshHardwareStatus().dspSnapshot }.getOrNull()
            _uiState.update {
                it.copy(
                    samsungDspSnapshot = snap ?: it.samsungDspSnapshot,
                    statusBanner = "DSP profile -> ${mode.label} (${targetPreset.label})"
                )
            }
            appendLog("DSP Profile [${mode.label} / ${targetPreset.label}]: $msg")
        }
    }

    /**
     * Strict 2-way coupling between Bit-Perfect Output and USB DAC DSP presets.
     */
    fun selectDspPreset(preset: DspEqPreset) {
        val cur = _uiState.value
        if (cur.dspProfile == DspProfileMode.USB_DAC) {
            val isOff = preset == DspEqPreset.OFF_BIT_PERFECT
            val nextLastNonOff = if (isOff) cur.settings.lastNonOffUsbPresetKey else preset.name
            val nextSettings = cur.settings.copy(
                bitPerfectOutput = isOff,
                usbDacPresetKey = preset.name,
                lastNonOffUsbPresetKey = nextLastNonOff
            )
            _uiState.update { st ->
                val updated = st.copy(settings = nextSettings)
                val activeDirect = updated.driverOwner == DriverOwner.NOT_UAPP_DIRECT && (updated.isPlaying || updated.isPaused)
                updated.copy(
                    bitPerfectActive = activeDirect && isOff,
                    telemetry = updated.telemetry.copy(peqActive = !isOff),
                    statusBanner = if (isOff) {
                        "Bit-Perfect Output ON (PEQ bypassed)"
                    } else {
                        "USB PEQ -> ${preset.label} (Bit-Perfect OFF)"
                    }
                )
            }
            scope.launch {
                preferences.setBitPerfectAndUsbPreset(
                    bitPerfect = isOff,
                    usbPresetKey = preset.name,
                    lastNonOffKey = if (isOff) null else preset.name
                )
            }
            val bands = if (preset == DspEqPreset.CUSTOM) nextSettings.usbDacCustomBands else preset.gainsDb
            scope.launch(ioDispatcher) {
                backend.setNativePeq(enabled = !isOff, gainsDb = bands)
                val ok = backend.applyEqualizerPreset(DspProfileMode.USB_DAC, preset)
                appendLog("USB DAC Preset -> ${preset.label} (nativePeq=${!isOff}, saOk=$ok)")
            }
        } else {
            val nextSettings = cur.settings.copy(speakerPresetKey = preset.name)
            _uiState.update {
                it.copy(
                    settings = nextSettings,
                    statusBanner = "Phone Speaker EQ -> ${preset.label}"
                )
            }
            scope.launch { preferences.setSpeakerPreset(preset.name) }
            scope.launch(ioDispatcher) {
                val ok = backend.applyEqualizerPreset(DspProfileMode.PHONE_SPEAKER, preset)
                appendLog("Phone Speaker Preset -> ${preset.label} (saOk=$ok)")
            }
        }
    }

    fun updatePeqBand(bandIndex: Int, gainDb: Float) {
        val cur = _uiState.value
        val snapped = ((gainDb.coerceIn(-6f, 6f) * 2f).roundToInt()) / 2f
        val updatedBands = cur.peqBandsDb.toMutableList()
        if (bandIndex !in updatedBands.indices) return
        updatedBands[bandIndex] = snapped

        if (cur.dspProfile == DspProfileMode.USB_DAC) {
            val nextSettings = cur.settings.copy(
                bitPerfectOutput = false,
                usbDacPresetKey = DspEqPreset.CUSTOM.name,
                lastNonOffUsbPresetKey = DspEqPreset.CUSTOM.name,
                usbDacCustomBands = updatedBands
            )
            _uiState.update { st ->
                st.copy(
                    settings = nextSettings,
                    bitPerfectActive = false,
                    telemetry = st.telemetry.copy(peqActive = true)
                )
            }
            scope.launch { preferences.setUsbCustomBands(updatedBands) }
            scope.launch(ioDispatcher) {
                backend.setNativePeq(enabled = true, gainsDb = updatedBands)
            }
        } else {
            val nextSettings = cur.settings.copy(
                speakerPresetKey = DspEqPreset.CUSTOM.name,
                speakerCustomBands = updatedBands
            )
            _uiState.update { it.copy(settings = nextSettings) }
            scope.launch { preferences.setSpeakerCustomBands(updatedBands) }
        }
    }

    fun setBitPerfectOutput(enabled: Boolean) {
        val cur = _uiState.value
        val restoredPreset = DspEqPreset.fromKey(cur.settings.lastNonOffUsbPresetKey, DspEqPreset.HARMAN)
            .let { if (it == DspEqPreset.OFF_BIT_PERFECT) DspEqPreset.HARMAN else it }
        val targetPreset = if (enabled) DspEqPreset.OFF_BIT_PERFECT else restoredPreset
        val nextSettings = cur.settings.copy(
            bitPerfectOutput = enabled,
            usbDacPresetKey = targetPreset.name
        )
        _uiState.update { st ->
            val updated = st.copy(settings = nextSettings)
            val activeDirect = updated.driverOwner == DriverOwner.NOT_UAPP_DIRECT && (updated.isPlaying || updated.isPaused)
            updated.copy(
                bitPerfectActive = activeDirect && enabled,
                telemetry = updated.telemetry.copy(peqActive = !enabled),
                statusBanner = if (enabled) {
                    "Bit-Perfect Output ON (PEQ bypassed)"
                } else {
                    "Bit-Perfect OFF · PEQ restored (${targetPreset.label})"
                }
            )
        }
        scope.launch {
            preferences.setBitPerfectAndUsbPreset(bitPerfect = enabled, usbPresetKey = targetPreset.name)
        }
        val bands = if (targetPreset == DspEqPreset.CUSTOM) nextSettings.usbDacCustomBands else targetPreset.gainsDb
        scope.launch(ioDispatcher) {
            backend.setNativePeq(enabled = !enabled, gainsDb = bands)
            appendLog("Bit-Perfect toggle -> $enabled (USB preset=${targetPreset.label})")
        }
    }

    private suspend fun syncNativePeqToBackend() {
        val st = _uiState.value
        backend.setNativePeq(enabled = st.peqEngineActive, gainsDb = st.usbDacBandsDb)
    }

    fun setAutoUsbDspClean(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(autoUsbDspClean = enabled)) }
        scope.launch { preferences.setAutoUsbDspClean(enabled) }
    }

    fun setAutoRestoreEveryday(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(autoRestoreEveryday = enabled)) }
        scope.launch { preferences.setAutoRestoreEveryday(enabled) }
    }

    fun setPreferOpus48k(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(preferOpus48k = enabled)) }
        scope.launch { preferences.setPreferOpus48k(enabled) }
    }

    fun setGaplessPlayback(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(gaplessPlayback = enabled)) }
        scope.launch { preferences.setGaplessPlayback(enabled) }
    }

    fun setHardwareVolumeControl(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(hardwareVolumeControl = enabled)) }
        scope.launch { preferences.setHardwareVolumeControl(enabled) }
    }

    fun setStartupVolumeCap(percent: Int) {
        val clamped = percent.coerceIn(5, 100)
        _uiState.update { it.copy(settings = it.settings.copy(startupVolumeCap = clamped)) }
        scope.launch { preferences.setStartupVolumeCap(clamped) }
    }

    fun setFullscreenImmersiveMode(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(fullscreenImmersiveMode = enabled)) }
        scope.launch { preferences.setFullscreenImmersiveMode(enabled) }
        appendLog("Fullscreen Immersive Mode -> $enabled")
    }

    fun setAutoReleaseDacOnFocusLoss(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(autoReleaseDacOnFocusLoss = enabled)) }
        scope.launch { preferences.setAutoReleaseDacOnFocusLoss(enabled) }
    }

    fun setAutoReleaseOnPause(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(autoReleaseOnPause = enabled)) }
        scope.launch { preferences.setAutoReleaseOnPause(enabled) }
    }

    fun runDiagnosticProbe(probe: String) {
        appendLog("Running probe: ${probe.uppercase()}...")
        scope.launch(ioDispatcher) {
            val out = runCatching { backend.runDiagnosticProbe(probe) }.getOrElse { "Error: ${it.message}" }
            _uiState.update { it.copy(statusBanner = "Probe ${probe.uppercase()} complete") }
            appendLog("=== ${probe.uppercase()} ===\n$out")
            refreshHardwareStatus()
        }
    }

    private var telemetryTickCount = 0

    fun pollTelemetryOnce() {
        telemetryTickCount++
        val cur = _uiState.value
        if (!cur.isPlaying && !cur.isPaused) {
            if (telemetryTickCount % 2 == 0) {
                refreshHardwareStatus()
            }
            return
        }
        scope.launch(ioDispatcher) {
            val (tel, progress) = runCatching { backend.pollTelemetry(cur.telemetry) }.getOrNull() ?: return@launch
            val (posMs, durMs, paused) = progress
            val localEndedNaturally = cur.sourceType == PlaybackSourceType.LOCAL_FILE &&
                cur.isPlaying &&
                !paused &&
                !tel.running &&
                cur.telemetry.running

            if (localEndedNaturally) {
                handleTrackFinishedNaturally()
                return@launch
            }

            _uiState.update { st ->
                val activeDirect = st.driverOwner == DriverOwner.NOT_UAPP_DIRECT && (tel.running || paused)
                st.copy(
                    telemetry = tel,
                    positionMs = if (st.sourceType == PlaybackSourceType.LOCAL_FILE && posMs >= 0L) posMs else st.positionMs,
                    durationMs = if (durMs > 0L) durMs else st.durationMs,
                    isPaused = paused,
                    isPlaying = tel.running && !paused,
                    bitPerfectActive = activeDirect && !st.peqEngineActive
                )
            }
        }
    }

    fun clearLogs() {
        _uiState.update { it.copy(debugLogs = emptyList()) }
    }

    fun appendLog(msg: String) {
        _uiState.update { st ->
            st.copy(debugLogs = (st.debugLogs + msg).takeLast(120))
        }
    }
}

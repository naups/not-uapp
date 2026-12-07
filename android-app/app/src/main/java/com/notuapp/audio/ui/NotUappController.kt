package com.notuapp.audio.ui

import android.net.Uri
import com.notuapp.audio.AppPreferencesRepository
import com.notuapp.audio.AppThemeId
import com.notuapp.audio.LocalAudioTrack
import com.notuapp.audio.ResolvedYouTubePlaylist
import com.notuapp.audio.SamsungDspSnapshot
import com.notuapp.audio.YouTubeResolver
import com.notuapp.audio.YouTubeTrackItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    val telemetry: SignalPathTelemetry? = null,
    val errorMessage: String? = null
)

data class HardwareStatusSnapshot(
    val dacConnected: Boolean,
    val dacName: String,
    val dacSubtitle: String,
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
    suspend fun stopAndRebind(): String
    suspend fun applyDspProfile(mode: DspProfileMode): String
    suspend fun applyEqualizerPreset(mode: DspProfileMode, preset: DspEqPreset): Boolean
    suspend fun runDiagnosticProbe(probe: String): String
    suspend fun pollTelemetry(current: SignalPathTelemetry): Pair<SignalPathTelemetry, Triple<Long, Long, Boolean>>
}

class NotUappController(
    private val preferences: AppPreferencesRepository,
    private val backend: AudioBackendGateway,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val _uiState = MutableStateFlow(NotUappUiState())
    val uiState: StateFlow<NotUappUiState> = _uiState.asStateFlow()
    private var preMuteVolume: Int = 30

    init {
        scope.launch {
            preferences.settingsFlow.collect { loaded ->
                _uiState.update { it.copy(settings = loaded) }
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun selectTheme(theme: AppThemeId) {
        _uiState.update { it.copy(settings = it.settings.copy(theme = theme)) }
        scope.launch { preferences.setTheme(theme) }
        appendLog("Theme switched -> ${theme.displayName}")
    }

    fun toggleSignalPathSheet(show: Boolean) {
        _uiState.update { it.copy(showSignalPathSheet = show) }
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
            _uiState.update {
                it.copy(
                    dacConnected = snap.dacConnected,
                    dacName = snap.dacName,
                    dacProductSubtitle = snap.dacSubtitle,
                    hardwareVolumePercent = snap.volumePercent,
                    hardwareVolumeDb = snap.volumeDb,
                    samsungDspSnapshot = snap.dspSnapshot,
                    dspProfile = if (snap.dacConnected) DspProfileMode.USB_DAC else DspProfileMode.PHONE_SPEAKER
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

    fun playLocalTrack(track: LocalAudioTrack) {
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
        _uiState.update {
            it.copy(
                queue = entries,
                queueIndex = idx,
                currentTrackId = entries[idx].id,
                activeTab = AppTab.PLAYER,
                isBuffering = true
            )
        }
        scope.launch(ioDispatcher) {
            val cap = _uiState.value.settings.startupVolumeCap
            val res = backend.playLocalTrack(track, cap)
            applyPlaybackResult(res, PlaybackSourceType.LOCAL_FILE, "local_${track.id}")
        }
    }

    fun playPickedUri(uri: Uri, displayName: String) {
        _uiState.update { it.copy(activeTab = AppTab.PLAYER, isBuffering = true) }
        scope.launch(ioDispatcher) {
            val cap = _uiState.value.settings.startupVolumeCap
            val res = backend.playLocalUri(uri, displayName, cap)
            applyPlaybackResult(res, PlaybackSourceType.LOCAL_FILE, uri.toString())
        }
    }

    fun playLocalPath(path: String) {
        _uiState.update { it.copy(activeTab = AppTab.PLAYER, isBuffering = true) }
        scope.launch(ioDispatcher) {
            val cap = _uiState.value.settings.startupVolumeCap
            val res = backend.playLocalPath(path, cap)
            applyPlaybackResult(res, PlaybackSourceType.LOCAL_FILE, path)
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
                _uiState.update { it.copy(queue = entries, queueIndex = idx, activeTab = AppTab.PLAYER, isBuffering = true) }
            }
        } else {
            _uiState.update { it.copy(activeTab = AppTab.PLAYER, isBuffering = true) }
        }
        scope.launch(ioDispatcher) {
            playYouTubeSingleInternal(item.url)
        }
    }

    fun playScannedPlaylistAll(shuffle: Boolean = false) {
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
                isBuffering = true
            )
        }
        scope.launch(ioDispatcher) {
            playYouTubeSingleInternal(ordered.first().url)
        }
    }

    private suspend fun playYouTubeSingleInternal(url: String) {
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
                if (_uiState.value.repeatEnabled) {
                    scope.launch(ioDispatcher) { playYouTubeSingleInternal(url) }
                } else {
                    skipNext()
                }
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
        applyPlaybackResult(res, PlaybackSourceType.YOUTUBE, "yt_$url")
    }

    private fun applyPlaybackResult(res: PlaybackStartResult, source: PlaybackSourceType, trackId: String) {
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
        _uiState.update {
            it.copy(
                dacConnected = true,
                dacName = res.dacName,
                sampleRateHz = res.sampleRateHz,
                bitDepth = res.bitDepth,
                bitPerfectActive = res.bitPerfect,
                sourceType = source,
                trackTitle = res.title,
                trackArtist = res.artist,
                trackFormatBadge = res.formatBadge,
                currentTrackId = trackId,
                isPlaying = true,
                isPaused = false,
                isBuffering = false,
                positionMs = 0L,
                durationMs = res.durationMs,
                telemetry = res.telemetry ?: it.telemetry,
                statusBanner = "Playing ${res.title}"
            )
        }
        appendLog("Playing [${source.name}] ${res.title} (${res.sampleRateHz}Hz/${res.bitDepth}b, bitPerfect=${res.bitPerfect})")
    }

    fun togglePlayPause() {
        val cur = _uiState.value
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
        _uiState.update { it.copy(isPaused = nextPaused, isPlaying = !nextPaused) }
        scope.launch(ioDispatcher) {
            backend.setPaused(nextPaused)
        }
        appendLog(if (nextPaused) "Playback paused (USB clock lock retained)" else "Playback resumed")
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
        _uiState.update { it.copy(positionMs = clamped) }
        scope.launch(ioDispatcher) {
            backend.seekToMs(clamped)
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
        val cur = _uiState.value
        val entry = cur.queue.getOrNull(index) ?: return
        _uiState.update { it.copy(queueIndex = index, currentTrackId = entry.id, isBuffering = true) }
        when (entry.sourceType) {
            PlaybackSourceType.LOCAL_FILE -> entry.localTrack?.let { track ->
                scope.launch(ioDispatcher) {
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
        scope.launch(ioDispatcher) {
            val msg = backend.stopAndRebind()
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    isPaused = false,
                    isBuffering = false,
                    bitPerfectActive = false,
                    sourceType = PlaybackSourceType.IDLE,
                    positionMs = 0L,
                    statusBanner = "DAC released to Android ($msg)"
                )
            }
            appendLog("STOP + REBIND: $msg")
        }
    }

    fun selectDspProfile(mode: DspProfileMode) {
        _uiState.update { it.copy(dspProfile = mode) }
        scope.launch(ioDispatcher) {
            val msg = backend.applyDspProfile(mode)
            val snap = runCatching { backend.refreshHardwareStatus().dspSnapshot }.getOrNull()
            _uiState.update {
                it.copy(
                    samsungDspSnapshot = snap ?: it.samsungDspSnapshot,
                    statusBanner = "DSP profile -> ${mode.label}"
                )
            }
            appendLog("DSP Profile [${mode.label}]: $msg")
        }
    }

    fun selectDspPreset(preset: DspEqPreset) {
        _uiState.update { it.copy(dspPreset = preset, peqBandsDb = preset.gainsDb) }
        scope.launch(ioDispatcher) {
            val ok = backend.applyEqualizerPreset(_uiState.value.dspProfile, preset)
            appendLog("DSP Preset -> ${preset.label} (providerOk=$ok)")
        }
    }

    fun updatePeqBand(bandIndex: Int, gainDb: Float) {
        val current = _uiState.value.peqBandsDb.toMutableList()
        if (bandIndex !in current.indices) return
        current[bandIndex] = gainDb.coerceIn(-6f, 6f)
        _uiState.update { it.copy(peqBandsDb = current) }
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

    fun setBitPerfectOutput(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(bitPerfectOutput = enabled)) }
        scope.launch { preferences.setBitPerfectOutput(enabled) }
    }

    fun setStartupVolumeCap(percent: Int) {
        val clamped = percent.coerceIn(5, 100)
        _uiState.update { it.copy(settings = it.settings.copy(startupVolumeCap = clamped)) }
        scope.launch { preferences.setStartupVolumeCap(clamped) }
    }

    fun runDiagnosticProbe(probe: String) {
        appendLog("Running probe: ${probe.uppercase()}...")
        scope.launch(ioDispatcher) {
            val out = runCatching { backend.runDiagnosticProbe(probe) }.getOrElse { "Error: ${it.message}" }
            _uiState.update { it.copy(statusBanner = "Probe ${probe.uppercase()} complete") }
            appendLog("=== ${probe.uppercase()} ===\n$out")
        }
    }

    fun pollTelemetryOnce() {
        val cur = _uiState.value
        if (!cur.isPlaying && !cur.isPaused) return
        scope.launch(ioDispatcher) {
            val (tel, progress) = runCatching { backend.pollTelemetry(cur.telemetry) }.getOrNull() ?: return@launch
            val (posMs, durMs, paused) = progress
            _uiState.update { st ->
                st.copy(
                    telemetry = tel,
                    positionMs = if (st.sourceType == PlaybackSourceType.LOCAL_FILE && posMs >= 0L) posMs else st.positionMs,
                    durationMs = if (durMs > 0L) durMs else st.durationMs,
                    isPaused = paused,
                    isPlaying = tel.running && !paused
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

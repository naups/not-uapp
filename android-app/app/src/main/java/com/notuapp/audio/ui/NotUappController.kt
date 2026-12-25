package com.notuapp.audio.ui

import android.net.Uri
import com.notuapp.audio.AppPreferencesRepository
import com.notuapp.audio.AppThemeId
import com.notuapp.audio.DriverOwner
import com.notuapp.audio.LocalAudioTrack
import com.notuapp.audio.UserAppSettings
import com.notuapp.audio.YouTubeResolver
import com.notuapp.audio.YouTubeTrackItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

private sealed class ResumeTarget {
    data class LocalTrackTarget(val track: LocalAudioTrack, override val trackId: String) : ResumeTarget()
    data class LocalUriTarget(val uri: Uri, val displayName: String) : ResumeTarget()
    data class LocalPathTarget(val path: String) : ResumeTarget()
    data class YouTubeTarget(val url: String) : ResumeTarget()

    val sourceType: PlaybackSourceType
        get() = if (this is YouTubeTarget) PlaybackSourceType.YOUTUBE else PlaybackSourceType.LOCAL_FILE

    open val trackId: String
        get() = when (this) {
            is LocalTrackTarget -> trackId
            is LocalUriTarget -> uri.toString()
            is LocalPathTarget -> path
            is YouTubeTarget -> "yt_$url"
        }
}

class NotUappController(
    private val preferences: AppPreferencesRepository,
    private val backend: AudioBackendGateway,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pauseAutoReleaseDelayMs: Long = 2000L,
    private val isStreamDraining: () -> Boolean = { false }
) {
    private val _uiState = MutableStateFlow(NotUappUiState())
    val uiState: StateFlow<NotUappUiState> = _uiState.asStateFlow()

    @Volatile private var preMuteVolume: Int = 30
    @Volatile private var userManuallyPickedDspProfile: Boolean = false
    @Volatile private var lastPlayedTarget: ResumeTarget? = null
    @Volatile private var uiVisible: Boolean = true

    private val playbackGeneration = AtomicLong(0L)
    private val telemetryTickCount = AtomicInteger(0)
    private val pollInFlight = AtomicBoolean(false)
    private val initialSettingsLoaded = CompletableDeferred<UserAppSettings>()
    private val playbackMutex = Mutex()

    private var pauseReleaseJob: Job? = null
    private var playbackJob: Job? = null
    private var resolveJob: Job? = null
    private var hardwareRefreshJob: Job? = null
    private var dspJob: Job? = null
    private var volumeJob: Job? = null
    private var seekJob: Job? = null
    private var scanJob: Job? = null
    private var peqPersistJob: Job? = null
    private var telemetryLoopJob: Job? = null

    init {
        scope.launch {
            preferences.settingsFlow.collect { loaded ->
                if (!initialSettingsLoaded.isCompleted) initialSettingsLoaded.complete(loaded)
                _uiState.update { st ->
                    val updated = st.copy(settings = loaded)
                    updated.copy(bitPerfectActive = computeBitPerfectActive(updated))
                }
            }
        }
        scope.launch(ioDispatcher) {
            _uiState
                .map { it.peqEngineActive to it.usbDacBandsDb }
                .distinctUntilChanged()
                .collectLatest { (enabled, bands) ->
                    runCatching { backend.setNativePeq(enabled, bands) }
                }
        }
        startTelemetryLoop()
    }

    fun setUiVisible(visible: Boolean) {
        uiVisible = visible
    }

    private fun startTelemetryLoop() {
        telemetryLoopJob?.cancel()
        telemetryLoopJob = scope.launch {
            while (isActive) {
                delay(1000L)
                val st = _uiState.value
                if (st.isPlaying || st.isPaused || uiVisible) {
                    pollTelemetryOnce()
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun awaitInitialSettings(): UserAppSettings {
        if (initialSettingsLoaded.isCompleted) return initialSettingsLoaded.getCompleted()
        return withTimeoutOrNull(1500L) { initialSettingsLoaded.await() } ?: _uiState.value.settings
    }

    private fun computeBitPerfectActive(st: NotUappUiState): Boolean =
        st.driverOwner == DriverOwner.NOT_UAPP_DIRECT && (st.isPlaying || st.isPaused) && st.bitPerfectCapable && !st.peqEngineActive

    private fun buildYouTubeQueueEntries(items: List<YouTubeTrackItem>): List<QueueEntry> {
        val fmtTag = if (_uiState.value.settings.preferOpus48k) "OPUS 48k" else "AAC 44.1k"
        return items.mapIndexed { i, item ->
            QueueEntry("yt_${item.url}_$i", item.title, item.uploader, fmtTag, item.durationMs, PlaybackSourceType.YOUTUBE, youtubeItem = item)
        }
    }

    private fun persistAsync(block: suspend () -> Unit) {
        scope.launch { runCatching { block() } }
    }

    private fun updateSetting(transform: (UserAppSettings) -> UserAppSettings, persist: suspend () -> Unit) {
        _uiState.update { it.copy(settings = transform(it.settings)) }
        persistAsync(persist)
    }

    private fun playTarget(
        target: ResumeTarget,
        seekAfterStartMs: Long = 0L,
        wasAutoReleaseResume: Boolean = false
    ) {
        when (target) {
            is ResumeTarget.LocalTrackTarget -> playLocalTrack(target.track, seekAfterStartMs, wasAutoReleaseResume)
            is ResumeTarget.LocalUriTarget -> playPickedUri(target.uri, target.displayName, seekAfterStartMs, wasAutoReleaseResume)
            is ResumeTarget.LocalPathTarget -> playLocalPath(target.path, seekAfterStartMs, wasAutoReleaseResume)
            is ResumeTarget.YouTubeTarget -> {
                _uiState.update { it.copy(isBuffering = true, autoReleasedForSystem = false) }
                launchYouTubeSingle(target.url, seekAfterStartMs, wasAutoReleaseResume)
            }
        }
    }

    private fun launchPlaybackTask(
        target: ResumeTarget,
        seekAfterStartMs: Long = 0L,
        wasAutoReleaseResume: Boolean = false,
        starter: suspend (gen: Long, settings: UserAppSettings) -> PlaybackStartResult
    ) {
        cancelPauseReleaseTimer()
        playbackJob?.cancel()
        resolveJob?.cancel()
        val gen = playbackGeneration.incrementAndGet()
        lastPlayedTarget = target
        playbackJob = scope.launch(ioDispatcher) {
            playbackMutex.withLock {
                if (gen != playbackGeneration.get()) return@withLock
                try {
                    val settings = awaitInitialSettings()
                    if (gen != playbackGeneration.get()) return@withLock
                    val st = _uiState.value
                    runCatching { backend.setNativePeq(st.peqEngineActive, st.usbDacBandsDb) }
                    val res = starter(gen, settings)
                    if (gen != playbackGeneration.get()) return@withLock
                    applyPlaybackResult(res, target.sourceType, target.trackId, seekAfterStartMs, wasAutoReleaseResume)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (gen != playbackGeneration.get()) return@withLock
                    applyPlaybackResult(
                        PlaybackStartResult(false, errorMessage = e.message ?: e.javaClass.simpleName),
                        target.sourceType, target.trackId, seekAfterStartMs, wasAutoReleaseResume
                    )
                }
            }
        }
    }

    private fun releasePlaybackState(
        driverOwner: (NotUappUiState) -> DriverOwner,
        keepResume: Boolean,
        clearTarget: Boolean,
        statusBanner: String,
        tryRebind: Boolean,
        disconnected: Boolean = false
    ) {
        cancelPauseReleaseTimer()
        playbackJob?.cancel()
        resolveJob?.cancel()
        playbackGeneration.incrementAndGet()
        if (clearTarget) lastPlayedTarget = null
        val snapshotPos = _uiState.value.positionMs
        val retainResume = keepResume && lastPlayedTarget != null

        _uiState.update { cur ->
            cur.copy(
                dacConnected = if (disconnected) false else cur.dacConnected,
                isPlaying = false,
                isPaused = false,
                isBuffering = false,
                isResolvingYouTube = false,
                bitPerfectCapable = false,
                bitPerfectActive = false,
                autoReleasedForSystem = retainResume,
                savedResumePositionMs = if (retainResume) snapshotPos else 0L,
                positionMs = if (retainResume) snapshotPos else 0L,
                sampleRateHz = 0,
                bitDepth = 0,
                driverOwner = driverOwner(cur),
                dacHardwareInfo = cur.dacHardwareInfo.copy(
                    connected = if (disconnected) false else cur.dacHardwareInfo.connected,
                    isExclusiveClaimed = false,
                    currentSampleRate = 0,
                    currentBitDepth = 0
                ),
                telemetry = SignalPathTelemetry(),
                sourceType = if (retainResume) cur.sourceType else PlaybackSourceType.IDLE,
                statusBanner = statusBanner
            )
        }
        scope.launch(ioDispatcher) {
            val rebind = runCatching { backend.stopAndRebind(tryRebind = tryRebind) }.getOrDefault("released")
            if (!disconnected) {
                _uiState.update { it.copy(statusBanner = "$statusBanner ($rebind)") }
            }
            appendLog("RELEASE [$rebind]: $statusBanner")
            refreshHardwareStatus()
        }
    }

    fun clearStatusBanner() = _uiState.update { it.copy(statusBanner = null) }
    fun clearScannedPlaylist() = _uiState.update { it.copy(scannedPlaylist = null) }
    fun toggleAdvancedDebug(expanded: Boolean? = null) = _uiState.update { it.copy(advancedDebugExpanded = expanded ?: !it.advancedDebugExpanded) }
    fun setLibraryFilter(filter: LibraryFilter) = _uiState.update { it.copy(libraryFilter = filter) }
    fun updateSearchOrUrlInput(text: String) = _uiState.update { it.copy(searchOrUrlInput = text) }
    fun toggleShuffle() = _uiState.update { it.copy(shuffleEnabled = !it.shuffleEnabled) }
    fun toggleRepeat() = _uiState.update { it.copy(repeatEnabled = !it.repeatEnabled) }
    fun clearLogs() = _uiState.update { it.copy(debugLogs = emptyList()) }
    fun appendLog(msg: String) = _uiState.update { it.copy(debugLogs = (it.debugLogs + msg).takeLast(120)) }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == AppTab.DAC_DSP || tab == AppTab.PLAYER) refreshHardwareStatus()
    }

    fun selectTheme(theme: AppThemeId) {
        updateSetting({ it.copy(theme = theme) }) { preferences.setTheme(theme) }
        appendLog("Theme switched -> ${theme.displayName}")
    }

    fun toggleSignalPathSheet(show: Boolean) {
        _uiState.update { it.copy(showSignalPathSheet = show) }
        if (show) refreshHardwareStatus()
    }

    fun setMediaPermissionState(granted: Boolean) {
        _uiState.update { it.copy(hasMediaPermission = granted) }
        if (granted) scanLocalLibrary()
    }

    fun refreshHardwareStatus() {
        hardwareRefreshJob?.cancel()
        hardwareRefreshJob = scope.launch(ioDispatcher) {
            val snap = runCatching { backend.refreshHardwareStatus() }.getOrNull() ?: return@launch
            _uiState.update { cur ->
                val activeOwner = when {
                    !snap.dacConnected -> DriverOwner.NONE
                    snap.driverOwner == DriverOwner.NOT_UAPP_DIRECT -> DriverOwner.NOT_UAPP_DIRECT
                    cur.isPlaying || cur.isPaused -> DriverOwner.NOT_UAPP_DIRECT
                    else -> snap.driverOwner
                }
                val profile = if (userManuallyPickedDspProfile) cur.dspProfile else if (snap.dacConnected) DspProfileMode.USB_DAC else DspProfileMode.PHONE_SPEAKER
                val updated = cur.copy(
                    dacConnected = snap.dacConnected,
                    dacName = snap.dacName,
                    dacProductSubtitle = snap.dacSubtitle,
                    driverOwner = activeOwner,
                    dacHardwareInfo = snap.dacHardwareInfo,
                    externalMedia = snap.externalMedia,
                    hardwareVolumePercent = snap.volumePercent,
                    hardwareVolumeDb = snap.volumeDb,
                    isMuted = snap.volumePercent == 0,
                    samsungDspSnapshot = snap.dspSnapshot,
                    dspProfile = profile
                )
                updated.copy(bitPerfectActive = computeBitPerfectActive(updated))
            }
        }
    }

    fun scanLocalLibrary() {
        scanJob?.cancel()
        scanJob = scope.launch(ioDispatcher) {
            _uiState.update { it.copy(isScanningLibrary = true) }
            val tracks = runCatching { backend.scanLocalTracks() }.getOrElse { emptyList() }
            _uiState.update {
                it.copy(
                    isScanningLibrary = false,
                    localTracks = tracks,
                    statusBanner = if (tracks.isEmpty()) it.statusBanner else "Scanned ${tracks.size} lossless tracks"
                )
            }
            appendLog("Library scan finished: ${tracks.size} tracks")
        }
    }

    fun playLocalTrack(track: LocalAudioTrack, seekAfterStartMs: Long = 0L, wasAutoReleaseResume: Boolean = false) {
        val entries = _uiState.value.localTracks.ifEmpty { listOf(track) }.map { t ->
            QueueEntry("local_${t.id}", t.title, t.artist, t.formatBadge, t.durationMs, PlaybackSourceType.LOCAL_FILE, localTrack = t)
        }
        val idx = entries.indexOfFirst { it.id == "local_${track.id}" }.coerceAtLeast(0)
        val trackId = "local_${track.id}"
        _uiState.update {
            it.copy(queue = entries, queueIndex = idx, currentTrackId = trackId, activeTab = AppTab.PLAYER, isBuffering = true, autoReleasedForSystem = false)
        }
        launchPlaybackTask(ResumeTarget.LocalTrackTarget(track, trackId), seekAfterStartMs, wasAutoReleaseResume) { _, settings ->
            backend.playLocalTrack(track, settings.startupVolumeCap)
        }
    }

    fun playPickedUri(uri: Uri, displayName: String, seekAfterStartMs: Long = 0L, wasAutoReleaseResume: Boolean = false) {
        _uiState.update { it.copy(queue = emptyList(), queueIndex = -1, activeTab = AppTab.PLAYER, isBuffering = true, autoReleasedForSystem = false) }
        launchPlaybackTask(ResumeTarget.LocalUriTarget(uri, displayName), seekAfterStartMs, wasAutoReleaseResume) { _, settings ->
            backend.playLocalUri(uri, displayName, settings.startupVolumeCap)
        }
    }

    fun playLocalPath(path: String, seekAfterStartMs: Long = 0L, wasAutoReleaseResume: Boolean = false) {
        _uiState.update { it.copy(queue = emptyList(), queueIndex = -1, activeTab = AppTab.PLAYER, isBuffering = true, autoReleasedForSystem = false) }
        launchPlaybackTask(ResumeTarget.LocalPathTarget(path), seekAfterStartMs, wasAutoReleaseResume) { _, settings ->
            backend.playLocalPath(path, settings.startupVolumeCap)
        }
    }

    fun submitYouTubeInput(rawInput: String = _uiState.value.searchOrUrlInput) {
        val text = rawInput.trim()
        if (text.isBlank()) {
            _uiState.update { it.copy(statusBanner = "Paste a YouTube video or playlist URL") }
            return
        }
        if (!YouTubeResolver.isPlaylistUrl(text)) {
            _uiState.update { it.copy(searchOrUrlInput = text, queue = emptyList(), queueIndex = -1, isResolvingYouTube = true, isBuffering = true, statusBanner = "Resolving YouTube...") }
            launchYouTubeSingle(text)
            return
        }
        resolveJob?.cancel()
        _uiState.update { it.copy(searchOrUrlInput = text, isResolvingYouTube = true, statusBanner = "Scanning YouTube playlist...") }
        resolveJob = scope.launch(ioDispatcher) {
            try {
                val playlist = backend.resolveYouTubePlaylist(text)
                _uiState.update {
                    it.copy(
                        isResolvingYouTube = false,
                        libraryFilter = LibraryFilter.YOUTUBE,
                        scannedPlaylist = playlist,
                        statusBanner = "Loaded playlist: ${playlist.title} (${playlist.items.size} tracks)"
                    )
                }
                appendLog("Playlist scanned: ${playlist.title} (${playlist.items.size} tracks)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isResolvingYouTube = false, isBuffering = false, statusBanner = "YouTube error: ${e.message}") }
                appendLog("YouTube resolve failed: ${e.message}")
            }
        }
    }

    fun playYouTubeItem(item: YouTubeTrackItem, fromPlaylist: Boolean = false) {
        val pl = if (fromPlaylist) _uiState.value.scannedPlaylist else null
        if (pl != null) {
            val entries = buildYouTubeQueueEntries(pl.items)
            val idx = pl.items.indexOfFirst { it.url == item.url }.coerceAtLeast(0)
            _uiState.update { it.copy(queue = entries, queueIndex = idx, activeTab = AppTab.PLAYER, isBuffering = true, autoReleasedForSystem = false) }
        } else {
            _uiState.update { it.copy(queue = emptyList(), queueIndex = -1, activeTab = AppTab.PLAYER, isBuffering = true, autoReleasedForSystem = false) }
        }
        launchYouTubeSingle(item.url)
    }

    fun playScannedPlaylistAll(shuffle: Boolean = false) {
        val pl = _uiState.value.scannedPlaylist ?: return
        if (pl.items.isEmpty()) return
        val ordered = if (shuffle) pl.items.shuffled() else pl.items
        val entries = buildYouTubeQueueEntries(ordered)
        _uiState.update { it.copy(shuffleEnabled = shuffle, queue = entries, queueIndex = 0, activeTab = AppTab.PLAYER, isBuffering = true, autoReleasedForSystem = false) }
        launchYouTubeSingle(ordered.first().url)
    }

    private fun launchYouTubeSingle(url: String, seekAfterStartMs: Long = 0L, wasAutoReleaseResume: Boolean = false) {
        launchPlaybackTask(ResumeTarget.YouTubeTarget(url), seekAfterStartMs, wasAutoReleaseResume) { gen, settings ->
            val res = backend.playYouTubeUrl(
                input = url,
                preferOpus48k = settings.preferOpus48k,
                startupVolumeCap = settings.startupVolumeCap,
                onProgress = { posMs, durMs ->
                    if (gen != playbackGeneration.get()) return@playYouTubeUrl
                    _uiState.update { cur -> cur.copy(positionMs = posMs, durationMs = if (durMs > 0L) durMs else cur.durationMs) }
                },
                onCompleted = {
                    if (gen != playbackGeneration.get()) return@playYouTubeUrl
                    handleTrackFinishedNaturally(lastYouTubeUrl = url)
                },
                onRuntimeError = { err ->
                    if (gen != playbackGeneration.get()) return@playYouTubeUrl
                    appendLog("YouTube stream error: $err")
                    releasePlaybackState({ if (it.dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE }, keepResume = true, clearTarget = false, "Stream interrupted — $err", tryRebind = true)
                }
            )
            if (gen == playbackGeneration.get()) {
                _uiState.update { it.copy(isResolvingYouTube = false) }
                if (res.success) {
                    val ytItem = YouTubeTrackItem(res.title, res.artist, url, res.durationMs)
                    _uiState.update { cur -> cur.copy(recentYouTubeTracks = (listOf(ytItem) + cur.recentYouTubeTracks.filterNot { it.url == url }).take(15)) }
                }
            }
            res
        }
    }

    private fun handleTrackFinishedNaturally(lastYouTubeUrl: String? = null) {
        val cur = _uiState.value
        if (cur.repeatEnabled) {
            if (lastYouTubeUrl != null) launchYouTubeSingle(lastYouTubeUrl)
            else lastPlayedTarget?.let { playTarget(it, seekAfterStartMs = 0L) }
                ?: releasePlaybackState({ if (it.dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE }, keepResume = false, clearTarget = false, "Playback finished — DAC released to Android", tryRebind = true)
            return
        }
        val hasNext = cur.queue.isNotEmpty() && (cur.shuffleEnabled && cur.queue.size > 1 || cur.queueIndex + 1 < cur.queue.size)
        if (hasNext) skipNext()
        else releasePlaybackState({ if (it.dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE }, keepResume = false, clearTarget = false, "Playback finished — DAC released to Android", tryRebind = true)
    }

    private suspend fun applyPlaybackResult(
        res: PlaybackStartResult,
        source: PlaybackSourceType,
        trackId: String,
        seekAfterStartMs: Long,
        wasAutoReleaseResume: Boolean
    ) {
        if (!res.success) {
            _uiState.update {
                it.copy(
                    isBuffering = false,
                    isResolvingYouTube = false,
                    isPlaying = false,
                    isPaused = false,
                    autoReleasedForSystem = wasAutoReleaseResume && lastPlayedTarget != null,
                    statusBanner = res.errorMessage ?: "Playback failed"
                )
            }
            appendLog("Playback failed: ${res.errorMessage}")
            return
        }
        _uiState.update {
            val peqOn = it.peqEngineActive
            val appliedVol = res.appliedVolumePercent ?: it.hardwareVolumePercent
            it.copy(
                dacConnected = true,
                dacName = res.dacName,
                driverOwner = DriverOwner.NOT_UAPP_DIRECT,
                dacHardwareInfo = res.dacHardwareInfo ?: it.dacHardwareInfo.copy(connected = true, deviceName = res.dacName, isExclusiveClaimed = true, currentSampleRate = res.sampleRateHz, currentBitDepth = res.bitDepth),
                sampleRateHz = res.sampleRateHz,
                bitDepth = res.bitDepth,
                bitPerfectCapable = res.bitPerfect,
                bitPerfectActive = res.bitPerfect && !peqOn,
                hardwareVolumePercent = appliedVol,
                hardwareVolumeDb = res.appliedVolumeDb ?: it.hardwareVolumeDb,
                isMuted = appliedVol == 0,
                sourceType = source,
                trackTitle = res.title,
                trackArtist = res.artist,
                trackFormatBadge = res.formatBadge,
                currentTrackId = trackId,
                isPlaying = true,
                isPaused = false,
                isBuffering = false,
                isResolvingYouTube = false,
                autoReleasedForSystem = false,
                positionMs = seekAfterStartMs,
                durationMs = res.durationMs,
                telemetry = (res.telemetry ?: it.telemetry).copy(peqActive = peqOn),
                statusBanner = if (peqOn) "Playing ${res.title} · PEQ (${it.usbDacPreset.label})" else "Playing ${res.title} · Bit-Perfect"
            )
        }
        if (seekAfterStartMs > 0L) runCatching { backend.seekToMs(seekAfterStartMs) }
        val st = _uiState.value
        appendLog("Playing [${source.name}] ${res.title} (${res.sampleRateHz}Hz/${res.bitDepth}b, bitPerfect=${st.bitPerfectActive}, peq=${st.peqEngineActive})")
    }

    fun play() {
        val cur = _uiState.value
        if (cur.isPlaying) return
        if ((cur.autoReleasedForSystem || (!cur.isPaused && cur.driverOwner != DriverOwner.NOT_UAPP_DIRECT)) && lastPlayedTarget != null) {
            val target = lastPlayedTarget ?: return
            val resumeMs = cur.savedResumePositionMs
            appendLog("Auto-reclaiming USB DAC & resuming at ${formatTimeMs(resumeMs)}")
            playTarget(target, seekAfterStartMs = resumeMs, wasAutoReleaseResume = true)
            return
        }
        if (cur.sourceType == PlaybackSourceType.IDLE) {
            cur.localTracks.firstOrNull()?.let { playLocalTrack(it) }
                ?: _uiState.update { it.copy(statusBanner = "Select a local FLAC/WAV or YouTube track first") }
            return
        }
        setPausedState(false)
    }

    fun pause() {
        val cur = _uiState.value
        if (!cur.isPlaying || cur.isPaused) return
        setPausedState(true)
    }

    fun togglePlayPause() = if (_uiState.value.isPlaying) pause() else play()

    private fun setPausedState(nextPaused: Boolean) {
        val cur = _uiState.value
        _uiState.update { it.copy(isPaused = nextPaused, isPlaying = !nextPaused, savedResumePositionMs = if (nextPaused) cur.positionMs else it.savedResumePositionMs) }
        scope.launch(ioDispatcher) { runCatching { backend.setPaused(nextPaused) } }
        if (nextPaused) {
            appendLog("Playback paused (position=${formatTimeMs(cur.positionMs)})")
            if (cur.settings.autoReleaseOnPause) schedulePauseAutoRelease()
        } else {
            cancelPauseReleaseTimer()
            appendLog("Playback resumed")
        }
    }

    private fun schedulePauseAutoRelease() {
        cancelPauseReleaseTimer()
        if (pauseAutoReleaseDelayMs <= 0L) {
            releasePlaybackState({ if (it.dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE }, keepResume = true, clearTarget = false, "Paused — DAC released to Android", tryRebind = true)
            return
        }
        pauseReleaseJob = scope.launch(ioDispatcher) {
            delay(pauseAutoReleaseDelayMs)
            val st = _uiState.value
            if (st.isPaused && st.settings.autoReleaseOnPause && st.driverOwner == DriverOwner.NOT_UAPP_DIRECT) {
                releasePlaybackState({ if (it.dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE }, keepResume = true, clearTarget = false, "Paused idle — DAC released to Android", tryRebind = true)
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
            releasePlaybackState({ if (it.dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE }, keepResume = true, clearTarget = false, "App backgrounded while paused — DAC released to Android", tryRebind = true)
        }
    }

    fun onAudioFocusLost(permanent: Boolean) {
        val cur = _uiState.value
        if (!cur.settings.autoReleaseDacOnFocusLoss) return
        if (cur.driverOwner != DriverOwner.NOT_UAPP_DIRECT && !cur.isPlaying && !cur.isPaused) return
        val reason = if (permanent) "Audio focus lost — DAC released to Android" else "Transient audio focus lost — DAC released to Android"
        releasePlaybackState({ if (it.dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE }, keepResume = true, clearTarget = false, reason, tryRebind = true)
    }

    fun onUsbDeviceDetached() {
        releasePlaybackState({ DriverOwner.NONE }, keepResume = true, clearTarget = false, "USB DAC disconnected", tryRebind = false, disconnected = true)
    }

    fun stopAndRebind() {
        releasePlaybackState({ if (it.dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE }, keepResume = false, clearTarget = true, "DAC released to Android", tryRebind = true)
    }

    fun seekToFraction(fraction: Float) {
        val dur = _uiState.value.durationMs
        if (dur > 0L) seekToMs((dur * fraction.coerceIn(0f, 1f)).toLong())
    }

    fun seekToMs(positionMs: Long) {
        val dur = _uiState.value.durationMs
        val clamped = if (dur > 0L) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
        _uiState.update { it.copy(positionMs = clamped, savedResumePositionMs = clamped) }
        if (!_uiState.value.autoReleasedForSystem) {
            seekJob?.cancel()
            seekJob = scope.launch(ioDispatcher) { runCatching { backend.seekToMs(clamped) } }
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
        playQueueIndex(if (cur.queueIndex > 0) cur.queueIndex - 1 else cur.queue.lastIndex)
    }

    private fun playQueueIndex(index: Int) {
        val entry = _uiState.value.queue.getOrNull(index) ?: return
        _uiState.update { it.copy(queueIndex = index, currentTrackId = entry.id, isBuffering = true, autoReleasedForSystem = false) }
        when (entry.sourceType) {
            PlaybackSourceType.LOCAL_FILE -> entry.localTrack?.let { track ->
                launchPlaybackTask(ResumeTarget.LocalTrackTarget(track, entry.id)) { _, settings ->
                    backend.playLocalTrack(track, settings.startupVolumeCap)
                }
            }
            PlaybackSourceType.YOUTUBE -> entry.youtubeItem?.let { launchYouTubeSingle(it.url) }
            PlaybackSourceType.IDLE -> Unit
        }
    }

    fun toggleFavorite(trackId: String = _uiState.value.currentTrackId) {
        if (trackId.isBlank()) return
        _uiState.update { st ->
            st.copy(favoriteTrackIds = if (trackId in st.favoriteTrackIds) st.favoriteTrackIds - trackId else st.favoriteTrackIds + trackId)
        }
    }

    fun setHardwareVolume(percent: Int) {
        if (!_uiState.value.settings.hardwareVolumeControl) return
        val clamped = percent.coerceIn(0, 100)
        if (clamped > 0) preMuteVolume = clamped
        _uiState.update { it.copy(hardwareVolumePercent = clamped, isMuted = clamped == 0) }
        volumeJob?.cancel()
        volumeJob = scope.launch(ioDispatcher) {
            val db = runCatching { backend.setHardwareVolume(clamped) }.getOrNull()
            if (db != null) _uiState.update { it.copy(hardwareVolumeDb = db) }
        }
    }

    fun unmute() = setHardwareVolume(preMuteVolume.coerceAtLeast(15))

    fun toggleMute() {
        val cur = _uiState.value
        if (cur.isMuted || cur.hardwareVolumePercent == 0) unmute()
        else {
            preMuteVolume = cur.hardwareVolumePercent
            setHardwareVolume(0)
        }
    }

    fun selectDspProfile(mode: DspProfileMode) {
        userManuallyPickedDspProfile = true
        var targetPreset = DspEqPreset.OFF_BIT_PERFECT
        _uiState.update { st ->
            targetPreset = if (mode == DspProfileMode.USB_DAC) st.usbDacPreset else st.speakerPreset
            st.copy(dspProfile = mode)
        }
        dspJob?.cancel()
        dspJob = scope.launch(ioDispatcher) {
            val msg = runCatching { backend.applyDspProfile(mode, targetPreset) }.getOrDefault("error")
            val snap = runCatching { backend.refreshHardwareStatus().dspSnapshot }.getOrNull()
            _uiState.update { it.copy(samsungDspSnapshot = snap ?: it.samsungDspSnapshot, statusBanner = "DSP profile -> ${mode.label} (${targetPreset.label})") }
            appendLog("DSP Profile [${mode.label} / ${targetPreset.label}]: $msg")
        }
    }

    fun selectDspPreset(preset: DspEqPreset) {
        val dspProfile = _uiState.value.dspProfile
        if (dspProfile == DspProfileMode.USB_DAC) {
            val isOff = preset == DspEqPreset.OFF_BIT_PERFECT
            _uiState.update { st ->
                val nextSettings = st.settings.copy(
                    bitPerfectOutput = isOff,
                    usbDacPresetKey = preset.name,
                    lastNonOffUsbPresetKey = if (isOff) st.settings.lastNonOffUsbPresetKey else preset.name
                )
                val updated = st.copy(settings = nextSettings)
                updated.copy(
                    bitPerfectActive = computeBitPerfectActive(updated),
                    telemetry = updated.telemetry.copy(peqActive = !isOff),
                    statusBanner = if (isOff) "Bit-Perfect Output ON (PEQ bypassed)" else "USB PEQ -> ${preset.label} (Bit-Perfect OFF)"
                )
            }
            persistAsync { preferences.setBitPerfectAndUsbPreset(isOff, preset.name, if (isOff) null else preset.name) }
            dspJob?.cancel()
            dspJob = scope.launch(ioDispatcher) {
                val ok = runCatching { backend.applyEqualizerPreset(DspProfileMode.USB_DAC, preset) }.getOrDefault(false)
                appendLog("USB DAC Preset -> ${preset.label} (nativePeq=${!isOff}, saOk=$ok)")
            }
        } else {
            val safePreset = if (preset == DspEqPreset.OFF_BIT_PERFECT) DspEqPreset.FLAT else preset
            _uiState.update { st -> st.copy(settings = st.settings.copy(speakerPresetKey = safePreset.name), statusBanner = "Phone Speaker EQ -> ${safePreset.label}") }
            persistAsync { preferences.setSpeakerPreset(safePreset.name) }
            dspJob?.cancel()
            dspJob = scope.launch(ioDispatcher) {
                val ok = runCatching { backend.applyEqualizerPreset(DspProfileMode.PHONE_SPEAKER, safePreset) }.getOrDefault(false)
                appendLog("Phone Speaker Preset -> ${safePreset.label} (saOk=$ok)")
            }
        }
    }

    fun updatePeqBand(bandIndex: Int, gainDb: Float) {
        val snapped = ((gainDb.coerceIn(-6f, 6f) * 2f).roundToInt()) / 2f
        val isUsb = _uiState.value.dspProfile == DspProfileMode.USB_DAC
        var updatedBands: List<Float>? = null
        _uiState.update { st ->
            val currentBands = if (isUsb) st.usbDacBandsDb else st.speakerBandsDb
            if (bandIndex !in currentBands.indices) return@update st
            val nextBands = currentBands.toMutableList().also { it[bandIndex] = snapped }
            updatedBands = nextBands
            if (isUsb) {
                st.copy(
                    settings = st.settings.copy(
                        bitPerfectOutput = false,
                        usbDacPresetKey = DspEqPreset.CUSTOM.name,
                        lastNonOffUsbPresetKey = DspEqPreset.CUSTOM.name,
                        usbDacCustomBands = nextBands
                    ),
                    bitPerfectActive = false,
                    telemetry = st.telemetry.copy(peqActive = true)
                )
            } else {
                st.copy(settings = st.settings.copy(speakerPresetKey = DspEqPreset.CUSTOM.name, speakerCustomBands = nextBands))
            }
        }
        val bands = updatedBands ?: return
        peqPersistJob?.cancel()
        peqPersistJob = scope.launch {
            runCatching { if (isUsb) preferences.setUsbCustomBands(bands) else preferences.setSpeakerCustomBands(bands) }
        }
    }

    fun setBitPerfectOutput(enabled: Boolean) {
        var targetPreset = DspEqPreset.OFF_BIT_PERFECT
        _uiState.update { st ->
            val restored = DspEqPreset.fromKey(st.settings.lastNonOffUsbPresetKey, DspEqPreset.HARMAN)
                .let { if (it == DspEqPreset.OFF_BIT_PERFECT) DspEqPreset.HARMAN else it }
            targetPreset = if (enabled) DspEqPreset.OFF_BIT_PERFECT else restored
            val updated = st.copy(settings = st.settings.copy(bitPerfectOutput = enabled, usbDacPresetKey = targetPreset.name))
            updated.copy(
                bitPerfectActive = computeBitPerfectActive(updated),
                telemetry = updated.telemetry.copy(peqActive = !enabled),
                statusBanner = if (enabled) "Bit-Perfect Output ON (PEQ bypassed)" else "Bit-Perfect OFF · PEQ restored (${targetPreset.label})"
            )
        }
        persistAsync { preferences.setBitPerfectAndUsbPreset(enabled, targetPreset.name) }
        dspJob?.cancel()
        dspJob = scope.launch(ioDispatcher) {
            runCatching { backend.applyEqualizerPreset(DspProfileMode.USB_DAC, targetPreset) }
            appendLog("Bit-Perfect toggle -> $enabled (USB preset=${targetPreset.label})")
        }
    }

    fun setAutoUsbDspClean(enabled: Boolean) = updateSetting({ it.copy(autoUsbDspClean = enabled) }) { preferences.setAutoUsbDspClean(enabled) }
    fun setAutoRestoreEveryday(enabled: Boolean) = updateSetting({ it.copy(autoRestoreEveryday = enabled) }) { preferences.setAutoRestoreEveryday(enabled) }
    fun setPreferOpus48k(enabled: Boolean) = updateSetting({ it.copy(preferOpus48k = enabled) }) { preferences.setPreferOpus48k(enabled) }
    fun setGaplessPlayback(enabled: Boolean) = updateSetting({ it.copy(gaplessPlayback = enabled) }) { preferences.setGaplessPlayback(enabled) }
    fun setHardwareVolumeControl(enabled: Boolean) = updateSetting({ it.copy(hardwareVolumeControl = enabled) }) { preferences.setHardwareVolumeControl(enabled) }
    fun setStartupVolumeCap(percent: Int) {
        val clamped = percent.coerceIn(5, 100)
        updateSetting({ it.copy(startupVolumeCap = clamped) }) { preferences.setStartupVolumeCap(clamped) }
    }
    fun setFullscreenImmersiveMode(enabled: Boolean) {
        updateSetting({ it.copy(fullscreenImmersiveMode = enabled) }) { preferences.setFullscreenImmersiveMode(enabled) }
        appendLog("Fullscreen Immersive Mode -> $enabled")
    }
    fun setAutoReleaseDacOnFocusLoss(enabled: Boolean) = updateSetting({ it.copy(autoReleaseDacOnFocusLoss = enabled) }) { preferences.setAutoReleaseDacOnFocusLoss(enabled) }
    fun setAutoReleaseOnPause(enabled: Boolean) = updateSetting({ it.copy(autoReleaseOnPause = enabled) }) { preferences.setAutoReleaseOnPause(enabled) }

    fun runDiagnosticProbe(probe: String) {
        appendLog("Running probe: ${probe.uppercase()}...")
        scope.launch(ioDispatcher) {
            val out = runCatching { backend.runDiagnosticProbe(probe) }.getOrElse { "Error: ${it.message}" }
            _uiState.update { it.copy(statusBanner = "Probe ${probe.uppercase()} complete") }
            appendLog("=== ${probe.uppercase()} ===\n$out")
            refreshHardwareStatus()
        }
    }

    fun pollTelemetryOnce() {
        val tick = telemetryTickCount.incrementAndGet()
        val cur = _uiState.value
        if (!cur.isPlaying && !cur.isPaused) {
            if (tick % 2 == 0) refreshHardwareStatus()
            return
        }
        if (!pollInFlight.compareAndSet(false, true)) return
        val genAtStart = playbackGeneration.get()
        scope.launch(ioDispatcher) {
            try {
                val poll = runCatching { backend.pollTelemetry(cur.telemetry) }.getOrNull() ?: return@launch
                if (genAtStart != playbackGeneration.get()) return@launch
                val tel = poll.telemetry
                var handleLocalFinish = false
                var handleDetach = false
                var handleYtInterrupt = false

                _uiState.update { st ->
                    if (!st.isPlaying && !st.isPaused) return@update st
                    val stoppedUnexpectedly = st.isPlaying && !poll.isPaused && !tel.running && st.telemetry.running
                    if (stoppedUnexpectedly) {
                        if (tel.disconnected) {
                            handleDetach = true
                            return@update st
                        }
                        if (st.sourceType == PlaybackSourceType.LOCAL_FILE) {
                            handleLocalFinish = true
                            return@update st.copy(telemetry = tel.copy(running = false), isPlaying = false)
                        }
                        if (st.sourceType == PlaybackSourceType.YOUTUBE && !isStreamDraining()) {
                            handleYtInterrupt = true
                            return@update st
                        }
                    }
                    val updated = st.copy(
                        telemetry = tel,
                        positionMs = if (st.sourceType == PlaybackSourceType.LOCAL_FILE && poll.positionMs >= 0L) poll.positionMs else st.positionMs,
                        durationMs = if (poll.durationMs > 0L) poll.durationMs else st.durationMs,
                        isPaused = poll.isPaused,
                        isPlaying = tel.running && !poll.isPaused
                    )
                    updated.copy(bitPerfectActive = computeBitPerfectActive(updated))
                }

                when {
                    handleDetach -> onUsbDeviceDetached()
                    handleLocalFinish -> handleTrackFinishedNaturally()
                    handleYtInterrupt -> releasePlaybackState(
                        { if (it.dacConnected) DriverOwner.ANDROID_ALSA else DriverOwner.NONE },
                        keepResume = true, clearTarget = false,
                        "Stream stopped — DAC released to Android", tryRebind = true
                    )
                }
            } finally {
                pollInFlight.set(false)
            }
        }
    }
}

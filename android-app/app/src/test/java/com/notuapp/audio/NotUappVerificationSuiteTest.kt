package com.notuapp.audio

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.notuapp.audio.ui.AudioBackendGateway
import com.notuapp.audio.ui.DspEqPreset
import com.notuapp.audio.ui.DspProfileMode
import com.notuapp.audio.ui.HardwareStatusSnapshot
import com.notuapp.audio.ui.LibraryFilter
import com.notuapp.audio.ui.NotUappApp
import com.notuapp.audio.ui.NotUappController
import com.notuapp.audio.ui.PlaybackStartResult
import com.notuapp.audio.ui.SignalPathTelemetry
import com.notuapp.audio.ui.TelemetryPollResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
class NotUappVerificationSuiteTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var tempDir: File
    private lateinit var testScope: CoroutineScope
    private lateinit var preferences: AppPreferencesRepository
    private lateinit var fakeBackend: FakeAudioBackendGateway
    private lateinit var controller: NotUappController

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("notuapp_verify_").toFile()
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val ds = PreferenceDataStoreFactory.create(
            scope = testScope,
            produceFile = { File(tempDir, "test_prefs.preferences_pb") }
        )
        preferences = AppPreferencesRepository(ds)
        fakeBackend = FakeAudioBackendGateway()
        controller = NotUappController(
            preferences = preferences,
            backend = fakeBackend,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            pauseAutoReleaseDelayMs = 60_000L
        )
        controller.setMediaPermissionState(true)
        controller.refreshHardwareStatus()
    }

    @After
    fun tearDown() {
        testScope.cancel()
        tempDir.deleteRecursively()
    }

    @Test
    fun themeSwitcher_switchesAllThreeThemesLiveAndPersistsToDataStore() {
        composeRule.setContent {
            NotUappApp(
                controller = controller,
                onPickSafFile = {},
                onRequestMediaPermissionOrScan = {}
            )
        }

        composeRule.onNodeWithTag("screen_player_m3e").assertIsDisplayed()
        composeRule.onNodeWithTag("scrubber_wavy").assertIsDisplayed()

        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.onNodeWithTag("screen_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("app_version_label").performScrollTo().assertTextContains("v${BuildConfig.VERSION_NAME}")

        composeRule.onNodeWithTag("theme_option_midnight_violet_wave").performScrollTo().performClick()
        composeRule.onNodeWithTag("tab_player").performClick()
        composeRule.onNodeWithTag("screen_player_violet").assertIsDisplayed()
        composeRule.onNodeWithTag("scrubber_waveform").assertIsDisplayed()

        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.onNodeWithTag("theme_option_samsung_one_ui_85").performScrollTo().performClick()
        composeRule.onNodeWithTag("tab_player").performClick()
        composeRule.onNodeWithTag("screen_player_oneui").assertIsDisplayed()
        composeRule.onNodeWithTag("oneui_stepped_volume").performScrollTo().assertIsDisplayed()

        val persistedTheme = runBlocking { preferences.settingsFlow.first().theme }
        assertEquals(AppThemeId.SAMSUNG_ONE_UI_85, persistedTheme)
    }

    @Test
    fun playerWorkflow_localPlaybackPauseResumeSeekVolumeSignalPathAndRebind() {
        composeRule.setContent {
            NotUappApp(
                controller = controller,
                onPickSafFile = {},
                onRequestMediaPermissionOrScan = {}
            )
        }

        assertEquals(0, controller.uiState.value.sampleRateHz)
        assertEquals(0, controller.uiState.value.bitDepth)

        composeRule.onNodeWithTag("tab_library").performClick()
        composeRule.onNodeWithTag("screen_library").assertIsDisplayed()
        controller.playLocalTrack(fakeBackend.sampleTracks.first())
        composeRule.waitForIdle()

        assertTrue(controller.uiState.value.isPlaying)
        assertTrue(controller.uiState.value.bitPerfectActive)
        assertEquals(DriverOwner.NOT_UAPP_DIRECT, controller.uiState.value.driverOwner)
        assertEquals(96000, controller.uiState.value.sampleRateHz)
        assertEquals(24, controller.uiState.value.bitDepth)

        composeRule.onNodeWithTag("btn_play_pause").performScrollTo().performClick()
        assertTrue(controller.uiState.value.isPaused)
        assertFalse(controller.uiState.value.isPlaying)
        assertTrue(fakeBackend.pausedState)

        composeRule.onNodeWithTag("btn_play_pause").performClick()
        assertTrue(controller.uiState.value.isPlaying)
        assertFalse(fakeBackend.pausedState)

        controller.seekToFraction(0.5f)
        assertEquals(120_000L, fakeBackend.lastSeekMs)

        composeRule.onNodeWithTag("btn_mute").performScrollTo().performClick()
        assertEquals(0, controller.uiState.value.hardwareVolumePercent)
        assertEquals(0, fakeBackend.lastVolumePercent)
        composeRule.onNodeWithTag("btn_mute").performClick()
        assertTrue(controller.uiState.value.hardwareVolumePercent > 0)
        assertEquals(controller.uiState.value.hardwareVolumePercent, fakeBackend.lastVolumePercent)

        composeRule.onNodeWithTag("signal_path_pill").performScrollTo().performClick()
        composeRule.onNodeWithTag("sheet_signal_path").assertIsDisplayed()
        composeRule.onNodeWithTag("sheet_signal_status_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("signal_flow_graph").assertIsDisplayed()
        composeRule.onNodeWithText("EXACT MATCH").performScrollTo().assertIsDisplayed()
        controller.toggleSignalPathSheet(false)
        controller.clearStatusBanner()
        composeRule.waitForIdle()

        // Stop & Rebind clears stale SHA-256 EXACT MATCH proof
        composeRule.onNodeWithTag("btn_stop_rebind").performScrollTo().performClick()
        assertTrue(fakeBackend.rebindCount >= 1)
        assertFalse(controller.uiState.value.isPlaying)
        assertFalse(controller.uiState.value.bitPerfectActive)
        assertEquals(0, controller.uiState.value.sampleRateHz)
        assertEquals(DriverOwner.ANDROID_ALSA, controller.uiState.value.driverOwner)
        assertFalse(controller.uiState.value.telemetry.exactMatch)

        composeRule.onNodeWithTag("signal_path_pill").performScrollTo().performClick()
        composeRule.onNodeWithTag("sheet_signal_path").assertIsDisplayed()
        composeRule.onNodeWithText("AWAITING STREAM").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("EXACT MATCH").assertDoesNotExist()
    }

    @Test
    fun dspCouplingAndProfileIsolation_neverResetsPresetAndHasFull3ThemeParity() {
        composeRule.setContent {
            NotUappApp(
                controller = controller,
                onPickSafFile = {},
                onRequestMediaPermissionOrScan = {}
            )
        }

        controller.playLocalTrack(fakeBackend.sampleTracks.first())
        composeRule.waitForIdle()
        assertTrue(controller.uiState.value.settings.bitPerfectOutput)
        assertTrue(controller.uiState.value.bitPerfectActive)
        assertFalse(fakeBackend.lastPeqEnabled)

        composeRule.onNodeWithTag("tab_dac_dsp").performClick()
        composeRule.onNodeWithTag("card_dac_hardware_status").assertIsDisplayed()
        composeRule.onNodeWithTag("dsp_coupling_status_note").performScrollTo()
        composeRule.onNodeWithTag("preset_bass_plus").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(DspEqPreset.BASS_PLUS, controller.uiState.value.usbDacPreset)
        assertEquals(DspEqPreset.BASS_PLUS, fakeBackend.lastAppliedDspPreset)
        assertFalse(controller.uiState.value.settings.bitPerfectOutput)
        assertFalse(controller.uiState.value.bitPerfectActive)
        assertTrue(fakeBackend.lastPeqEnabled)

        composeRule.onNodeWithTag("dsp_profile_usb_dac").performScrollTo().performClick()
        assertEquals(DspProfileMode.USB_DAC, fakeBackend.lastAppliedDspMode)
        assertEquals(DspEqPreset.BASS_PLUS, controller.uiState.value.usbDacPreset)
        composeRule.onNodeWithTag("dsp_profile_phone_speaker").performScrollTo().performClick()
        assertEquals(DspProfileMode.PHONE_SPEAKER, fakeBackend.lastAppliedDspMode)
        composeRule.onNodeWithTag("dsp_profile_usb_dac").performScrollTo().performClick()
        assertEquals(DspEqPreset.BASS_PLUS, controller.uiState.value.usbDacPreset)

        controller.updatePeqBand(0, 5.0f)
        composeRule.waitForIdle()
        assertEquals(DspEqPreset.CUSTOM, controller.uiState.value.usbDacPreset)
        assertEquals(5.0f, fakeBackend.lastPeqGains[0], 0.01f)

        controller.setBitPerfectOutput(true)
        composeRule.waitForIdle()
        assertEquals(DspEqPreset.OFF_BIT_PERFECT, controller.uiState.value.usbDacPreset)
        assertTrue(controller.uiState.value.settings.bitPerfectOutput)
        assertTrue(controller.uiState.value.bitPerfectActive)
        assertFalse(fakeBackend.lastPeqEnabled)

        controller.setBitPerfectOutput(false)
        composeRule.waitForIdle()
        assertEquals(DspEqPreset.CUSTOM, controller.uiState.value.usbDacPreset)
        assertTrue(fakeBackend.lastPeqEnabled)
        assertEquals(5.0f, fakeBackend.lastPeqGains[0], 0.01f)

        controller.selectTheme(AppThemeId.MIDNIGHT_VIOLET_WAVE)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("screen_dac_dsp_violet").assertIsDisplayed()
        composeRule.onNodeWithTag("violet_peq_band_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("preset_vocal").performScrollTo().assertIsDisplayed()

        controller.selectTheme(AppThemeId.SAMSUNG_ONE_UI_85)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("screen_dac_dsp_oneui").assertIsDisplayed()
        composeRule.onNodeWithTag("oneui_peq_band_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("preset_harman").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun autoReleaseAndSeamlessResume_releasesOnFocusLossAndBackgroundPause() {
        composeRule.setContent {
            NotUappApp(
                controller = controller,
                onPickSafFile = {},
                onRequestMediaPermissionOrScan = {}
            )
        }

        controller.playLocalTrack(fakeBackend.sampleTracks.first())
        controller.seekToMs(45_000L)
        composeRule.waitForIdle()
        assertTrue(controller.uiState.value.isPlaying)

        controller.onAudioFocusLost(permanent = true)
        composeRule.waitForIdle()
        assertEquals(1, fakeBackend.rebindCount)
        assertTrue(controller.uiState.value.autoReleasedForSystem)
        assertEquals(DriverOwner.ANDROID_ALSA, controller.uiState.value.driverOwner)
        assertEquals(45_000L, controller.uiState.value.savedResumePositionMs)
        composeRule.onNodeWithTag("banner_auto_released").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("btn_play_pause").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(controller.uiState.value.isPlaying)
        assertFalse(controller.uiState.value.autoReleasedForSystem)
        assertEquals(45_000L, fakeBackend.lastSeekMs)

        controller.togglePlayPause()
        assertTrue(controller.uiState.value.isPaused)
        controller.onAppBackgrounded()
        composeRule.waitForIdle()
        assertEquals(2, fakeBackend.rebindCount)
        assertTrue(controller.uiState.value.autoReleasedForSystem)
        assertEquals(DriverOwner.ANDROID_ALSA, controller.uiState.value.driverOwner)
    }

    @Test
    fun idempotentPlayPause_andRepeatRestart_andVolumeGate_andOneUiFilters() {
        composeRule.setContent {
            NotUappApp(
                controller = controller,
                onPickSafFile = {},
                onRequestMediaPermissionOrScan = {}
            )
        }

        controller.playLocalTrack(fakeBackend.sampleTracks.first())
        composeRule.waitForIdle()
        assertTrue(controller.uiState.value.isPlaying)

        // Calling play() while already playing is a no-op
        controller.play()
        assertTrue(controller.uiState.value.isPlaying)
        assertFalse(controller.uiState.value.isPaused)

        // Calling pause() twice stays paused (never flips back to playing)
        controller.pause()
        controller.pause()
        assertTrue(controller.uiState.value.isPaused)
        assertFalse(controller.uiState.value.isPlaying)

        // Resume then enable repeat and simulate natural EOF via pollTelemetryOnce()
        controller.play()
        controller.toggleRepeat()
        fakeBackend.nativeRunning = false
        val startsBefore = fakeBackend.localStartCount
        controller.pollTelemetryOnce()
        composeRule.waitForIdle()
        assertTrue(fakeBackend.localStartCount > startsBefore)
        assertTrue(controller.uiState.value.isPlaying)

        // Hardware volume control toggle gates backend volume writes
        controller.setHardwareVolumeControl(false)
        fakeBackend.lastVolumePercent = -1
        controller.setHardwareVolume(75)
        assertEquals(-1, fakeBackend.lastVolumePercent)

        // One UI 8.5 Library exposes all 4 filter chips so users can return to SONGS/FOLDERS
        controller.selectTheme(AppThemeId.SAMSUNG_ONE_UI_85)
        composeRule.onNodeWithTag("tab_library").performClick()
        composeRule.onNodeWithTag("filter_hires").performClick()
        assertEquals(LibraryFilter.HIRES, controller.uiState.value.libraryFilter)
        composeRule.onNodeWithTag("filter_youtube").performClick()
        assertEquals(LibraryFilter.YOUTUBE, controller.uiState.value.libraryFilter)
        composeRule.onNodeWithTag("filter_folders").performClick()
        assertEquals(LibraryFilter.FOLDERS, controller.uiState.value.libraryFilter)
        composeRule.onNodeWithTag("filter_songs").performClick()
        assertEquals(LibraryFilter.SONGS, controller.uiState.value.libraryFilter)
    }

    @Test
    fun failedAutoResume_recoversOnNextPlayTap() {
        controller.playLocalTrack(fakeBackend.sampleTracks.first())
        controller.onAudioFocusLost(permanent = true)
        assertTrue(controller.uiState.value.autoReleasedForSystem)

        fakeBackend.failNextLocalStart = true
        controller.play()
        assertFalse(controller.uiState.value.isPlaying)
        assertTrue(controller.uiState.value.autoReleasedForSystem)

        fakeBackend.failNextLocalStart = false
        controller.play()
        assertTrue(controller.uiState.value.isPlaying)
        assertFalse(controller.uiState.value.autoReleasedForSystem)
    }

    @Test
    fun playWhileBuffering_doesNotRestartInFlightYoutubeResolve() {
        runBlocking { preferences.settingsFlow.first() }
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        fakeBackend.youtubeStartGate = gate
        controller.submitYouTubeInput("https://youtu.be/abc111")
        assertTrue(controller.uiState.value.isBuffering)
        assertEquals(1, fakeBackend.youtubeStartCount)

        controller.play()
        controller.play()
        assertEquals(1, fakeBackend.youtubeStartCount)

        gate.complete(Unit)
        assertTrue(controller.uiState.value.isPlaying)
        assertFalse(controller.uiState.value.isBuffering)

        controller.stopAndRebind()
        assertEquals("DAC released to Android", controller.uiState.value.statusBanner)
    }

    @Test
    fun libraryYoutubePlaylist_scansAndQueuesTracksForBitPerfectPlayback() {
        composeRule.setContent {
            NotUappApp(
                controller = controller,
                onPickSafFile = {},
                onRequestMediaPermissionOrScan = {}
            )
        }

        composeRule.onNodeWithTag("tab_library").performClick()
        composeRule.onNodeWithTag("input_url_search")
            .performTextInput("https://www.youtube.com/playlist?list=PLaudiophileRef")
        composeRule.onNodeWithTag("btn_load_url").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("card_scanned_playlist").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_play_playlist").performClick()
        composeRule.waitForIdle()

        assertTrue(controller.uiState.value.isPlaying)
        assertEquals(2, controller.uiState.value.queue.size)
        assertEquals(48000, controller.uiState.value.sampleRateHz)
        assertTrue(fakeBackend.lastYouTubeUrl.contains("abc111"))
    }

    @Test
    fun settingsImmersiveAndDiagnostics_persistImmersiveToggleAndRunProbes() {
        composeRule.setContent {
            NotUappApp(
                controller = controller,
                onPickSafFile = {},
                onRequestMediaPermissionOrScan = {}
            )
        }

        composeRule.onNodeWithTag("tab_settings").performClick()
        assertTrue(controller.uiState.value.settings.fullscreenImmersiveMode)
        composeRule.onNodeWithTag("toggle_immersive_mode").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(controller.uiState.value.settings.fullscreenImmersiveMode)
        val persistedImmersive = runBlocking { preferences.settingsFlow.first().fullscreenImmersiveMode }
        assertFalse(persistedImmersive)

        composeRule.onNodeWithTag("panel_advanced_debug").assertDoesNotExist()
        controller.clearStatusBanner()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_toggle_advanced_debug").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("panel_advanced_debug").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("probe_g1").performScrollTo().performClick()
        composeRule.onNodeWithTag("probe_g3").performScrollTo().performClick()
        controller.clearStatusBanner()
        composeRule.waitForIdle()
        assertEquals(listOf("g1", "g3"), fakeBackend.probesExecuted)
        composeRule.onNodeWithTag("debug_log_console").performScrollTo()
            .assertTextContains("G1_RESULT=PASS", substring = true)
            .assertTextContains("G3_RESULT=PASS", substring = true)
    }

    private class FakeAudioBackendGateway : AudioBackendGateway {
        var pausedState = false
        var nativeRunning = false
        var failNextLocalStart = false
        var localStartCount = 0
        var youtubeStartCount = 0
        var youtubeStartGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        var lastSeekMs = -1L
        var lastVolumePercent = -1
        var lastYouTubeUrl = ""
        var rebindCount = 0
        var exclusiveClaimed = false
        var lastAppliedDspMode: DspProfileMode? = null
        var lastAppliedDspPreset: DspEqPreset? = null
        var lastPeqEnabled = false
        var lastPeqGains: List<Float> = listOf(0f, 0f, 0f, 0f, 0f)
        val probesExecuted = mutableListOf<String>()

        val sampleTracks = listOf(
            LocalAudioTrack(
                id = 101L,
                title = "The Emptiness Machine",
                artist = "Linkin Park",
                album = "From Zero",
                displayName = "the_emptiness_machine.flac",
                folderName = "Hi-Res",
                durationMs = 240_000L,
                mimeType = "audio/flac",
                formatBadge = "FLAC",
                isLossless = true,
                contentUri = Uri.parse("content://media/external/audio/media/101")
            )
        )

        override suspend fun refreshHardwareStatus(): HardwareStatusSnapshot = HardwareStatusSnapshot(
            dacConnected = true,
            dacName = "Kinera Celest Ruyi",
            dacSubtitle = "VID 0x0BDA · PID 0x4BE2",
            driverOwner = if (exclusiveClaimed) DriverOwner.NOT_UAPP_DIRECT else DriverOwner.ANDROID_ALSA,
            dacHardwareInfo = DacHardwareInfo(
                connected = true,
                deviceName = "Kinera Celest Ruyi",
                vid = 0x0BDA,
                pid = 0x4BE2,
                busSpeedLabel = "480M High-Speed",
                isExclusiveClaimed = exclusiveClaimed,
                ifaceId = 2,
                altSetting = if (exclusiveClaimed) 2 else -1,
                clockSourceId = 30,
                supportedRates = listOf(44100, 48000, 96000, 192000, 384000),
                featureUnitId = 16,
                volMinDb = -65.625,
                volMaxDb = 0.0
            ),
            externalMedia = ExternalMediaState(
                isMusicActive = !exclusiveClaimed,
                activeAppLabel = if (!exclusiveClaimed) "YouTube Music Morphe" else null,
                systemOutputSampleRateHz = 48000,
                usbCapabilityRates = listOf(44100, 48000, 96000, 192000),
                usbAlsaDevicePresent = true,
                notificationListenerGranted = true
            ),
            volumePercent = 30,
            volumeDb = -46.1,
            dspSnapshot = SamsungDspSnapshot(
                adaptSoundEnabled = false,
                adaptPresetName = "Off (no boost)",
                equalizerPresetIndex = 0,
                equalizerPresetLabel = "Balanced",
                volumeNormalizationEnabled = false,
                audioPath = 6,
                providerReachable = true
            )
        )

        override suspend fun scanLocalTracks(): List<LocalAudioTrack> = sampleTracks

        override suspend fun playLocalTrack(track: LocalAudioTrack, startupVolumeCap: Int): PlaybackStartResult {
            if (failNextLocalStart) {
                return PlaybackStartResult(false, errorMessage = "USB DAC not connected")
            }
            pausedState = false
            nativeRunning = true
            exclusiveClaimed = true
            localStartCount++
            return PlaybackStartResult(
                success = true,
                title = track.title,
                artist = track.artist,
                formatBadge = "FLAC 24/96",
                sampleRateHz = 96000,
                bitDepth = 24,
                durationMs = track.durationMs,
                dacName = "Kinera Celest Ruyi",
                bitPerfect = true,
                appliedVolumePercent = startupVolumeCap,
                appliedVolumeDb = -65.625 + (startupVolumeCap / 100.0) * 65.625,
                telemetry = SignalPathTelemetry(
                    running = true,
                    framesSubmitted = 1_152_000L,
                    urbsSubmitted = 1200L,
                    urbErrors = 0L,
                    underruns = 0L,
                    nonZeroLowBits = 2_292_960L,
                    exactMatch = !lastPeqEnabled,
                    peqActive = lastPeqEnabled,
                    decHash = "7e78e443abcdef012345678993c136",
                    usbHash = "7e78e443abcdef012345678993c136"
                )
            )
        }

        override suspend fun playLocalUri(uri: Uri, displayName: String, startupVolumeCap: Int): PlaybackStartResult =
            playLocalTrack(sampleTracks.first(), startupVolumeCap)

        override suspend fun playLocalPath(path: String, startupVolumeCap: Int): PlaybackStartResult =
            playLocalTrack(sampleTracks.first(), startupVolumeCap)

        override suspend fun resolveYouTubePlaylist(input: String): ResolvedYouTubePlaylist = ResolvedYouTubePlaylist(
            title = "Audiophile Reference Acoustics",
            uploader = "Reference Channel",
            url = input,
            items = listOf(
                YouTubeTrackItem("Acoustic Reference Live", "Reference Channel", "https://youtu.be/abc111", 210_000L),
                YouTubeTrackItem("Studio Master Session", "Reference Channel", "https://youtu.be/xyz222", 185_000L)
            )
        )

        override suspend fun playYouTubeUrl(
            input: String,
            preferOpus48k: Boolean,
            startupVolumeCap: Int,
            onProgress: (Long, Long) -> Unit,
            onCompleted: () -> Unit,
            onRuntimeError: (String) -> Unit
        ): PlaybackStartResult {
            pausedState = false
            nativeRunning = true
            exclusiveClaimed = true
            youtubeStartCount++
            youtubeStartGate?.await()
            lastYouTubeUrl = input
            val rate = if (preferOpus48k) 48000 else 44100
            return PlaybackStartResult(
                success = true,
                title = "Track $input",
                artist = "Reference Channel",
                formatBadge = if (preferOpus48k) "YT OPUS 48k" else "YT AAC 44k",
                sampleRateHz = rate,
                bitDepth = 16,
                durationMs = 210_000L,
                dacName = "Kinera Celest Ruyi",
                bitPerfect = true,
                appliedVolumePercent = startupVolumeCap,
                telemetry = SignalPathTelemetry(
                    running = true,
                    exactMatch = !lastPeqEnabled,
                    peqActive = lastPeqEnabled,
                    codecLabel = if (preferOpus48k) "YouTube itag 251 (Opus 160kbps)" else "YouTube itag 140 (AAC 128kbps)",
                    decoderLabel = "MediaCodec (AAC DRC Off)"
                )
            )
        }

        override suspend fun setPaused(paused: Boolean) {
            pausedState = paused
        }

        override suspend fun seekToMs(positionMs: Long) {
            lastSeekMs = positionMs
        }

        override suspend fun setHardwareVolume(percent: Int): Double {
            lastVolumePercent = percent
            return -65.625 + (percent / 100.0) * 65.625
        }

        override suspend fun setNativePeq(enabled: Boolean, gainsDb: List<Float>) {
            lastPeqEnabled = enabled
            lastPeqGains = gainsDb
        }

        override suspend fun stopAndRebind(tryRebind: Boolean): String {
            exclusiveClaimed = false
            nativeRunning = false
            pausedState = false
            rebindCount++
            return "connect(iface2)=0"
        }

        override suspend fun applyDspProfile(mode: DspProfileMode, preset: DspEqPreset): String {
            lastAppliedDspMode = mode
            lastAppliedDspPreset = preset
            return "OK_${mode.name}_${preset.name}"
        }

        override suspend fun applyEqualizerPreset(mode: DspProfileMode, preset: DspEqPreset): Boolean {
            lastAppliedDspPreset = preset
            return true
        }

        override suspend fun runDiagnosticProbe(probe: String): String {
            probesExecuted.add(probe)
            return when (probe) {
                "g1" -> "G1_RESULT=PASS"
                "g3" -> "G3_RESULT=PASS ClockID=30 FU=16"
                else -> "${probe.uppercase()}_RESULT=PASS"
            }
        }

        override suspend fun pollTelemetry(current: SignalPathTelemetry): TelemetryPollResult =
            TelemetryPollResult(current.copy(running = nativeRunning), 12_000L, 240_000L, pausedState)
    }
}

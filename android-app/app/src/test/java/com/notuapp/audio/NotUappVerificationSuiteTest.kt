package com.notuapp.audio

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.notuapp.audio.ui.AudioBackendGateway
import com.notuapp.audio.ui.DspEqPreset
import com.notuapp.audio.ui.DspProfileMode
import com.notuapp.audio.ui.HardwareStatusSnapshot
import com.notuapp.audio.ui.NotUappApp
import com.notuapp.audio.ui.NotUappController
import com.notuapp.audio.ui.PlaybackStartResult
import com.notuapp.audio.ui.SignalPathTelemetry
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

/**
 * End-to-end JVM + Robolectric + Compose UI verification suite driving the real NotUappApp
 * composable hierarchy, NotUappController, and Preferences DataStore persistence.
 * Hardware USB/Kernel/Network boundaries are isolated strictly behind AudioBackendGateway.
 */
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

        // Default: Material 3 Expressive (wavy scrubber + M3E player)
        composeRule.onNodeWithTag("screen_player_m3e").assertIsDisplayed()
        composeRule.onNodeWithTag("scrubber_wavy").assertIsDisplayed()

        // Navigate to Settings -> verify v0.2-alpha version label & switch to Midnight Violet Wave
        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.onNodeWithTag("screen_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("app_version_label").performScrollTo().assertTextContains("v0.2-alpha")

        composeRule.onNodeWithTag("theme_option_midnight_violet_wave").performScrollTo().performClick()
        composeRule.onNodeWithTag("tab_player").performClick()
        composeRule.onNodeWithTag("screen_player_violet").assertIsDisplayed()
        composeRule.onNodeWithTag("scrubber_waveform").assertIsDisplayed()

        // Switch to Samsung One UI 8.5 -> verify stepped volume slider & AMOLED player
        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.onNodeWithTag("theme_option_samsung_one_ui_85").performScrollTo().performClick()
        composeRule.onNodeWithTag("tab_player").performClick()
        composeRule.onNodeWithTag("screen_player_oneui").assertIsDisplayed()
        composeRule.onNodeWithTag("oneui_stepped_volume").performScrollTo().assertIsDisplayed()

        // Side-effect verification: DataStore file actually persisted Samsung One UI 8.5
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

        // Before playback, sample rate & bit depth are NOT hardcoded (Standby = 0)
        assertEquals(0, controller.uiState.value.sampleRateHz)
        assertEquals(0, controller.uiState.value.bitDepth)

        // Start playback from scanned local FLAC track via Library tab
        composeRule.onNodeWithTag("tab_library").performClick()
        composeRule.onNodeWithTag("screen_library").assertIsDisplayed()
        controller.playLocalTrack(fakeBackend.sampleTracks.first())
        composeRule.waitForIdle()

        // Assert Player active with bit-perfect state
        assertTrue(controller.uiState.value.isPlaying)
        assertTrue(controller.uiState.value.bitPerfectActive)
        assertEquals(DriverOwner.NOT_UAPP_DIRECT, controller.uiState.value.driverOwner)
        assertEquals(96000, controller.uiState.value.sampleRateHz)
        assertEquals(24, controller.uiState.value.bitDepth)

        // Pause -> retains state during grace period
        composeRule.onNodeWithTag("btn_play_pause").performScrollTo().performClick()
        assertTrue(controller.uiState.value.isPaused)
        assertFalse(controller.uiState.value.isPlaying)
        assertTrue(fakeBackend.pausedState)

        // Resume
        composeRule.onNodeWithTag("btn_play_pause").performClick()
        assertTrue(controller.uiState.value.isPlaying)
        assertFalse(fakeBackend.pausedState)

        // Seek to 50%
        controller.seekToFraction(0.5f)
        assertEquals(120_000L, fakeBackend.lastSeekMs)

        // Mute & unmute hardware volume
        composeRule.onNodeWithTag("btn_mute").performScrollTo().performClick()
        assertEquals(0, controller.uiState.value.hardwareVolumePercent)
        composeRule.onNodeWithTag("btn_mute").performClick()
        assertTrue(controller.uiState.value.hardwareVolumePercent > 0)

        // Open Signal Path verification sheet -> verify centered status pill & 5-stage SignalFlowGraph
        composeRule.onNodeWithTag("signal_path_pill").performScrollTo().performClick()
        composeRule.onNodeWithTag("sheet_signal_path").assertIsDisplayed()
        composeRule.onNodeWithTag("sheet_signal_status_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("signal_flow_graph").assertIsDisplayed()
        controller.toggleSignalPathSheet(false)
        composeRule.waitForIdle()

        // Stop & Rebind releases DAC cleanly and resets sample rate to standby
        composeRule.onNodeWithTag("btn_stop_rebind").performScrollTo().performClick()
        assertTrue(fakeBackend.rebindCount >= 1)
        assertFalse(controller.uiState.value.isPlaying)
        assertFalse(controller.uiState.value.bitPerfectActive)
        assertEquals(0, controller.uiState.value.sampleRateHz)
        assertEquals(DriverOwner.ANDROID_ALSA, controller.uiState.value.driverOwner)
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

        // Start playback in Bit-Perfect mode first
        controller.playLocalTrack(fakeBackend.sampleTracks.first())
        composeRule.waitForIdle()
        assertTrue(controller.uiState.value.settings.bitPerfectOutput)
        assertTrue(controller.uiState.value.bitPerfectActive)
        assertFalse(fakeBackend.lastPeqEnabled)

        // Open DAC & DSP in Theme 1 (Material 3 Expressive) -> select Bass+
        composeRule.onNodeWithTag("tab_dac_dsp").performClick()
        composeRule.onNodeWithTag("card_dac_hardware_status").assertIsDisplayed()
        composeRule.onNodeWithTag("dsp_coupling_status_note").performScrollTo()
        composeRule.onNodeWithTag("preset_bass_plus").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Strict 2-way coupling: Bass+ turns Bit-Perfect OFF & enables native PEQ
        assertEquals(DspEqPreset.BASS_PLUS, controller.uiState.value.usbDacPreset)
        assertFalse(controller.uiState.value.settings.bitPerfectOutput)
        assertFalse(controller.uiState.value.bitPerfectActive)
        assertTrue(fakeBackend.lastPeqEnabled)

        // Bug #1 fix: Clicking USB DAC again or switching Phone Speaker -> USB DAC NEVER resets Bass+
        composeRule.onNodeWithTag("dsp_profile_usb_dac").performScrollTo().performClick()
        assertEquals(DspEqPreset.BASS_PLUS, controller.uiState.value.usbDacPreset)
        composeRule.onNodeWithTag("dsp_profile_phone_speaker").performScrollTo().performClick()
        composeRule.onNodeWithTag("dsp_profile_usb_dac").performScrollTo().performClick()
        assertEquals(DspEqPreset.BASS_PLUS, controller.uiState.value.usbDacPreset)

        // Adjust M3E PEQ band -> switches to Custom & updates native C++ PEQ gains
        controller.updatePeqBand(0, 5.0f)
        composeRule.waitForIdle()
        assertEquals(DspEqPreset.CUSTOM, controller.uiState.value.usbDacPreset)
        assertEquals(5.0f, fakeBackend.lastPeqGains[0], 0.01f)

        // Toggle Bit-Perfect ON -> switches USB DAC to Off (Bit-Perfect) & disables native PEQ
        controller.setBitPerfectOutput(true)
        composeRule.waitForIdle()
        assertEquals(DspEqPreset.OFF_BIT_PERFECT, controller.uiState.value.usbDacPreset)
        assertTrue(controller.uiState.value.settings.bitPerfectOutput)
        assertTrue(controller.uiState.value.bitPerfectActive)
        assertFalse(fakeBackend.lastPeqEnabled)

        // Toggle Bit-Perfect OFF -> restores Custom without wiping saved curve!
        controller.setBitPerfectOutput(false)
        composeRule.waitForIdle()
        assertEquals(DspEqPreset.CUSTOM, controller.uiState.value.usbDacPreset)
        assertTrue(fakeBackend.lastPeqEnabled)
        assertEquals(5.0f, fakeBackend.lastPeqGains[0], 0.01f)

        // Verify Theme 2 (Midnight Violet Wave) and Theme 3 (One UI 8.5) both have full presets & 5-band PEQ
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

        // Play local FLAC and seek to 45s
        controller.playLocalTrack(fakeBackend.sampleTracks.first())
        controller.seekToMs(45_000L)
        composeRule.waitForIdle()
        assertTrue(controller.uiState.value.isPlaying)

        // Another app (e.g. YouTube Music Morphe) requests AudioFocus -> immediate release & rebind
        controller.onAudioFocusLost(permanent = true)
        composeRule.waitForIdle()
        assertEquals(1, fakeBackend.rebindCount)
        assertTrue(controller.uiState.value.autoReleasedForSystem)
        assertEquals(DriverOwner.ANDROID_ALSA, controller.uiState.value.driverOwner)
        assertEquals(45_000L, controller.uiState.value.savedResumePositionMs)
        composeRule.onNodeWithTag("banner_auto_released").performScrollTo().assertIsDisplayed()

        // Tap Play -> seamlessly re-claims DAC and seeks back to 45_000 ms!
        composeRule.onNodeWithTag("btn_play_pause").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(controller.uiState.value.isPlaying)
        assertFalse(controller.uiState.value.autoReleasedForSystem)
        assertEquals(45_000L, fakeBackend.lastSeekMs)

        // Pause + user switches apps (onAppBackgrounded) -> proactively releases BEFORE external AudioTrack opens!
        controller.togglePlayPause()
        assertTrue(controller.uiState.value.isPaused)
        controller.onAppBackgrounded()
        composeRule.waitForIdle()
        assertEquals(2, fakeBackend.rebindCount)
        assertTrue(controller.uiState.value.autoReleasedForSystem)
        assertEquals(DriverOwner.ANDROID_ALSA, controller.uiState.value.driverOwner)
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
        assertEquals("Acoustic Reference Live", controller.uiState.value.trackTitle)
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
        composeRule.onNodeWithTag("btn_toggle_advanced_debug").performScrollTo().performClick()
        composeRule.onNodeWithTag("panel_advanced_debug").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("probe_g1").performScrollTo().performClick()
        composeRule.onNodeWithTag("probe_g3").performScrollTo().performClick()
        assertEquals(listOf("g1", "g3"), fakeBackend.probesExecuted)
        composeRule.onNodeWithTag("debug_log_console").performScrollTo()
            .assertTextContains("G1_RESULT=PASS", substring = true)
            .assertTextContains("G3_RESULT=PASS", substring = true)
    }

    private class FakeAudioBackendGateway : AudioBackendGateway {
        var pausedState = false
        var lastSeekMs = -1L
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
            pausedState = false
            exclusiveClaimed = true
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
            onCompleted: () -> Unit
        ): PlaybackStartResult {
            pausedState = false
            exclusiveClaimed = true
            return PlaybackStartResult(
                success = true,
                title = "Acoustic Reference Live",
                artist = "Reference Channel",
                formatBadge = "YT OPUS 48k",
                sampleRateHz = 48000,
                bitDepth = 16,
                durationMs = 210_000L,
                dacName = "Kinera Celest Ruyi",
                bitPerfect = true,
                telemetry = SignalPathTelemetry(
                    running = true,
                    exactMatch = !lastPeqEnabled,
                    peqActive = lastPeqEnabled,
                    codecLabel = "YouTube itag 251 (Opus 160kbps)",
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

        override suspend fun setHardwareVolume(percent: Int): Double = -65.625 + (percent / 100.0) * 65.625

        override suspend fun setNativePeq(enabled: Boolean, gainsDb: List<Float>) {
            lastPeqEnabled = enabled
            lastPeqGains = gainsDb
        }

        override suspend fun stopAndRebind(): String {
            exclusiveClaimed = false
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

        override suspend fun pollTelemetry(current: SignalPathTelemetry): Pair<SignalPathTelemetry, Triple<Long, Long, Boolean>> =
            current to Triple(12_000L, 240_000L, pausedState)
    }
}

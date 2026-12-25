package com.notuapp.audio.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import com.notuapp.audio.ui.components.NotUappBottomBar
import com.notuapp.audio.ui.screens.DacDspScreen
import com.notuapp.audio.ui.screens.LibraryScreen
import com.notuapp.audio.ui.screens.PlayerScreen
import com.notuapp.audio.ui.screens.SettingsScreen
import com.notuapp.audio.ui.screens.SignalPathBottomSheet
import com.notuapp.audio.ui.theme.NotUappTheme

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun NotUappApp(
    controller: NotUappController,
    onPickSafFile: () -> Unit,
    onRequestMediaPermissionOrScan: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit = {}
) {
    val state by controller.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusBanner) {
        val message = state.statusBanner
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
            controller.clearStatusBanner()
        }
    }

    NotUappTheme(themeId = state.activeTheme) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .semantics { testTagsAsResourceId = true },
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                NotUappBottomBar(
                    activeTab = state.activeTab,
                    onSelectTab = controller::selectTab,
                    immersiveMode = state.settings.fullscreenImmersiveMode
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
                    .consumeWindowInsets(innerPadding)
            ) {
                when (state.activeTab) {
                    AppTab.PLAYER -> PlayerScreen(
                        state = state,
                        onTogglePlayPause = controller::togglePlayPause,
                        onSkipNext = controller::skipNext,
                        onSkipPrev = controller::skipPrevious,
                        onSeekFraction = controller::seekToFraction,
                        onVolumeChange = controller::setHardwareVolume,
                        onToggleMute = controller::toggleMute,
                        onToggleShuffle = controller::toggleShuffle,
                        onToggleRepeat = controller::toggleRepeat,
                        onToggleFavorite = { controller.toggleFavorite() },
                        onOpenSignalPath = { controller.toggleSignalPathSheet(true) },
                        onOpenLibrary = { controller.selectTab(AppTab.LIBRARY) },
                        onStopAndRebind = controller::stopAndRebind
                    )
                    AppTab.LIBRARY -> LibraryScreen(
                        state = state,
                        onSelectFilter = controller::setLibraryFilter,
                        onSearchInputChange = controller::updateSearchOrUrlInput,
                        onSubmitYouTube = { controller.submitYouTubeInput() },
                        onPickSafFile = onPickSafFile,
                        onRequestScanPermissionOrRescan = onRequestMediaPermissionOrScan,
                        onPlayLocalTrack = controller::playLocalTrack,
                        onPlayYouTubeItem = controller::playYouTubeItem,
                        onPlayPlaylistAll = controller::playScannedPlaylistAll,
                        onClearScannedPlaylist = controller::clearScannedPlaylist,
                        onToggleFavorite = controller::toggleFavorite,
                        onTogglePlayPause = controller::togglePlayPause,
                        onSkipNext = controller::skipNext,
                        onOpenPlayer = { controller.selectTab(AppTab.PLAYER) },
                        onOpenSettings = { controller.selectTab(AppTab.SETTINGS) }
                    )
                    AppTab.DAC_DSP -> DacDspScreen(
                        state = state,
                        onSelectDspProfile = controller::selectDspProfile,
                        onSelectPreset = controller::selectDspPreset,
                        onUpdatePeqBand = controller::updatePeqBand,
                        onToggleBitPerfectOutput = controller::setBitPerfectOutput,
                        onToggleHardwareVolume = controller::setHardwareVolumeControl,
                        onRebindSystemAudio = controller::stopAndRebind,
                        onOpenSettings = { controller.selectTab(AppTab.SETTINGS) },
                        onOpenNotificationListenerSettings = onOpenNotificationListenerSettings
                    )
                    AppTab.SETTINGS -> SettingsScreen(
                        state = state,
                        onSelectTheme = controller::selectTheme,
                        onToggleAutoUsbClean = controller::setAutoUsbDspClean,
                        onToggleAutoRestore = controller::setAutoRestoreEveryday,
                        onTogglePreferOpus = controller::setPreferOpus48k,
                        onToggleGapless = controller::setGaplessPlayback,
                        onToggleHwVolume = controller::setHardwareVolumeControl,
                        onToggleBitPerfect = controller::setBitPerfectOutput,
                        onToggleFullscreenImmersive = controller::setFullscreenImmersiveMode,
                        onToggleAutoReleaseFocus = controller::setAutoReleaseDacOnFocusLoss,
                        onToggleAutoReleasePause = controller::setAutoReleaseOnPause,
                        onOpenNotificationListenerSettings = onOpenNotificationListenerSettings,
                        onStartupVolumeCapChange = controller::setStartupVolumeCap,
                        onToggleAdvancedDebug = { controller.toggleAdvancedDebug() },
                        onRunProbe = controller::runDiagnosticProbe,
                        onClearLogs = controller::clearLogs
                    )
                }
            }

            if (state.showSignalPathSheet) {
                SignalPathBottomSheet(
                    state = state,
                    onDismiss = { controller.toggleSignalPathSheet(false) },
                    onOpenNotificationListenerSettings = onOpenNotificationListenerSettings
                )
            }
        }
    }
}

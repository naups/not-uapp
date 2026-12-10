package com.notuapp.audio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notuapp.audio.AppThemeId
import com.notuapp.audio.DriverOwner
import com.notuapp.audio.ui.NotUappUiState
import com.notuapp.audio.ui.components.HiResArtworkCard
import com.notuapp.audio.ui.components.OneUiSteppedVolumeSlider
import com.notuapp.audio.ui.components.SignalFlowGraph
import com.notuapp.audio.ui.components.WaveformProgressScrubber
import com.notuapp.audio.ui.components.WavyProgressScrubber
import com.notuapp.audio.ui.formatTimeMs
import com.notuapp.audio.ui.theme.LocalNotUappPalette
import kotlin.math.roundToInt

@Composable
fun PlayerScreen(
    state: NotUappUiState,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrev: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenSignalPath: () -> Unit,
    onOpenLibrary: () -> Unit,
    onStopAndRebind: () -> Unit
) {
    when (state.activeTheme) {
        AppThemeId.MATERIAL_3_EXPRESSIVE -> Material3ExpressivePlayer(
            state = state,
            onTogglePlayPause = onTogglePlayPause,
            onSkipNext = onSkipNext,
            onSkipPrev = onSkipPrev,
            onSeekFraction = onSeekFraction,
            onVolumeChange = onVolumeChange,
            onToggleMute = onToggleMute,
            onToggleShuffle = onToggleShuffle,
            onToggleRepeat = onToggleRepeat,
            onToggleFavorite = onToggleFavorite,
            onOpenSignalPath = onOpenSignalPath,
            onOpenLibrary = onOpenLibrary,
            onStopAndRebind = onStopAndRebind
        )
        AppThemeId.MIDNIGHT_VIOLET_WAVE -> MidnightVioletPlayer(
            state = state,
            onTogglePlayPause = onTogglePlayPause,
            onSkipNext = onSkipNext,
            onSkipPrev = onSkipPrev,
            onSeekFraction = onSeekFraction,
            onVolumeChange = onVolumeChange,
            onToggleMute = onToggleMute,
            onToggleShuffle = onToggleShuffle,
            onToggleRepeat = onToggleRepeat,
            onOpenSignalPath = onOpenSignalPath,
            onStopAndRebind = onStopAndRebind
        )
        AppThemeId.SAMSUNG_ONE_UI_85 -> SamsungOneUiPlayer(
            state = state,
            onTogglePlayPause = onTogglePlayPause,
            onSkipNext = onSkipNext,
            onSkipPrev = onSkipPrev,
            onSeekFraction = onSeekFraction,
            onVolumeChange = onVolumeChange,
            onToggleMute = onToggleMute,
            onToggleShuffle = onToggleShuffle,
            onToggleRepeat = onToggleRepeat,
            onOpenSignalPath = onOpenSignalPath,
            onStopAndRebind = onStopAndRebind
        )
    }
}

@Composable
private fun Material3ExpressivePlayer(
    state: NotUappUiState,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrev: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenSignalPath: () -> Unit,
    onOpenLibrary: () -> Unit,
    onStopAndRebind: () -> Unit
) {
    val p = LocalNotUappPalette.current
    val isFav = state.currentTrackId.isNotEmpty() && state.currentTrackId in state.favoriteTrackIds

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(p.playerCanvasTop, p.playerCanvasBottom)))
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 12.dp)
            .testTag("screen_player_m3e"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top bar matching PixelPlayer / Stitch v2
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(p.playerDockSurface)
                    .clickable(onClick = onOpenLibrary),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Back to library", tint = p.textPrimary)
            }
            Text(
                text = "Now Playing",
                color = p.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.playerDockSurface)
                        .clickable(onClick = onOpenSignalPath),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = "Signal Path", tint = p.primaryAccent, modifier = Modifier.size(19.dp))
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.playerDockSurface)
                        .clickable(onClick = onOpenLibrary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Queue", tint = p.textPrimary, modifier = Modifier.size(19.dp))
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        HiResArtworkCard(
            themeId = AppThemeId.MATERIAL_3_EXPRESSIVE,
            title = state.trackTitle,
            formatBadge = state.trackFormatBadge,
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .aspectRatio(1f)
        )

        Spacer(Modifier.height(20.dp))

        Text(
            text = state.trackTitle,
            color = p.textPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = state.trackArtist,
            color = p.textSecondary,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(Modifier.height(10.dp))

        // Tappable Signal Path pill badge
        Row(
            modifier = Modifier
                .testTag("signal_path_pill")
                .clip(RoundedCornerShape(999.dp))
                .background(p.playerDockSurface)
                .clickable(onClick = onOpenSignalPath)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Rounded.Usb, contentDescription = null, tint = p.primaryAccent, modifier = Modifier.size(14.dp))
            Text(
                text = state.dacBadgeSummary,
                color = p.primaryAccent,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (state.autoReleasedForSystem) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "DAC auto-released for Android · Tap Play to resume (${formatTimeMs(state.savedResumePositionMs)})",
                color = p.secondaryAccent,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("banner_auto_released")
            )
        }

        Spacer(Modifier.height(16.dp))

        // Signature M3 Expressive Wavy Scrubber
        WavyProgressScrubber(
            progress = state.progressFraction,
            onSeek = onSeekFraction,
            activeColor = p.primaryAccent,
            trackColor = p.playerSideButtonFill.copy(alpha = 0.7f)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(formatTimeMs(state.positionMs), color = p.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Text(formatTimeMs(state.durationMs), color = p.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }

        Spacer(Modifier.height(14.dp))

        // Signature Giant Squircle Pause flanked by large circular tonal Prev/Next
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(p.playerSideButtonFill)
                    .testTag("btn_prev")
                    .clickable(onClick = onSkipPrev),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = p.textPrimary, modifier = Modifier.size(28.dp))
            }
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(p.playerCtaFill)
                    .testTag("btn_play_pause")
                    .clickable(onClick = onTogglePlayPause),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    tint = p.playerCtaContent,
                    modifier = Modifier.size(36.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(p.playerSideButtonFill)
                    .testTag("btn_next")
                    .clickable(onClick = onSkipNext),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = p.textPrimary, modifier = Modifier.size(28.dp))
            }
        }

        Spacer(Modifier.height(16.dp))

        // Compact DAC hardware volume pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(p.playerDockSurface)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onToggleMute, modifier = Modifier.size(34.dp).testTag("btn_mute")) {
                Icon(
                    imageVector = if (state.isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = "Mute DAC",
                    tint = p.primaryAccent,
                    modifier = Modifier.size(18.dp)
                )
            }
            Slider(
                value = state.hardwareVolumePercent.toFloat(),
                onValueChange = { onVolumeChange(it.roundToInt()) },
                valueRange = 0f..100f,
                modifier = Modifier.weight(1f).testTag("slider_hw_volume"),
                colors = SliderDefaults.colors(
                    thumbColor = p.primaryAccent,
                    activeTrackColor = p.primaryAccent,
                    inactiveTrackColor = p.playerSideButtonFill
                )
            )
            Text(
                text = "${state.hardwareVolumePercent}%",
                color = p.textPrimary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.width(36.dp),
                textAlign = TextAlign.End
            )
        }

        Spacer(Modifier.height(12.dp))

        // Connected dark pill bottom action dock (#3F192D)
        Row(
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .clip(RoundedCornerShape(999.dp))
                .background(p.playerDockSurface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onToggleShuffle, modifier = Modifier.size(38.dp).testTag("btn_shuffle")) {
                Icon(
                    Icons.Rounded.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (state.shuffleEnabled) p.primaryAccent else p.textSecondary
                )
            }
            IconButton(onClick = onToggleRepeat, modifier = Modifier.size(38.dp).testTag("btn_repeat")) {
                Icon(
                    Icons.Rounded.Repeat,
                    contentDescription = "Repeat",
                    tint = if (state.repeatEnabled) p.primaryAccent else p.textSecondary
                )
            }
            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(38.dp).testTag("btn_favorite")) {
                Icon(
                    if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "Favorite",
                    tint = if (isFav) p.primaryAccent else p.textSecondary
                )
            }
            IconButton(onClick = onStopAndRebind, modifier = Modifier.size(38.dp).testTag("btn_stop_rebind")) {
                Icon(
                    Icons.Rounded.Stop,
                    contentDescription = "Stop and Rebind DAC",
                    tint = p.textSecondary
                )
            }
        }
    }
}

@Composable
private fun MidnightVioletPlayer(
    state: NotUappUiState,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrev: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onOpenSignalPath: () -> Unit,
    onStopAndRebind: () -> Unit
) {
    val p = LocalNotUappPalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(p.playerCanvasTop, p.playerCanvasBottom)))
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 12.dp)
            .testTag("screen_player_violet"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "NOT-UAPP",
                color = p.textSecondary,
                fontSize = 12.sp,
                letterSpacing = 1.6.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.clickable(onClick = onOpenSignalPath)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (state.dacConnected) p.statusGreen else p.secondaryAccent)
                )
                Text("USB", color = p.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }

        Spacer(Modifier.height(16.dp))

        HiResArtworkCard(
            themeId = AppThemeId.MIDNIGHT_VIOLET_WAVE,
            title = state.trackTitle,
            formatBadge = state.trackFormatBadge,
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .aspectRatio(1f)
        )

        Spacer(Modifier.height(20.dp))

        Text(
            text = state.trackTitle,
            color = p.textPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = state.trackArtist,
            color = p.textSecondary,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(Modifier.height(12.dp))

        // Translucent frosted DAC pill
        Row(
            modifier = Modifier
                .testTag("signal_path_pill")
                .clip(RoundedCornerShape(999.dp))
                .background(p.cardSurface.copy(alpha = 0.72f))
                .border(1.dp, p.cardBorder, RoundedCornerShape(999.dp))
                .clickable(onClick = onOpenSignalPath)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(p.secondaryAccent))
            Text(
                text = state.dacBadgeSummary,
                color = p.textSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (state.autoReleasedForSystem) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "DAC auto-released for Android · Tap Play to resume (${formatTimeMs(state.savedResumePositionMs)})",
                color = p.secondaryAccent,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("banner_auto_released")
            )
        }

        Spacer(Modifier.height(20.dp))

        // Signature Midnight Violet: Pure WHITE circular Play button positioned ABOVE waveform scrubber!
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            IconButton(onClick = onToggleRepeat, modifier = Modifier.testTag("btn_repeat")) {
                Icon(
                    Icons.Rounded.Repeat,
                    contentDescription = "Repeat",
                    tint = if (state.repeatEnabled) Color.White else p.textMuted
                )
            }
            IconButton(onClick = onSkipPrev, modifier = Modifier.testTag("btn_prev")) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(28.dp))
            }
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .testTag("btn_play_pause")
                    .clickable(onClick = onTogglePlayPause),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    tint = p.playerCtaContent,
                    modifier = Modifier.size(34.dp)
                )
            }
            IconButton(onClick = onSkipNext, modifier = Modifier.testTag("btn_next")) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(28.dp))
            }
            IconButton(onClick = onToggleShuffle, modifier = Modifier.testTag("btn_shuffle")) {
                Icon(
                    Icons.Rounded.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (state.shuffleEnabled) Color.White else p.textMuted
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Vertical-bar Audio Waveform Scrubber below transport row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(formatTimeMs(state.positionMs), color = p.textMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            WaveformProgressScrubber(
                progress = state.progressFraction,
                onSeek = onSeekFraction,
                activeColor = Color.White,
                inactiveColor = p.primaryAccent.copy(alpha = 0.65f),
                modifier = Modifier.weight(1f)
            )
            Text(formatTimeMs(state.durationMs), color = p.textMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }

        Spacer(Modifier.height(14.dp))

        // Clean inline DAC HW volume slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onToggleMute, modifier = Modifier.size(34.dp).testTag("btn_mute")) {
                Icon(
                    imageVector = if (state.isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = "Mute DAC",
                    tint = p.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Slider(
                value = state.hardwareVolumePercent.toFloat(),
                onValueChange = { onVolumeChange(it.roundToInt()) },
                valueRange = 0f..100f,
                modifier = Modifier.weight(1f).testTag("slider_hw_volume"),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = p.secondaryAccent,
                    inactiveTrackColor = p.cardSurfaceElevated
                )
            )
            Text(
                text = "${state.hardwareVolumePercent}%",
                color = p.textSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.width(34.dp),
                textAlign = TextAlign.End
            )
            IconButton(onClick = onStopAndRebind, modifier = Modifier.size(34.dp).testTag("btn_stop_rebind")) {
                Icon(Icons.Rounded.Stop, contentDescription = "Stop and Rebind", tint = p.textMuted, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun SamsungOneUiPlayer(
    state: NotUappUiState,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrev: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onOpenSignalPath: () -> Unit,
    onStopAndRebind: () -> Unit
) {
    val p = LocalNotUappPalette.current
    val volStep = (state.hardwareVolumePercent / 10f).roundToInt().coerceIn(0, 10)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("screen_player_oneui"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Minimal One UI top header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = p.textSecondary, modifier = Modifier.size(20.dp))
            Text("not-uapp", color = p.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            IconButton(onClick = onOpenSignalPath, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Usb, contentDescription = "USB Signal Path", tint = p.primaryAccent, modifier = Modifier.size(20.dp))
            }
        }

        Spacer(Modifier.height(14.dp))

        HiResArtworkCard(
            themeId = AppThemeId.SAMSUNG_ONE_UI_85,
            title = state.trackTitle,
            formatBadge = state.trackFormatBadge,
            modifier = Modifier
                .fillMaxWidth(0.76f)
                .aspectRatio(1f)
        )

        Spacer(Modifier.height(18.dp))

        Text(
            text = state.trackTitle,
            color = p.textPrimary,
            fontSize = 21.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = state.trackArtist,
            color = p.textSecondary,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(Modifier.height(10.dp))

        // Subtle Samsung Blue DAC pill
        Row(
            modifier = Modifier
                .testTag("signal_path_pill")
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xFF12233C))
                .clickable(onClick = onOpenSignalPath)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(p.primaryAccent))
            Text(
                text = state.dacBadgeSummary,
                color = p.secondaryAccent,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (state.autoReleasedForSystem) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "DAC auto-released for Android · Tap Play to resume (${formatTimeMs(state.savedResumePositionMs)})",
                color = p.primaryAccent,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("banner_auto_released")
            )
        }

        Spacer(Modifier.height(14.dp))

        // Crisp One UI thin seekbar
        Slider(
            value = state.progressFraction,
            onValueChange = onSeekFraction,
            valueRange = 0f..1f,
            modifier = Modifier.fillMaxWidth().testTag("scrubber_oneui"),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color(0xFF2C2C32)
            )
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(formatTimeMs(state.positionMs), color = p.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Text(formatTimeMs(state.durationMs), color = p.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }

        Spacer(Modifier.height(12.dp))

        // Monochrome transport controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            IconButton(onClick = onToggleShuffle, modifier = Modifier.testTag("btn_shuffle")) {
                Icon(Icons.Rounded.Shuffle, contentDescription = "Shuffle", tint = if (state.shuffleEnabled) p.primaryAccent else p.textSecondary)
            }
            IconButton(onClick = onSkipPrev, modifier = Modifier.testTag("btn_prev")) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(28.dp))
            }
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .testTag("btn_play_pause")
                    .clickable(onClick = onTogglePlayPause),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    tint = Color.Black,
                    modifier = Modifier.size(32.dp)
                )
            }
            IconButton(onClick = onSkipNext, modifier = Modifier.testTag("btn_next")) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(28.dp))
            }
            IconButton(onClick = onToggleRepeat, modifier = Modifier.testTag("btn_repeat")) {
                Icon(Icons.Rounded.Repeat, contentDescription = "Repeat", tint = if (state.repeatEnabled) p.primaryAccent else p.textSecondary)
            }
        }

        Spacer(Modifier.height(16.dp))

        // Signature One UI 26dp squircle card with stepped dotted DAC Hardware Volume slider
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(p.cardSurface)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.clickable(onClick = onToggleMute).testTag("btn_mute")
                ) {
                    Icon(
                        imageVector = if (state.isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = "Mute DAC",
                        tint = p.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text("DAC Hardware Volume", color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Step $volStep / 10",
                        color = p.primaryAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = "Stop and Rebind",
                        tint = p.textSecondary,
                        modifier = Modifier.size(18.dp).testTag("btn_stop_rebind").clickable(onClick = onStopAndRebind)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            OneUiSteppedVolumeSlider(
                percent = state.hardwareVolumePercent,
                onVolumeChange = onVolumeChange,
                accentColor = p.primaryAccent,
                trackColor = Color(0xFF2B2B30),
                thumbInnerColor = p.cardSurface
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignalPathBottomSheet(
    state: NotUappUiState,
    onDismiss: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit = {}
) {
    val p = LocalNotUappPalette.current
    val tel = state.telemetry

    val (statusLabel, statusTint) = when {
        state.driverOwner == DriverOwner.NOT_UAPP_DIRECT && state.bitPerfectActive ->
            "0 AUDIOFLINGER TRACKS · BIT-PERFECT" to p.statusGreen
        state.driverOwner == DriverOwner.NOT_UAPP_DIRECT && state.peqEngineActive ->
            "0 AUDIOFLINGER TRACKS · PEQ (${state.usbDacPreset.label.uppercase()})" to p.primaryAccent
        state.driverOwner == DriverOwner.ANDROID_ALSA && state.externalMedia.isMusicActive ->
            "ANDROID ALSA MIXER · ${state.externalMedia.activeAppLabel?.uppercase() ?: "EXTERNAL APP"}" to p.secondaryAccent
        state.driverOwner == DriverOwner.ANDROID_ALSA ->
            "USB DAC · ANDROID ALSA STANDBY" to p.secondaryAccent
        else ->
            "USB STANDBY · NO EXCLUSIVE LOCK" to p.textMuted
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = p.cardSurface,
        contentColor = p.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .testTag("sheet_signal_path"),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Audit Fix #6: Spacious centered 2-line header (title + centered status pill below)
            Text(
                text = "Signal Path & Verification",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = p.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(statusTint.copy(alpha = 0.16f))
                    .border(1.dp, statusTint.copy(alpha = 0.4f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .testTag("sheet_signal_status_pill"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = statusLabel,
                    color = statusTint,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(16.dp))

            // Audit Fix #3 & #7: Visual 5-stage Signal Flow Graph
            SignalFlowGraph(
                state = state,
                compact = false,
                onRequestNotificationAccess = onOpenNotificationListenerSettings
            )

            Spacer(Modifier.height(14.dp))

            // Evenly justified 3-column metrics strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SignalMetricCard("ERRS", tel.urbErrors.toString(), Modifier.weight(1f))
                SignalMetricCard("UNDERRUNS", tel.underruns.toString(), Modifier.weight(1f))
                SignalMetricCard("24-BIT LSB", tel.nonZeroLowBits.toString(), Modifier.weight(1f))
            }

            Spacer(Modifier.height(12.dp))

            // Bit-Exact SHA-256 Proof box
            val (proofLabel, proofColor) = when {
                state.peqEngineActive && tel.running -> "MODIFIED BY PEQ" to p.primaryAccent
                tel.exactMatch -> "EXACT MATCH" to p.statusGreen
                else -> "AWAITING STREAM" to p.textMuted
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(p.cardSurfaceElevated)
                    .padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Bit-Exact SHA-256 Proof",
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = proofColor,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = proofLabel,
                        color = proofColor,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (tel.decHash.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "DEC: ${tel.decHash.take(28)}…",
                        color = p.textMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "USB: ${tel.usbHash.take(28)}…",
                        color = p.textMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun SignalMetricCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val p = LocalNotUappPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(p.cardSurfaceElevated)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            color = p.textMuted,
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            color = p.textPrimary,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

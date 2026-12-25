package com.notuapp.audio.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notuapp.audio.DriverOwner
import com.notuapp.audio.ui.NotUappUiState
import com.notuapp.audio.ui.PlaybackSourceType
import com.notuapp.audio.ui.formatSampleRate
import com.notuapp.audio.ui.theme.LocalNotUappPalette

private data class SignalNode(
    val stageTag: String,
    val title: String,
    val detail: String,
    val icon: ImageVector,
    val accent: Color,
    val active: Boolean
)

/**
 * Visual 5-stage Audio Signal Flow Diagram:
 *   Source ↓ Engine / Mixer ↓ DSP / PEQ ↓ USB DAC Hardware ↓ IEM / Speaker
 * Renders honestly for Direct USB (Bit-Perfect or PEQ), External Apps (e.g. YouTube Music Morphe via ALSA),
 * and Standby modes across all 3 themes.
 */
@Composable
fun SignalFlowGraph(
    state: NotUappUiState,
    compact: Boolean = false,
    onRequestNotificationAccess: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val p = LocalNotUappPalette.current
    val tel = state.telemetry
    val hw = state.dacHardwareInfo
    val ext = state.externalMedia
    val sa = state.samsungDspSnapshot

    val isDirectUsb = state.driverOwner == DriverOwner.NOT_UAPP_DIRECT
    val isAlsa = state.driverOwner == DriverOwner.ANDROID_ALSA
    val isExternalPlaying = isAlsa && ext.isMusicActive

    val nodes = listOf(
        // 1. Source
        when {
            isDirectUsb && state.sourceType != PlaybackSourceType.IDLE -> SignalNode(
                stageTag = "SOURCE",
                title = state.trackTitle,
                detail = "${tel.codecLabel} · ${formatSampleRate(state.sampleRateHz)} / ${state.bitDepth}-bit",
                icon = Icons.Rounded.MusicNote,
                accent = p.accentForeground,
                active = true
            )
            isExternalPlaying -> SignalNode(
                stageTag = "SOURCE",
                title = ext.activeAppLabel ?: "External Media App",
                detail = ext.trackTitle?.let { t ->
                    if (!ext.trackArtist.isNullOrBlank()) "$t · ${ext.trackArtist}" else t
                } ?: if (ext.notificationListenerGranted) {
                    "System Audio Playing (no session metadata)"
                } else {
                    "Enable Notification Access to show app & track name"
                },
                icon = Icons.Rounded.MusicNote,
                accent = p.secondaryAccent,
                active = true
            )
            else -> SignalNode(
                stageTag = "SOURCE",
                title = if (state.autoReleasedForSystem) "${state.trackTitle} (Auto-Released)" else "Idle / Ready",
                detail = if (state.autoReleasedForSystem) {
                    "DAC handed back to Android · tap Play to resume"
                } else {
                    "Pick FLAC/WAV, share YouTube, or play any app"
                },
                icon = Icons.Rounded.MusicNote,
                accent = p.textMuted,
                active = false
            )
        },
        // 2. Engine / Mixer
        when {
            isDirectUsb -> SignalNode(
                stageTag = "ENGINE",
                title = "not-uapp Direct USB (usbdevfs)",
                detail = "16-URB ISO ASAP · iface ${tel.ifaceId} alt ${tel.altSetting} · 0 AudioFlinger tracks",
                icon = Icons.Rounded.Memory,
                accent = p.statusGreen,
                active = true
            )
            isAlsa -> SignalNode(
                stageTag = "MIXER",
                title = "Android AudioFlinger (ALSA)",
                detail = "System Mixer (~${formatSampleRate(ext.systemOutputSampleRateHz)} default) · USB Shared",
                icon = Icons.Rounded.Memory,
                accent = if (isExternalPlaying) p.secondaryAccent else p.textMuted,
                active = isExternalPlaying
            )
            else -> SignalNode(
                stageTag = "MIXER",
                title = "Android AudioFlinger",
                detail = "Internal Audio Route (~${formatSampleRate(ext.systemOutputSampleRateHz)})",
                icon = Icons.Rounded.Memory,
                accent = p.textMuted,
                active = false
            )
        },
        // 3. DSP & Equalizer
        when {
            isDirectUsb && !state.peqEngineActive -> SignalNode(
                stageTag = "DSP",
                title = "Bit-Perfect Bypass (Off)",
                detail = "not-uapp PEQ Off · Integer 1:1 · Samsung Adapt ${if (sa.adaptSoundEnabled) "On" else "Off"}",
                icon = Icons.Rounded.Equalizer,
                accent = p.statusGreen,
                active = true
            )
            isDirectUsb && state.peqEngineActive -> SignalNode(
                stageTag = "DSP",
                title = "not-uapp 5-Band PEQ (${state.usbDacPreset.label})",
                detail = "64-bit Double Biquad · Bit-Perfect OFF · Auto Headroom",
                icon = Icons.Rounded.Equalizer,
                accent = p.accentForeground,
                active = true
            )
            else -> SignalNode(
                stageTag = "DSP",
                title = "Samsung DSP · ${sa.equalizerPresetLabel}",
                detail = "Adapt: ${if (sa.adaptSoundEnabled) sa.adaptPresetName else "Off"} · VolNorm: ${if (sa.volumeNormalizationEnabled) "On" else "Off"} · Path: ${if (sa.audioPath >= 0) sa.audioPath else "--"}",
                icon = Icons.Rounded.Equalizer,
                accent = if (isExternalPlaying) p.secondaryAccent else p.textMuted,
                active = isExternalPlaying
            )
        },
        // 4. USB DAC Hardware
        if (state.dacConnected) {
            val clockPart = if (hw.clockSourceId > 0) "Clock ID ${hw.clockSourceId}" else "UAC2"
            val ratePart = if (isDirectUsb && state.sampleRateHz > 0) {
                "Locked ${formatSampleRate(state.sampleRateHz)}/${state.bitDepth}b"
            } else {
                "Cap ${hw.supportedRatesLabel}"
            }
            SignalNode(
                stageTag = "DAC",
                title = state.dacName,
                detail = "$clockPart · $ratePart · ${state.driverOwner.badgeLabel}",
                icon = Icons.Rounded.Usb,
                accent = if (isDirectUsb) p.statusGreen else p.secondaryAccent,
                active = isDirectUsb || isExternalPlaying
            )
        } else {
            SignalNode(
                stageTag = "DAC",
                title = "Phone Internal DAC",
                detail = "No USB DAC attached · Everyday Speaker / BT",
                icon = Icons.Rounded.Usb,
                accent = p.textMuted,
                active = false
            )
        },
        // 5. Output Stage
        if (state.dacConnected) {
            val fuId = hw.featureUnitId.takeIf { it > 0 } ?: tel.featureUnitId.takeIf { it > 0 }
            val volDetail = if (isDirectUsb) {
                val fuLabel = if (fuId != null) "HW FU ID $fuId" else "Direct Gain"
                "$fuLabel · ${state.hardwareVolumePercent}% (${state.hardwareVolumeDb?.let { String.format(java.util.Locale.US, "%.1f dB", it) } ?: "Direct"})"
            } else {
                "System Volume Control · HW Gain 100% (0.0 dB)"
            }
            SignalNode(
                stageTag = "OUTPUT",
                title = "IEM / Headphones",
                detail = volDetail,
                icon = Icons.Rounded.Headphones,
                accent = if (isDirectUsb || isExternalPlaying) p.accentForeground else p.textMuted,
                active = isDirectUsb || isExternalPlaying
            )
        } else {
            SignalNode(
                stageTag = "OUTPUT",
                title = "Phone Speaker / Bluetooth",
                detail = "Profile: ${state.speakerPreset.label}",
                icon = Icons.Rounded.Speaker,
                accent = p.textMuted,
                active = false
            )
        }
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("signal_flow_graph"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        nodes.forEachIndexed { index, node ->
            SignalFlowNodeCard(
                node = node,
                compact = compact
            )
            if (index < nodes.lastIndex) {
                SignalFlowConnector(
                    color = if (node.active) node.accent.copy(alpha = 0.78f) else p.divider,
                    heightDp = if (compact) 14 else 18
                )
            }
        }

        if (!ext.notificationListenerGranted && onRequestNotificationAccess != null) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.cardSurfaceElevated.copy(alpha = 0.85f))
                    .border(1.dp, p.cardBorder, RoundedCornerShape(14.dp))
                    .testTag("btn_enable_app_detection")
                    .clickable(onClick = onRequestNotificationAccess)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = p.secondaryAccent,
                    modifier = Modifier.size(16.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Enable External App Detection (Optional)",
                        color = p.textPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Shows live app & track name (e.g. YouTube Music Morphe) in Signal Flow",
                        color = p.textSecondary,
                        fontSize = 10.sp,
                        maxLines = 2
                    )
                }
            }
        }
    }
}

@Composable
private fun SignalFlowNodeCard(
    node: SignalNode,
    compact: Boolean
) {
    val p = LocalNotUappPalette.current
    val borderColor = if (node.active) node.accent.copy(alpha = 0.5f) else p.cardBorder
    val bgColor = if (node.active) p.cardSurfaceElevated else p.cardSurfaceElevated.copy(alpha = 0.55f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (compact) 14.dp else 16.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(if (compact) 14.dp else 16.dp))
            .padding(horizontal = 12.dp, vertical = if (compact) 8.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 30.dp else 34.dp)
                .clip(CircleShape)
                .background(node.accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = node.icon,
                contentDescription = node.stageTag,
                tint = node.accent,
                modifier = Modifier.size(if (compact) 16.dp else 18.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = node.stageTag,
                    color = node.accent,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = node.title,
                    color = p.textPrimary,
                    fontSize = if (compact) 12.sp else 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = node.detail,
                color = p.textSecondary,
                fontSize = if (compact) 10.sp else 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SignalFlowConnector(
    color: Color,
    heightDp: Int
) {
    Canvas(
        modifier = Modifier
            .width(20.dp)
            .height(heightDp.dp)
    ) {
        val cx = size.width / 2f
        val arrowH = 5.dp.toPx()
        val arrowW = 4.5.dp.toPx()
        drawLine(
            color = color,
            start = Offset(cx, 0f),
            end = Offset(cx, (size.height - arrowH * 0.6f).coerceAtLeast(0f)),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
        val arrow = Path().apply {
            moveTo(cx - arrowW, size.height - arrowH)
            lineTo(cx, size.height)
            lineTo(cx + arrowW, size.height - arrowH)
            close()
        }
        drawPath(path = arrow, color = color)
    }
}

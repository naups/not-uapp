package com.notuapp.audio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notuapp.audio.DriverOwner
import com.notuapp.audio.ui.NotUappUiState
import com.notuapp.audio.ui.components.SignalFlowGraph
import com.notuapp.audio.ui.theme.LocalNotUappPalette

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
            "0 AUDIOFLINGER TRACKS · PEQ (${state.usbDacPreset.label.uppercase()})" to p.accentForeground
        state.driverOwner == DriverOwner.NOT_UAPP_DIRECT ->
            "0 AUDIOFLINGER TRACKS · DIRECT USB" to p.secondaryAccent
        state.driverOwner == DriverOwner.ANDROID_ALSA && state.externalMedia.isMusicActive ->
            "ANDROID ALSA MIXER · ${state.externalMedia.activeAppLabel?.uppercase() ?: "EXTERNAL APP"}" to p.secondaryAccent
        state.driverOwner == DriverOwner.ANDROID_ALSA ->
            "USB DAC · ANDROID ALSA STANDBY" to p.secondaryAccent
        else ->
            "USB STANDBY · NO EXCLUSIVE LOCK" to p.textMuted
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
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

            SignalFlowGraph(
                state = state,
                compact = false,
                onRequestNotificationAccess = onOpenNotificationListenerSettings
            )

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SignalMetricCard("ERRS", tel.urbErrors.toString(), Modifier.weight(1f))
                SignalMetricCard("UNDERRUNS", tel.underruns.toString(), Modifier.weight(1f))
                SignalMetricCard("24-BIT LSB", tel.nonZeroLowBits.toString(), Modifier.weight(1f))
            }

            Spacer(Modifier.height(12.dp))

            val directSessionActive = state.driverOwner == DriverOwner.NOT_UAPP_DIRECT && (tel.running || state.isPaused)
            val (proofLabel, proofColor, proofIcon) = when {
                directSessionActive && state.peqEngineActive -> Triple("MODIFIED BY PEQ", p.accentForeground, Icons.Rounded.Tune)
                directSessionActive && tel.exactMatch -> Triple("EXACT MATCH", p.statusGreen, Icons.Rounded.CheckCircle)
                directSessionActive && tel.decHash.isNotBlank() && tel.usbHash.isNotBlank() && !tel.exactMatch ->
                    Triple("HASH MISMATCH", p.dangerRed, Icons.Rounded.Warning)
                else -> Triple("AWAITING STREAM", p.textMuted, Icons.Rounded.GraphicEq)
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
                        proofIcon,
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
                if (directSessionActive && tel.decHash.isNotBlank()) {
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

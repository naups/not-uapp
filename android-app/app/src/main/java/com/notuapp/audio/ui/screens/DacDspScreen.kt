package com.notuapp.audio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notuapp.audio.AppThemeId
import com.notuapp.audio.DriverOwner
import com.notuapp.audio.ui.DspEqPreset
import com.notuapp.audio.ui.DspProfileMode
import com.notuapp.audio.ui.NotUappUiState
import com.notuapp.audio.ui.components.ExpressiveVerticalPeq
import com.notuapp.audio.ui.components.SignalFlowGraph
import com.notuapp.audio.ui.theme.LocalNotUappPalette

@Composable
fun DacDspScreen(
    state: NotUappUiState,
    onSelectDspProfile: (DspProfileMode) -> Unit,
    onSelectPreset: (DspEqPreset) -> Unit,
    onUpdatePeqBand: (Int, Float) -> Unit,
    onToggleBitPerfectOutput: (Boolean) -> Unit,
    onToggleHardwareVolume: (Boolean) -> Unit,
    onRebindSystemAudio: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit = {}
) {
    when (state.activeTheme) {
        AppThemeId.MATERIAL_3_EXPRESSIVE -> M3ExpressiveDacDsp(
            state = state,
            onSelectDspProfile = onSelectDspProfile,
            onSelectPreset = onSelectPreset,
            onUpdatePeqBand = onUpdatePeqBand,
            onRebindSystemAudio = onRebindSystemAudio,
            onOpenSettings = onOpenSettings,
            onOpenNotificationListenerSettings = onOpenNotificationListenerSettings
        )
        AppThemeId.MIDNIGHT_VIOLET_WAVE -> MidnightVioletDacDsp(
            state = state,
            onSelectDspProfile = onSelectDspProfile,
            onSelectPreset = onSelectPreset,
            onUpdatePeqBand = onUpdatePeqBand,
            onRebindSystemAudio = onRebindSystemAudio,
            onOpenSettings = onOpenSettings,
            onOpenNotificationListenerSettings = onOpenNotificationListenerSettings
        )
        AppThemeId.SAMSUNG_ONE_UI_85 -> SamsungOneUiDacDsp(
            state = state,
            onSelectDspProfile = onSelectDspProfile,
            onSelectPreset = onSelectPreset,
            onUpdatePeqBand = onUpdatePeqBand,
            onToggleBitPerfectOutput = onToggleBitPerfectOutput,
            onToggleHardwareVolume = onToggleHardwareVolume,
            onRebindSystemAudio = onRebindSystemAudio,
            onOpenNotificationListenerSettings = onOpenNotificationListenerSettings
        )
    }
}

/**
 * Shared live USB DAC hardware & Samsung DSP status card (Audit Fix #2 & #4).
 */
@Composable
private fun LiveDacHardwareStatusCard(
    state: NotUappUiState,
    modifier: Modifier = Modifier
) {
    val p = LocalNotUappPalette.current
    val hw = state.dacHardwareInfo
    val sa = state.samsungDspSnapshot
    val ownerTint = when (state.driverOwner) {
        DriverOwner.NOT_UAPP_DIRECT -> p.statusGreen
        DriverOwner.ANDROID_ALSA -> p.secondaryAccent
        DriverOwner.NONE -> p.textMuted
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(p.cardCornerRadius))
            .background(p.cardSurface)
            .border(
                width = if (p.cardBorder.alpha > 0f) 1.dp else 0.dp,
                color = p.cardBorder,
                shape = RoundedCornerShape(p.cardCornerRadius)
            )
            .padding(15.dp)
            .testTag("card_dac_hardware_status")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (state.dacConnected) p.statusGreen else p.dangerRed)
                    )
                    Text(
                        text = if (state.dacConnected) "USB DAC CONNECTED" else "NO USB DAC",
                        color = if (state.dacConnected) p.statusGreen else p.textMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = state.dacName,
                    color = p.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${hw.vidPidLabel} · ${hw.busSpeedLabel}",
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.cardSurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Usb, contentDescription = null, tint = ownerTint)
            }
        }

        Spacer(Modifier.height(10.dp))

        // Driver ownership pill
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(ownerTint.copy(alpha = 0.16f))
                .border(1.dp, ownerTint.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                .padding(horizontal = 11.dp, vertical = 4.dp)
                .testTag("dac_driver_owner_pill")
        ) {
            Text(
                text = "Driver: ${state.driverOwner.badgeLabel}",
                color = ownerTint,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(Modifier.height(12.dp))

        // Honest Sample Rate & Format/Depth boxes (never hardcoded)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.cardSurfaceElevated)
                    .padding(11.dp)
                    .testTag("dac_sample_rate_card")
            ) {
                Text("SAMPLE RATE", color = p.textMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = state.sampleRateDisplay,
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.cardSurfaceElevated)
                    .padding(11.dp)
                    .testTag("dac_format_depth_card")
            ) {
                Text("FORMAT / DEPTH", color = p.textMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = state.formatDepthDisplay,
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Detailed UAC2 & Samsung DSP telemetry line
        val clockLine = if (hw.clockSourceId > 0) {
            "Clock ID ${hw.clockSourceId} (${hw.supportedRatesLabel}) · FU ID ${hw.featureUnitId.takeIf { it > 0 } ?: "--"} (${hw.volRangeLabel})"
        } else {
            "USB Cap: ${hw.supportedRatesLabel} · Mode: ${if (state.peqEngineActive) "PEQ (${state.usbDacPreset.label})" else if (state.settings.bitPerfectOutput) "Bit-Perfect" else "Shared"}"
        }
        Text(
            text = clockLine,
            color = p.textSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = "Samsung DSP · Adapt: ${if (sa.adaptSoundEnabled) sa.adaptPresetName else "Off"} · SA EQ: ${sa.equalizerPresetLabel} · VolNorm: ${if (sa.volumeNormalizationEnabled) "On" else "Off"} · Path: ${if (sa.audioPath >= 0) sa.audioPath else "--"}",
            color = p.textMuted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * Shared 6-Preset Chips row rendered across ALL 3 themes with consistent testTags.
 */
@Composable
private fun DspPresetChipRow(
    selectedPreset: DspEqPreset,
    onSelectPreset: (DspEqPreset) -> Unit,
    includeBitPerfectBypass: Boolean = true,
    modifier: Modifier = Modifier
) {
    val p = LocalNotUappPalette.current
    val options = if (includeBitPerfectBypass) {
        DspEqPreset.entries
    } else {
        DspEqPreset.entries.filterNot { it == DspEqPreset.OFF_BIT_PERFECT }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { preset ->
            val selected = selectedPreset == preset
            val chipBg = when {
                selected && preset == DspEqPreset.OFF_BIT_PERFECT -> p.statusGreen.copy(alpha = 0.24f)
                selected -> p.primaryAccent
                else -> p.cardSurfaceElevated
            }
            val chipBorder = when {
                selected && preset == DspEqPreset.OFF_BIT_PERFECT -> p.statusGreen
                selected -> p.primaryAccent
                else -> p.cardBorder
            }
            val textColor = when {
                selected && preset == DspEqPreset.OFF_BIT_PERFECT -> p.statusGreen
                selected -> p.onPrimaryAccent
                else -> p.textSecondary
            }
            Box(
                modifier = Modifier
                    .testTag("preset_${preset.name.lowercase()}")
                    .clip(RoundedCornerShape(999.dp))
                    .background(chipBg)
                    .border(1.dp, chipBorder, RoundedCornerShape(999.dp))
                    .clickable { onSelectPreset(preset) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = preset.label,
                    color = textColor,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun PeqDisabledNote(dspProfile: DspProfileMode) {
    if (dspProfile != DspProfileMode.PHONE_SPEAKER) return
    val p = LocalNotUappPalette.current
    Spacer(Modifier.height(6.dp))
    Text(
        text = "5-band native PEQ applies to USB DAC direct playback. Use presets above for Samsung SoundAlive.",
        color = p.textMuted,
        fontSize = 10.sp
    )
}

@Composable
private fun CouplingStatusNote(state: NotUappUiState) {
    val p = LocalNotUappPalette.current
    val isUsb = state.dspProfile == DspProfileMode.USB_DAC
    val noteText = when {
        isUsb && !state.peqEngineActive ->
            "Bit-Perfect Output ON · Native PEQ bypassed (1:1 integer USB)"
        isUsb && state.peqEngineActive ->
            "Native 5-Band PEQ Active (${state.usbDacPreset.label}) · Bit-Perfect Output automatically OFF"
        else ->
            "Phone Speaker Profile (${state.speakerPreset.label}) · Separate from USB DAC Bit-Perfect"
    }
    val tint = if (isUsb && !state.peqEngineActive) p.statusGreen else p.secondaryAccent
    Text(
        text = noteText,
        color = tint,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.testTag("dsp_coupling_status_note")
    )
}

@Composable
private fun HorizontalFiveBandPeqSliders(
    bandsDb: List<Float>,
    onBandChange: (Int, Float) -> Unit,
    thumbColor: Color,
    activeTrackColor: Color,
    inactiveTrackColor: Color,
    tagPrefix: String,
    enabled: Boolean = true
) {
    val p = LocalNotUappPalette.current
    val labels = DspEqPreset.PEQ_BAND_LABELS
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        bandsDb.take(5).forEachIndexed { idx, gain ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = labels[idx],
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(50.dp)
                )
                Slider(
                    value = gain,
                    onValueChange = {
                        val snapped = ((it.coerceIn(-6f, 6f) * 2f).let { v -> kotlin.math.round(v) }) / 2f
                        if (snapped != gain) onBandChange(idx, snapped)
                    },
                    enabled = enabled,
                    valueRange = -6f..6f,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${tagPrefix}_peq_band_$idx"),
                    colors = SliderDefaults.colors(
                        thumbColor = thumbColor,
                        activeTrackColor = activeTrackColor,
                        inactiveTrackColor = inactiveTrackColor
                    )
                )
                Text(
                    text = if (gain >= 0f) "+${"%.1f".format(gain)}" else "%.1f".format(gain),
                    color = p.textPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(42.dp)
                )
            }
        }
    }
}

@Composable
private fun LiveSignalFlowCard(
    state: NotUappUiState,
    onOpenNotificationListenerSettings: () -> Unit
) {
    val p = LocalNotUappPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(p.cardCornerRadius))
            .background(p.cardSurface)
            .border(
                width = if (p.cardBorder.alpha > 0f) 1.dp else 0.dp,
                color = p.cardBorder,
                shape = RoundedCornerShape(p.cardCornerRadius)
            )
            .padding(15.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Live Audio Signal Flow", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(
                text = if (state.driverOwner == DriverOwner.NOT_UAPP_DIRECT) "DIRECT" else "SYSTEM",
                color = if (state.driverOwner == DriverOwner.NOT_UAPP_DIRECT) p.statusGreen else p.secondaryAccent,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(10.dp))
        SignalFlowGraph(
            state = state,
            compact = true,
            onRequestNotificationAccess = onOpenNotificationListenerSettings
        )
    }
}

@Composable
private fun M3ExpressiveDacDsp(
    state: NotUappUiState,
    onSelectDspProfile: (DspProfileMode) -> Unit,
    onSelectPreset: (DspEqPreset) -> Unit,
    onUpdatePeqBand: (Int, Float) -> Unit,
    onRebindSystemAudio: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit
) {
    val p = LocalNotUappPalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(p.canvasTop, p.canvasBottom)))
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp)
            .testTag("screen_dac_dsp_m3e")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = p.secondaryAccent)
                Text("not-uapp", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = p.textPrimary)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("DAC & DSP", color = p.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(p.cardSurface)
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    text = when {
                        state.driverOwner == DriverOwner.NOT_UAPP_DIRECT && state.peqEngineActive -> "PEQ ACTIVE"
                        state.driverOwner == DriverOwner.NOT_UAPP_DIRECT && state.bitPerfectActive -> "BIT-PERFECT"
                        state.driverOwner == DriverOwner.NOT_UAPP_DIRECT -> "DIRECT ENGINE"
                        state.driverOwner == DriverOwner.ANDROID_ALSA -> "ALSA SHARED"
                        else -> "STANDBY"
                    },
                    color = if (state.driverOwner == DriverOwner.NOT_UAPP_DIRECT && state.bitPerfectActive) p.statusGreen else p.secondaryAccent,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        LiveDacHardwareStatusCard(state = state)

        Spacer(Modifier.height(14.dp))

        // Dual-Profile DSP + 6 Presets + Draggable Vertical 5-Band PEQ
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(p.cardSurface)
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Dual-Profile DSP & PEQ", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text("Drag or tap bars", color = p.textMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF071329))
                    .padding(4.dp)
            ) {
                DspProfileMode.entries.forEach { mode ->
                    val active = state.dspProfile == mode
                    val savedLabel = if (mode == DspProfileMode.USB_DAC) state.usbDacPreset.label else state.speakerPreset.label
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dsp_profile_${mode.name.lowercase()}")
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) p.secondaryAccent else Color.Transparent)
                            .clickable { onSelectDspProfile(mode) }
                            .padding(vertical = 7.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = mode.label,
                            color = if (active) p.onSecondaryAccent else p.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = savedLabel,
                            color = if (active) p.onSecondaryAccent.copy(alpha = 0.8f) else p.textMuted,
                            fontSize = 9.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            DspPresetChipRow(
                selectedPreset = state.dspPreset,
                onSelectPreset = onSelectPreset,
                includeBitPerfectBypass = state.dspProfile == DspProfileMode.USB_DAC
            )
            Spacer(Modifier.height(14.dp))
            ExpressiveVerticalPeq(
                bandsDb = state.peqBandsDb,
                onBandChange = onUpdatePeqBand,
                pinkAccent = p.primaryAccent,
                blueAccent = p.secondaryAccent,
                trackColor = Color(0xFF071329),
                textColor = p.textPrimary,
                enabled = state.dspProfile == DspProfileMode.USB_DAC
            )
            PeqDisabledNote(state.dspProfile)
            Spacer(Modifier.height(10.dp))
            CouplingStatusNote(state = state)
        }

        Spacer(Modifier.height(14.dp))
        LiveSignalFlowCard(state = state, onOpenNotificationListenerSettings = onOpenNotificationListenerSettings)

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(p.primaryAccent)
                .testTag("btn_rebind_system_audio")
                .clickable(onClick = onRebindSystemAudio)
                .padding(vertical = 15.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = p.onPrimaryAccent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Rebind to System Audio", color = p.onPrimaryAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun MidnightVioletDacDsp(
    state: NotUappUiState,
    onSelectDspProfile: (DspProfileMode) -> Unit,
    onSelectPreset: (DspEqPreset) -> Unit,
    onUpdatePeqBand: (Int, Float) -> Unit,
    onRebindSystemAudio: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit
) {
    val p = LocalNotUappPalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(p.canvasTop, p.canvasBottom)))
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp)
            .testTag("screen_dac_dsp_violet")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("DAC & DSP", color = p.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = p.textSecondary)
            }
        }

        Spacer(Modifier.height(8.dp))
        LiveDacHardwareStatusCard(state = state)

        Spacer(Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(p.cardSurface.copy(alpha = 0.84f))
                .border(1.dp, p.cardBorder, RoundedCornerShape(22.dp))
                .padding(15.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Dual-Profile DSP & PEQ", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text("5-Band Biquad", color = p.textMuted, fontSize = 11.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                DspProfileMode.entries.forEach { mode ->
                    val active = state.dspProfile == mode
                    val savedLabel = if (mode == DspProfileMode.USB_DAC) state.usbDacPreset.label else state.speakerPreset.label
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dsp_profile_${mode.name.lowercase()}")
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (active) p.primaryAccent.copy(alpha = 0.45f) else p.cardSurfaceElevated.copy(alpha = 0.5f))
                            .border(
                                width = if (active) 1.5.dp else 1.dp,
                                color = if (active) p.secondaryAccent else p.cardBorder,
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable { onSelectDspProfile(mode) }
                            .padding(11.dp)
                    ) {
                        Text(mode.label, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Preset: $savedLabel",
                            color = p.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            DspPresetChipRow(
                selectedPreset = state.dspPreset,
                onSelectPreset = onSelectPreset,
                includeBitPerfectBypass = state.dspProfile == DspProfileMode.USB_DAC
            )
            Spacer(Modifier.height(10.dp))
            HorizontalFiveBandPeqSliders(
                bandsDb = state.peqBandsDb,
                onBandChange = onUpdatePeqBand,
                thumbColor = Color.White,
                activeTrackColor = p.primaryAccent,
                inactiveTrackColor = p.cardSurfaceElevated,
                tagPrefix = "violet",
                enabled = state.dspProfile == DspProfileMode.USB_DAC
            )
            PeqDisabledNote(state.dspProfile)
            Spacer(Modifier.height(6.dp))
            CouplingStatusNote(state = state)
        }

        Spacer(Modifier.height(14.dp))
        LiveSignalFlowCard(state = state, onOpenNotificationListenerSettings = onOpenNotificationListenerSettings)

        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(p.primaryAccent)
                .testTag("btn_rebind_system_audio")
                .clickable(onClick = onRebindSystemAudio)
                .padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Rebind to System Audio", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SamsungOneUiDacDsp(
    state: NotUappUiState,
    onSelectDspProfile: (DspProfileMode) -> Unit,
    onSelectPreset: (DspEqPreset) -> Unit,
    onUpdatePeqBand: (Int, Float) -> Unit,
    onToggleBitPerfectOutput: (Boolean) -> Unit,
    onToggleHardwareVolume: (Boolean) -> Unit,
    onRebindSystemAudio: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit
) {
    val p = LocalNotUappPalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp)
            .testTag("screen_dac_dsp_oneui")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = p.textSecondary, modifier = Modifier.size(18.dp))
            Text("not-uapp", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Icon(Icons.Rounded.Usb, contentDescription = null, tint = p.primaryAccent, modifier = Modifier.size(18.dp))
        }

        Spacer(Modifier.height(12.dp))
        Text("DAC & DSP", color = p.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))

        LiveDacHardwareStatusCard(state = state)

        Spacer(Modifier.height(14.dp))
        Text("USB Audio Engine", color = p.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp, bottom = 6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(p.cardSurface)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Bit-Perfect USB Output", color = p.textPrimary, fontSize = 15.sp)
                    Text(
                        text = if (state.settings.bitPerfectOutput) "PEQ Off · 1:1 Direct" else "Paused · PEQ (${state.usbDacPreset.label})",
                        color = if (state.settings.bitPerfectOutput) p.statusGreen else p.primaryAccent,
                        fontSize = 12.sp
                    )
                }
                Switch(
                    checked = state.settings.bitPerfectOutput,
                    onCheckedChange = onToggleBitPerfectOutput,
                    modifier = Modifier.testTag("switch_bit_perfect_oneui"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = p.primaryAccent,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = Color(0xFF45454D)
                    )
                )
            }
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Hardware Volume Control", color = p.textPrimary, fontSize = 15.sp)
                Switch(
                    checked = state.settings.hardwareVolumeControl,
                    onCheckedChange = onToggleHardwareVolume,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = p.primaryAccent,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = Color(0xFF45454D)
                    )
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Text("Dual-Profile DSP & 5-Band PEQ", color = p.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp, bottom = 6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(p.cardSurface)
        ) {
            DspProfileMode.entries.forEachIndexed { idx, mode ->
                if (idx > 0) HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
                val selected = state.dspProfile == mode
                val savedLabel = if (mode == DspProfileMode.USB_DAC) state.usbDacPreset.label else state.speakerPreset.label
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dsp_profile_${mode.name.lowercase()}")
                        .clickable { onSelectDspProfile(mode) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(mode.label, color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = if (mode == DspProfileMode.USB_DAC) {
                                "Preset: $savedLabel · Samsung Adapt Off"
                            } else {
                                "Preset: $savedLabel · Everyday Speaker"
                            },
                            color = if (selected) p.primaryAccent else p.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                    RadioButton(
                        selected = selected,
                        onClick = { onSelectDspProfile(mode) },
                        colors = RadioButtonDefaults.colors(selectedColor = p.primaryAccent, unselectedColor = p.textMuted)
                    )
                }
            }
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                DspPresetChipRow(
                    selectedPreset = state.dspPreset,
                    onSelectPreset = onSelectPreset,
                    includeBitPerfectBypass = state.dspProfile == DspProfileMode.USB_DAC
                )
                Spacer(Modifier.height(10.dp))
                HorizontalFiveBandPeqSliders(
                    bandsDb = state.peqBandsDb,
                    onBandChange = onUpdatePeqBand,
                    thumbColor = Color.White,
                    activeTrackColor = p.primaryAccent,
                    inactiveTrackColor = Color(0xFF2B2B32),
                    tagPrefix = "oneui",
                    enabled = state.dspProfile == DspProfileMode.USB_DAC
                )
                PeqDisabledNote(state.dspProfile)
                Spacer(Modifier.height(4.dp))
                CouplingStatusNote(state = state)
            }
        }

        Spacer(Modifier.height(14.dp))
        LiveSignalFlowCard(state = state, onOpenNotificationListenerSettings = onOpenNotificationListenerSettings)

        Spacer(Modifier.height(16.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(p.cardSurfaceElevated)
                .testTag("btn_rebind_system_audio")
                .clickable(onClick = onRebindSystemAudio)
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("Rebind to System Audio", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(16.dp))
    }
}

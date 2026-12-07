package com.notuapp.audio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notuapp.audio.AppThemeId
import com.notuapp.audio.ui.DspEqPreset
import com.notuapp.audio.ui.DspProfileMode
import com.notuapp.audio.ui.NotUappUiState
import com.notuapp.audio.ui.components.ExpressiveVerticalPeq
import com.notuapp.audio.ui.formatSampleRate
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
    onOpenSettings: () -> Unit
) {
    when (state.activeTheme) {
        AppThemeId.MATERIAL_3_EXPRESSIVE -> M3ExpressiveDacDsp(
            state = state,
            onSelectDspProfile = onSelectDspProfile,
            onUpdatePeqBand = onUpdatePeqBand,
            onRebindSystemAudio = onRebindSystemAudio,
            onOpenSettings = onOpenSettings
        )
        AppThemeId.MIDNIGHT_VIOLET_WAVE -> MidnightVioletDacDsp(
            state = state,
            onSelectDspProfile = onSelectDspProfile,
            onSelectPreset = onSelectPreset,
            onUpdatePeqBand = onUpdatePeqBand,
            onRebindSystemAudio = onRebindSystemAudio,
            onOpenSettings = onOpenSettings
        )
        AppThemeId.SAMSUNG_ONE_UI_85 -> SamsungOneUiDacDsp(
            state = state,
            onSelectDspProfile = onSelectDspProfile,
            onToggleBitPerfectOutput = onToggleBitPerfectOutput,
            onToggleHardwareVolume = onToggleHardwareVolume,
            onRebindSystemAudio = onRebindSystemAudio
        )
    }
}

@Composable
private fun M3ExpressiveDacDsp(
    state: NotUappUiState,
    onSelectDspProfile: (DspProfileMode) -> Unit,
    onUpdatePeqBand: (Int, Float) -> Unit,
    onRebindSystemAudio: () -> Unit,
    onOpenSettings: () -> Unit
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
                Text("DIRECT MODE", color = p.secondaryAccent, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(Modifier.height(16.dp))

        // USB DAC Expressive Status Card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(p.cardSurface)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(p.primaryAccent)
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    ) {
                        Text("USB DAC", color = p.onPrimaryAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = "${formatSampleRate(state.sampleRateHz)} / ${state.bitDepth}-bit Direct USB",
                        color = p.textSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (state.bitPerfectActive) "Bit-Perfect Active" else if (state.dacConnected) "USB DAC Ready" else "Waiting for USB DAC",
                    color = p.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(state.dacName, color = p.textSecondary, fontSize = 13.sp)
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(p.cardSurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Usb, contentDescription = null, tint = p.secondaryAccent)
            }
        }

        Spacer(Modifier.height(16.dp))

        // Samsung Dual-Profile DSP Card with chunky vertical PEQ bars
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
                Text("Samsung Dual-Profile DSP", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text("5-Band PEQ", color = p.textMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF071329))
                    .padding(4.dp)
            ) {
                DspProfileMode.entries.forEach { mode ->
                    val active = state.dspProfile == mode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dsp_profile_${mode.name.lowercase()}")
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) p.secondaryAccent else Color.Transparent)
                            .clickable { onSelectDspProfile(mode) }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = mode.label,
                            color = if (active) p.onSecondaryAccent else p.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            ExpressiveVerticalPeq(
                bandsDb = state.peqBandsDb,
                onBandChange = onUpdatePeqBand,
                pinkAccent = p.primaryAccent,
                blueAccent = p.secondaryAccent,
                trackColor = Color(0xFF071329),
                textColor = p.textPrimary
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Adapt Sound: ${if (state.samsungDspSnapshot.adaptSoundEnabled) state.samsungDspSnapshot.adaptPresetName else "Off (USB Clean)"} · VolNorm: ${if (state.samsungDspSnapshot.volumeNormalizationEnabled) "On" else "Off"}",
                color = p.textMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        Spacer(Modifier.height(18.dp))

        // Pastel pink pill CTA matching Stitch v2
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
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun MidnightVioletDacDsp(
    state: NotUappUiState,
    onSelectDspProfile: (DspProfileMode) -> Unit,
    onSelectPreset: (DspEqPreset) -> Unit,
    onUpdatePeqBand: (Int, Float) -> Unit,
    onRebindSystemAudio: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val p = LocalNotUappPalette.current
    val bandLabels = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")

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

        Spacer(Modifier.height(10.dp))

        // Frosted USB Audio Driver Card — calm muted slate-violet (#524B7A), NO neon purple!
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(p.cardSurface.copy(alpha = 0.78f))
                .border(1.dp, p.cardBorder, RoundedCornerShape(22.dp))
                .padding(15.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("USB AUDIO DRIVER", color = p.textMuted, fontSize = 10.sp, letterSpacing = 1.sp)
                    Text(state.dacName, color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(p.primaryAccent)
                        .padding(horizontal = 11.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = if (state.bitPerfectActive) "• Bit-Perfect Active" else "• USB Standby",
                        color = p.onPrimaryAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.cardSurfaceElevated.copy(alpha = 0.75f))
                        .padding(12.dp)
                ) {
                    Text("SAMPLE RATE", color = p.textMuted, fontSize = 10.sp)
                    Text(formatSampleRate(state.sampleRateHz), color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.cardSurfaceElevated.copy(alpha = 0.75f))
                        .padding(12.dp)
                ) {
                    Text("FORMAT / DEPTH", color = p.textMuted, fontSize = 10.sp)
                    Text("${state.bitDepth}-bit PCM", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Samsung Dual-Profile DSP Frosted Card with tight balanced spacing (Stitch v2 muted variant)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(p.cardSurface.copy(alpha = 0.78f))
                .border(1.dp, p.cardBorder, RoundedCornerShape(22.dp))
                .padding(15.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Samsung Dual-Profile DSP", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text("5-Band PEQ", color = p.textMuted, fontSize = 11.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                DspProfileMode.entries.forEach { mode ->
                    val active = state.dspProfile == mode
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
                            .padding(12.dp)
                    ) {
                        Text(mode.label, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (mode == DspProfileMode.USB_DAC) state.dacName else "Everyday Speaker",
                            color = p.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DspEqPreset.entries.forEach { preset ->
                    val selected = state.dspPreset == preset
                    Box(
                        modifier = Modifier
                            .testTag("preset_${preset.name.lowercase()}")
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (selected) p.primaryAccent else p.cardSurfaceElevated)
                            .clickable { onSelectPreset(preset) }
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(preset.label, color = if (selected) Color.White else p.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            state.peqBandsDb.take(5).forEachIndexed { idx, gain ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(bandLabels[idx], color = p.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(52.dp))
                    Slider(
                        value = gain,
                        onValueChange = { onUpdatePeqBand(idx, it) },
                        valueRange = -6f..6f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = p.primaryAccent,
                            inactiveTrackColor = p.cardSurfaceElevated
                        )
                    )
                    Text(
                        text = if (gain >= 0f) "+${"%.0f".format(gain)} dB" else "${"%.0f".format(gain)} dB",
                        color = p.textPrimary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.width(42.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Calm muted dusky slate-violet Rebind pill (ZERO neon glow!)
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
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun SamsungOneUiDacDsp(
    state: NotUappUiState,
    onSelectDspProfile: (DspProfileMode) -> Unit,
    onToggleBitPerfectOutput: (Boolean) -> Unit,
    onToggleHardwareVolume: (Boolean) -> Unit,
    onRebindSystemAudio: () -> Unit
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

        Text("USB Audio", color = p.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp, bottom = 6.dp))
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
                Text("Bit-Perfect USB Exclusive Mode", color = p.textPrimary, fontSize = 15.sp)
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
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text("Active Output Device", color = p.textPrimary, fontSize = 15.sp)
                Text(
                    text = "${state.dacName} · ${formatSampleRate(state.sampleRateHz)}/${state.bitDepth}-bit",
                    color = p.primaryAccent,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("Samsung Dual-Profile DSP", color = p.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp, bottom = 6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(p.cardSurface)
        ) {
            DspProfileMode.entries.forEachIndexed { idx, mode ->
                if (idx > 0) HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
                val selected = state.dspProfile == mode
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
                                "Direct Path · Adapt Sound Off · Flat EQ"
                            } else {
                                "Dolby Atmos · Adapt Sound Everyday"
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
        }

        Spacer(Modifier.height(22.dp))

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
        Spacer(Modifier.height(20.dp))
    }
}

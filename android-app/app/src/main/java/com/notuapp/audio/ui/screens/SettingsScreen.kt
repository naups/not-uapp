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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Warning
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
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notuapp.audio.AppThemeId
import com.notuapp.audio.BuildConfig
import com.notuapp.audio.ui.NotUappUiState
import com.notuapp.audio.ui.components.ThemePreviewThumbnail
import com.notuapp.audio.ui.theme.LocalNotUappPalette
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: NotUappUiState,
    onSelectTheme: (AppThemeId) -> Unit,
    onToggleAutoUsbClean: (Boolean) -> Unit,
    onToggleAutoRestore: (Boolean) -> Unit,
    onTogglePreferOpus: (Boolean) -> Unit,
    onToggleGapless: (Boolean) -> Unit,
    onToggleHwVolume: (Boolean) -> Unit,
    onToggleBitPerfect: (Boolean) -> Unit,
    onToggleFullscreenImmersive: (Boolean) -> Unit,
    onToggleAutoReleaseFocus: (Boolean) -> Unit,
    onToggleAutoReleasePause: (Boolean) -> Unit,
    onOpenNotificationListenerSettings: () -> Unit,
    onStartupVolumeCapChange: (Int) -> Unit,
    onToggleAdvancedDebug: () -> Unit,
    onRunProbe: (String) -> Unit,
    onClearLogs: () -> Unit
) {
    val p = LocalNotUappPalette.current
    val context = LocalContext.current
    val versionDisplay = if (BuildConfig.VERSION_NAME.contains(BuildConfig.RELEASE_CODENAME, ignoreCase = true)) {
        "v${BuildConfig.VERSION_NAME}"
    } else {
        "v${BuildConfig.VERSION_NAME}-${BuildConfig.RELEASE_CODENAME}"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(p.canvasTop, p.canvasBottom)))
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp)
            .testTag("screen_settings")
    ) {
        // Header tailored per theme
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Settings", color = p.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                if (state.activeTheme == AppThemeId.MATERIAL_3_EXPRESSIVE) {
                    Text("Bit-perfect audio & expressive interface", color = p.textSecondary, fontSize = 12.sp)
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(p.cardSurface)
                    .border(
                        width = if (p.cardBorder.alpha > 0f) 1.dp else 0.dp,
                        color = p.cardBorder,
                        shape = RoundedCornerShape(999.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (state.dacConnected) "USB DAC Ready" else versionDisplay,
                    color = p.secondaryAccent,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // === VISUAL 3-THEME SWITCHER ===
        if (state.activeTheme == AppThemeId.SAMSUNG_ONE_UI_85) {
            Text("App Theme", color = p.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp, bottom = 6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(p.cardSurface)
            ) {
                AppThemeId.entries.forEachIndexed { idx, theme ->
                    if (idx > 0) HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
                    val selected = state.activeTheme == theme
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("theme_option_${theme.storageKey}")
                            .clickable { onSelectTheme(theme) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ThemePreviewThumbnail(themeId = theme, modifier = Modifier.size(width = 40.dp, height = 46.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(theme.displayName, color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (selected) "Active" else theme.subtitle,
                                color = if (selected) p.primaryAccent else p.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                        RadioButton(
                            selected = selected,
                            onClick = { onSelectTheme(theme) },
                            colors = RadioButtonDefaults.colors(selectedColor = p.primaryAccent, unselectedColor = p.textMuted)
                        )
                    }
                }
            }
        } else {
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
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Palette, contentDescription = null, tint = p.secondaryAccent, modifier = Modifier.size(18.dp))
                        Text("App Theme", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    Text("3 Styles", color = p.textMuted, fontSize = 11.sp)
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AppThemeId.entries.forEach { theme ->
                        val selected = state.activeTheme == theme
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .testTag("theme_option_${theme.storageKey}")
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (selected) p.cardSurfaceElevated else p.canvasBottom.copy(alpha = 0.55f))
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) p.secondaryAccent else p.cardBorder,
                                    shape = RoundedCornerShape(18.dp)
                                )
                                .clickable { onSelectTheme(theme) }
                                .padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            ThemePreviewThumbnail(
                                themeId = theme,
                                modifier = Modifier.fillMaxWidth().height(64.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = theme.displayName,
                                color = p.textPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                lineHeight = 14.sp
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (selected) "Active" else "Tap to apply",
                                color = if (selected) p.secondaryAccent else p.textMuted,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // === AUDIO ENGINE & SAFETY ===
        Text("Audio Engine & Safety", color = p.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp, bottom = 6.dp))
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
        ) {
            SettingsToggleRow(
                title = "Bit-Perfect USB Output",
                subtitle = if (state.settings.bitPerfectOutput) {
                    "Bypass AudioFlinger & PEQ (1:1 integer)"
                } else {
                    "Paused — Native PEQ (${state.usbDacPreset.label}) active"
                },
                checked = state.settings.bitPerfectOutput,
                onCheckedChange = onToggleBitPerfect,
                tag = "toggle_bit_perfect"
            )
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            SettingsToggleRow(
                title = "Hardware Volume Control",
                subtitle = "Direct UAC2 Feature Unit gain",
                checked = state.settings.hardwareVolumeControl,
                onCheckedChange = onToggleHwVolume,
                tag = "toggle_hw_volume"
            )
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            SettingsToggleRow(
                title = "Auto-Release DAC for Other Apps",
                subtitle = "Release USB & restore 100% HW gain on audio focus loss",
                checked = state.settings.autoReleaseDacOnFocusLoss,
                onCheckedChange = onToggleAutoReleaseFocus,
                tag = "toggle_auto_release_focus"
            )
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            SettingsToggleRow(
                title = "Auto-Release DAC When Paused",
                subtitle = "Proactively rebind to Android ALSA when paused/backgrounded",
                checked = state.settings.autoReleaseOnPause,
                onCheckedChange = onToggleAutoReleasePause,
                tag = "toggle_auto_release_pause"
            )
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            SettingsToggleRow(
                title = "Fullscreen Immersive Mode",
                subtitle = "Hide 3-button navigation bar (swipe edge to reveal)",
                checked = state.settings.fullscreenImmersiveMode,
                onCheckedChange = onToggleFullscreenImmersive,
                tag = "toggle_immersive_mode"
            )
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("row_notification_access")
                    .clickable(onClick = onOpenNotificationListenerSettings)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = if (state.externalMedia.notificationListenerGranted) p.statusGreen else p.secondaryAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("External App Detection", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (state.externalMedia.notificationListenerGranted) {
                            "Granted — live external app & song shown in Signal Flow"
                        } else {
                            "Optional — tap for Notification Access (on Android 13–16 sideload, tap App Info ⋮ → Allow restricted settings first)"
                        },
                        color = p.textSecondary,
                        fontSize = 11.sp
                    )
                }
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.textMuted)
            }
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            SettingsToggleRow(
                title = "Auto USB DSP-Clean on Attach",
                subtitle = "Disable Samsung Adapt Sound & EQ on DAC plug",
                checked = state.settings.autoUsbDspClean,
                onCheckedChange = onToggleAutoUsbClean,
                tag = "toggle_auto_dsp_clean"
            )
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            SettingsToggleRow(
                title = "Auto Restore Speaker on Detach",
                subtitle = "Restore everyday Samsung SoundAlive profile",
                checked = state.settings.autoRestoreEveryday,
                onCheckedChange = onToggleAutoRestore,
                tag = "toggle_auto_restore"
            )
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            SettingsToggleRow(
                title = "Prefer YouTube Opus 48 kHz",
                subtitle = "Prioritize itag 251 over AAC itag 140",
                checked = state.settings.preferOpus48k,
                onCheckedChange = onTogglePreferOpus,
                tag = "toggle_prefer_opus"
            )
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            SettingsToggleRow(
                title = "Gapless Playback",
                subtitle = "Seamless transitions between queued tracks",
                checked = state.settings.gaplessPlayback,
                onCheckedChange = onToggleGapless,
                tag = "toggle_gapless"
            )
            HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Startup Volume Safety Cap", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("${state.settings.startupVolumeCap}%", color = p.secondaryAccent, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
                Slider(
                    value = state.settings.startupVolumeCap.toFloat(),
                    onValueChange = { onStartupVolumeCapChange(it.roundToInt()) },
                    valueRange = 5f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = p.primaryAccent,
                        activeTrackColor = p.primaryAccent,
                        inactiveTrackColor = p.cardSurfaceElevated
                    )
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // === COLLAPSIBLE ADVANCED USB DEBUG DRAWER (G1, G3, G4, G5 + Logs) ===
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
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("btn_toggle_advanced_debug")
                    .clickable(onClick = onToggleAdvancedDebug)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Terminal, contentDescription = null, tint = p.secondaryAccent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Advanced USB Debug", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Hardware probes G1–G5 & isochronous logs", color = p.textSecondary, fontSize = 12.sp)
                }
                Icon(
                    imageVector = if (state.advancedDebugExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Expand USB Debug",
                    tint = p.textSecondary
                )
            }

            if (state.advancedDebugExpanded) {
                HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp)
                        .testTag("panel_advanced_debug"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        DebugProbeButton("G1 • DSP Test", "probe_g1", Modifier.weight(1f)) { onRunProbe("g1") }
                        DebugProbeButton("G3 • UAC2 Dump", "probe_g3", Modifier.weight(1f)) { onRunProbe("g3") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        DebugProbeButton("G4 • 44.1k Sine", "probe_g4", Modifier.weight(1f), danger = true) { onRunProbe("g4") }
                        DebugProbeButton("G5 • Rebind", "probe_g5", Modifier.weight(1f)) { onRunProbe("g5") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = p.dangerRed, modifier = Modifier.size(14.dp))
                        Text("G4 plays a 3s 1 kHz test tone — remove IEMs first.", color = p.dangerRed, fontSize = 11.sp)
                    }

                    // Monospace log console
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF07090F))
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Diagnostic Console", color = p.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            Row {
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("not-uapp logs", state.debugLogs.joinToString("\n")))
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy Log", tint = p.textSecondary, modifier = Modifier.size(15.dp))
                                }
                                Text(
                                    text = "Clear",
                                    color = p.textMuted,
                                    fontSize = 11.sp,
                                    modifier = Modifier.clickable(onClick = onClearLogs).padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (state.debugLogs.isEmpty()) "No diagnostic events yet." else state.debugLogs.takeLast(16).joinToString("\n"),
                            color = Color(0xFFD5E1F2),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 14.sp,
                            modifier = Modifier.testTag("debug_log_console")
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Version Footer Badge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(p.cardCornerRadius))
                .background(p.cardSurface)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Verified, contentDescription = null, tint = p.secondaryAccent, modifier = Modifier.size(18.dp))
                Text("not-uapp Direct USB", color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
            Text(
                text = versionDisplay,
                color = p.textSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("app_version_label")
            )
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    val p = LocalNotUappPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = p.textSecondary, fontSize = 12.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = p.primaryAccent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = p.cardSurfaceElevated
            )
        )
    }
}

@Composable
private fun DebugProbeButton(
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val p = LocalNotUappPalette.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (danger) p.dangerRed.copy(alpha = 0.16f) else p.cardSurfaceElevated)
            .border(
                width = 1.dp,
                color = if (danger) p.dangerRed.copy(alpha = 0.5f) else p.cardBorder,
                shape = RoundedCornerShape(14.dp)
            )
            .testTag(tag)
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (danger) p.dangerRed else p.textPrimary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold
        )
    }
}

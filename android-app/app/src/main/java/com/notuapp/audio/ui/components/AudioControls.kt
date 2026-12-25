package com.notuapp.audio.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notuapp.audio.AppThemeId
import com.notuapp.audio.ui.AppTab
import com.notuapp.audio.ui.theme.LocalNotUappPalette
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Theme 1 (Material 3 Expressive): Squiggly sine-wave progress scrubber matching Stitch v2.
 */
private fun Modifier.horizontalScrub(
    onDragStartFrac: (Float) -> Unit,
    onDragFrac: (Float) -> Unit,
    onDragFinish: () -> Unit,
    onDragAbort: () -> Unit,
    onTapFrac: (Float) -> Unit
): Modifier = this
    .pointerInput(Unit) {
        detectTapGestures { pos ->
            if (size.width > 0) onTapFrac((pos.x / size.width).coerceIn(0f, 1f))
        }
    }
    .pointerInput(Unit) {
        detectHorizontalDragGestures(
            onDragStart = { offset ->
                if (size.width > 0) onDragStartFrac((offset.x / size.width).coerceIn(0f, 1f))
            },
            onDragCancel = onDragAbort,
            onDragEnd = onDragFinish,
            onHorizontalDrag = { change, _ ->
                change.consume()
                if (size.width > 0) onDragFrac((change.position.x / size.width).coerceIn(0f, 1f))
            }
        )
    }

@Composable
fun WavyProgressScrubber(
    progress: Float,
    onSeek: (Float) -> Unit,
    activeColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    val currentOnSeek by rememberUpdatedState(onSeek)
    var isDragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(progress.coerceIn(0f, 1f)) }
    val clamped = if (isDragging) dragProgress else progress.coerceIn(0f, 1f)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .testTag("scrubber_wavy")
            .semantics {
                contentDescription = "Wavy progress scrubber"
                stateDescription = "${(clamped * 100).roundToInt()}%"
            }
            .horizontalScrub(
                onDragStartFrac = { isDragging = true; dragProgress = it },
                onDragFrac = { dragProgress = it },
                onDragFinish = { currentOnSeek(dragProgress); isDragging = false },
                onDragAbort = { isDragging = false },
                onTapFrac = { currentOnSeek(it) }
            )
    ) {
        if (size.width <= 0f) return@Canvas
        val midY = size.height / 2f
        val pad = 7.dp.toPx().coerceAtMost(size.width / 2f)
        val thumbX = pad + (size.width - pad * 2f).coerceAtLeast(0f) * clamped

        drawLine(
            color = trackColor,
            start = Offset(thumbX, midY),
            end = Offset(size.width - pad, midY),
            strokeWidth = 4.dp.toPx(),
            cap = StrokeCap.Round
        )

        if (clamped > 0f && thumbX > pad) {
            val wavePath = Path()
            val amp = 4.5.dp.toPx()
            val waveLen = 22.dp.toPx()
            val step = 2.dp.toPx()
            var x = pad
            var started = false
            while (x <= thumbX) {
                val y = midY + sin(((x - pad) / waveLen) * 2.0 * PI).toFloat() * amp
                if (!started) {
                    wavePath.moveTo(x, y)
                    started = true
                } else {
                    wavePath.lineTo(x, y)
                }
                x += step
            }
            if (started) {
                drawPath(
                    path = wavePath,
                    color = activeColor,
                    style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        drawCircle(
            color = activeColor,
            radius = 7.dp.toPx(),
            center = Offset(thumbX, midY)
        )
    }
}

/**
 * Theme 2 (Midnight Violet Wave): Vertical-bar audio waveform scrubber matching user's reference.
 */
@Composable
fun WaveformProgressScrubber(
    progress: Float,
    onSeek: (Float) -> Unit,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier
) {
    val currentOnSeek by rememberUpdatedState(onSeek)
    var isDragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(progress.coerceIn(0f, 1f)) }
    val clamped = if (isDragging) dragProgress else progress.coerceIn(0f, 1f)
    val amplitudes = WAVEFORM_PATTERN
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .testTag("scrubber_waveform")
            .semantics {
                contentDescription = "Waveform progress scrubber"
                stateDescription = "${(clamped * 100).roundToInt()}%"
            }
            .horizontalScrub(
                onDragStartFrac = { isDragging = true; dragProgress = it },
                onDragFrac = { dragProgress = it },
                onDragFinish = { currentOnSeek(dragProgress); isDragging = false },
                onDragAbort = { isDragging = false },
                onTapFrac = { currentOnSeek(it) }
            )
    ) {
        if (size.width <= 0f) return@Canvas
        val count = amplitudes.size
        val slotW = size.width / count
        val barW = (slotW * 0.48f).coerceAtLeast(2.dp.toPx())
        val midY = size.height / 2f
        val activeCount = (clamped * count).roundToInt()
        for (i in 0 until count) {
            val barH = (size.height * amplitudes[i]).coerceAtLeast(4.dp.toPx())
            val x = i * slotW + (slotW - barW) / 2f
            drawRoundRect(
                color = if (i < activeCount) activeColor else inactiveColor,
                topLeft = Offset(x, midY - barH / 2f),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

private val WAVEFORM_PATTERN = floatArrayOf(
    0.22f, 0.35f, 0.58f, 0.42f, 0.78f, 0.95f, 0.65f, 0.48f, 0.85f, 0.60f,
    0.34f, 0.52f, 0.88f, 0.72f, 0.45f, 0.30f, 0.62f, 0.90f, 0.76f, 0.50f,
    0.38f, 0.66f, 0.54f, 0.28f, 0.44f, 0.75f, 0.92f, 0.68f, 0.40f, 0.56f,
    0.82f, 0.61f, 0.36f, 0.49f, 0.73f, 0.86f, 0.52f, 0.33f, 0.59f, 0.42f,
    0.26f, 0.38f
)

/**
 * Theme 3 (Samsung One UI 8.5): 10-step dotted hardware volume slider matching Stitch v2.
 */
@Composable
fun OneUiSteppedVolumeSlider(
    percent: Int,
    onVolumeChange: (Int) -> Unit,
    accentColor: Color,
    trackColor: Color,
    thumbInnerColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val clamped = percent.coerceIn(0, 100)
    val frac = clamped / 100f
    val currentPercent by rememberUpdatedState(clamped)
    val currentOnVolumeChange by rememberUpdatedState(onVolumeChange)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp)
            .testTag("oneui_stepped_volume")
            .semantics {
                contentDescription = "DAC Hardware Volume"
                stateDescription = "$clamped%"
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val padPx = 10.dp.toPx()
                detectTapGestures { pos ->
                    val usable = (size.width - padPx * 2f).coerceAtLeast(1f)
                    val ratio = ((pos.x - padPx) / usable).coerceIn(0f, 1f)
                    val next = ((ratio * 10f).roundToInt() * 10).coerceIn(0, 100)
                    if (next != currentPercent) currentOnVolumeChange(next)
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val padPx = 10.dp.toPx()
                var lastPct = currentPercent
                detectHorizontalDragGestures(
                    onDragStart = { lastPct = currentPercent },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val usable = (size.width - padPx * 2f).coerceAtLeast(1f)
                        val ratio = ((change.position.x - padPx) / usable).coerceIn(0f, 1f)
                        val next = (ratio * 100f).roundToInt().coerceIn(0, 100)
                        if (next != lastPct) {
                            lastPct = next
                            currentOnVolumeChange(next)
                        }
                    }
                )
            }
    ) {
        if (size.width <= 0f) return@Canvas
        val midY = size.height / 2f
        val pad = 10.dp.toPx().coerceAtMost(size.width / 2f)
        val usableW = (size.width - pad * 2f).coerceAtLeast(1f)
        val activeX = pad + usableW * frac

        // Track background
        drawLine(
            color = trackColor,
            start = Offset(pad, midY),
            end = Offset(size.width - pad, midY),
            strokeWidth = 6.dp.toPx(),
            cap = StrokeCap.Round
        )

        // 10 step dots
        for (s in 0..10) {
            val dotX = pad + usableW * (s / 10f)
            if (dotX > activeX + 8.dp.toPx()) {
                drawCircle(
                    color = Color(0xFF5A5A64),
                    radius = 2.dp.toPx(),
                    center = Offset(dotX, midY)
                )
            }
        }

        // Filled active Samsung Blue track
        drawLine(
            color = accentColor,
            start = Offset(pad, midY),
            end = Offset(activeX, midY),
            strokeWidth = 6.dp.toPx(),
            cap = StrokeCap.Round
        )

        // Hollow One UI ring thumb
        drawCircle(
            color = thumbInnerColor,
            radius = 9.dp.toPx(),
            center = Offset(activeX, midY)
        )
        drawCircle(
            color = accentColor,
            radius = 9.dp.toPx(),
            center = Offset(activeX, midY),
            style = Stroke(width = 2.5.dp.toPx())
        )
    }
}

/**
 * Theme 1 (Material 3 Expressive): Draggable & tappable chunky vertical pill 5-band PEQ bars
 * matching native C++ biquad center frequencies (60Hz, 230Hz, 1kHz, 3.6kHz, 14kHz).
 */
@Composable
fun ExpressiveVerticalPeq(
    bandsDb: List<Float>,
    onBandChange: (Int, Float) -> Unit,
    pinkAccent: Color,
    blueAccent: Color,
    trackColor: Color,
    textColor: Color,
    enabled: Boolean = true
) {
    val labels = com.notuapp.audio.ui.DspEqPreset.PEQ_BAND_LABELS
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        bandsDb.take(5).forEachIndexed { idx, gain ->
            val currentGain by rememberUpdatedState(gain)
            val currentOnBandChange by rememberUpdatedState(onBandChange)
            val norm = ((gain + 6f) / 12f).coerceIn(0.05f, 1f)
            val fill = when (idx) {
                0, 4 -> pinkAccent
                2 -> Color(0xFF5D74A8)
                else -> blueAccent
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(56.dp)
            ) {
                Text(
                    text = if (gain > 0f) "+${"%.1f".format(gain)}" else "%.1f".format(gain),
                    color = textColor,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(30.dp)
                        .height(124.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(trackColor)
                        .testTag("m3e_peq_band_$idx")
                        .semantics {
                            contentDescription = "PEQ band ${labels[idx]}"
                            stateDescription = "${"%.1f".format(gain)} dB"
                            if (enabled) {
                                onClick {
                                    val next = if (currentGain >= 4.5f) -3.0f else currentGain + 1.5f
                                    currentOnBandChange(idx, next)
                                    true
                                }
                            }
                        }
                        .pointerInput(idx, enabled) {
                            if (!enabled) return@pointerInput
                            detectTapGestures { pos ->
                                if (size.height > 0) {
                                    val ratio = (1f - (pos.y / size.height)).coerceIn(0f, 1f)
                                    val db = (((ratio * 12f - 6f) * 2f).roundToInt() / 2f).coerceIn(-6f, 6f)
                                    if (db != currentGain) currentOnBandChange(idx, db)
                                }
                            }
                        }
                        .pointerInput(idx, enabled) {
                            if (!enabled) return@pointerInput
                            var lastDb = currentGain
                            detectVerticalDragGestures(
                                onDragStart = { lastDb = currentGain },
                                onVerticalDrag = { change, _ ->
                                    change.consume()
                                    if (size.height > 0) {
                                        val ratio = (1f - (change.position.y / size.height)).coerceIn(0f, 1f)
                                        val db = (((ratio * 12f - 6f) * 2f).roundToInt() / 2f).coerceIn(-6f, 6f)
                                        if (db != lastDb) {
                                            lastDb = db
                                            currentOnBandChange(idx, db)
                                        }
                                    }
                                }
                            )
                        },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(norm)
                            .clip(RoundedCornerShape(15.dp))
                            .background(fill)
                    )
                    // Center 0 dB reference hairline
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth(0.7f)
                            .height(1.dp)
                            .background(Color.White.copy(alpha = 0.28f))
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = labels[idx],
                    color = textColor.copy(alpha = 0.72f),
                    fontSize = 11.sp
                )
            }
        }
    }
}

/**
 * Miniature schematic preview card used inside the Settings 3-Theme Switcher across all 3 themes.
 */
@Composable
fun ThemePreviewThumbnail(
    themeId: AppThemeId,
    modifier: Modifier = Modifier
) {
    when (themeId) {
        AppThemeId.MATERIAL_3_EXPRESSIVE -> {
            Column(
                modifier = modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF59253F))
                    .padding(6.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF7B3C5C))
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF8C5370)))
                    Box(Modifier.size(14.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFFECC8D9)))
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF8C5370)))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFF3F192D))
                )
            }
        }
        AppThemeId.MIDNIGHT_VIOLET_WAVE -> {
            Column(
                modifier = modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFF26203A), Color(0xFF1B1C2E))))
                    .padding(6.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF524B7A))
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(Color.White))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xFF2E2F44))
                )
            }
        }
        AppThemeId.SAMSUNG_ONE_UI_85 -> {
            Column(
                modifier = modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF000000))
                    .border(1.dp, Color(0xFF26262C), RoundedCornerShape(12.dp))
                    .padding(6.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color(0xFF171719))
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 3.dp)
                            .width(12.dp)
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF3E8BFF))
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFF171719))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(9.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF24242A))
                )
            }
        }
    }
}

/**
 * Artistic abstract hi-res album artwork tile (zero external bitmap dependency, matches Stitch mood).
 */
@Composable
fun HiResArtworkCard(
    themeId: AppThemeId,
    title: String,
    formatBadge: String,
    modifier: Modifier = Modifier
) {
    val palette = LocalNotUappPalette.current
    val gradient = when (themeId) {
        AppThemeId.MATERIAL_3_EXPRESSIVE -> Brush.linearGradient(
            listOf(Color(0xFF2C1022), Color(0xFF7D2458), Color(0xFFC94B8B), Color(0xFF1A0D18))
        )
        AppThemeId.MIDNIGHT_VIOLET_WAVE -> Brush.linearGradient(
            listOf(Color(0xFF1E1A36), Color(0xFF453B73), Color(0xFF73558C), Color(0xFF17182B))
        )
        AppThemeId.SAMSUNG_ONE_UI_85 -> Brush.verticalGradient(
            listOf(Color(0xFF151C28), Color(0xFF0E1420), Color(0xFF05070B))
        )
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(palette.artworkCornerRadius))
            .background(gradient)
            .border(
                width = if (themeId == AppThemeId.SAMSUNG_ONE_UI_85) 1.dp else 0.dp,
                color = Color(0x22FFFFFF),
                shape = RoundedCornerShape(palette.artworkCornerRadius)
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.48f
            val baseR = size.minDimension * 0.34f
            drawCircle(
                color = Color.White.copy(alpha = 0.08f),
                radius = baseR * 1.18f,
                center = Offset(cx, cy),
                style = Stroke(width = 2.dp.toPx())
            )
            drawCircle(
                color = palette.primaryAccent.copy(alpha = 0.22f),
                radius = baseR * 0.78f,
                center = Offset(cx, cy)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.14f),
                radius = baseR * 0.34f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.5.dp.toPx())
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.Black.copy(alpha = 0.46f))
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                text = formatBadge,
                color = Color.White,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )
        }
        Icon(
            imageVector = Icons.Rounded.Album,
            contentDescription = title,
            tint = Color.White.copy(alpha = 0.82f),
            modifier = Modifier
                .align(Alignment.Center)
                .size(54.dp)
        )
    }
}

private fun iconForTab(tab: AppTab): ImageVector = when (tab) {
    AppTab.PLAYER -> Icons.Rounded.PlayArrow
    AppTab.LIBRARY -> Icons.Rounded.LibraryMusic
    AppTab.DAC_DSP -> Icons.Rounded.Tune
    AppTab.SETTINGS -> Icons.Rounded.Settings
}

/**
 * Theme-adaptive bottom navigation bar faithful to all 3 Stitch v2 designs:
 * - Material 3 Expressive: docked dark navy M3 bar with periwinkle pill indicator
 * - Midnight Violet Wave: detached floating frosted pill dock with muted slate-violet halo
 * - Samsung One UI 8.5: floating translucent capsule bar with elevated circular halo
 */
@Composable
fun NotUappBottomBar(
    activeTab: AppTab,
    onSelectTab: (AppTab) -> Unit,
    immersiveMode: Boolean = true,
    modifier: Modifier = Modifier
) {
    val palette = LocalNotUappPalette.current
    val navPadModifier = if (immersiveMode) Modifier else Modifier.navigationBarsPadding()
    when (palette.themeId) {
        AppThemeId.MATERIAL_3_EXPRESSIVE -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .background(palette.bottomBarSurface)
                    .then(navPadModifier)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .testTag(tab.tag)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onSelectTab(tab) }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (selected) palette.bottomBarIndicator else Color.Transparent)
                                .padding(horizontal = 16.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = iconForTab(tab),
                                contentDescription = tab.label,
                                tint = if (selected) palette.secondaryAccent else palette.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = tab.label,
                            color = if (selected) palette.textPrimary else palette.textMuted,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        AppThemeId.MIDNIGHT_VIOLET_WAVE -> {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .background(palette.canvasBottom)
                    .then(navPadModifier)
                    .padding(horizontal = 20.dp, vertical = if (immersiveMode) 8.dp else 10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(32.dp))
                        .background(palette.bottomBarSurface.copy(alpha = 0.94f))
                        .border(1.dp, palette.cardBorder, RoundedCornerShape(32.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppTab.entries.forEach { tab ->
                        val selected = tab == activeTab
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .testTag(tab.tag)
                                .clip(RoundedCornerShape(20.dp))
                                .background(if (selected) palette.bottomBarIndicator.copy(alpha = 0.85f) else Color.Transparent)
                                .clickable { onSelectTab(tab) }
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = iconForTab(tab),
                                contentDescription = tab.label,
                                tint = if (selected) Color.White else palette.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = tab.label,
                                color = if (selected) Color.White else palette.textSecondary,
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
        AppThemeId.SAMSUNG_ONE_UI_85 -> {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .background(Color.Black)
                    .then(navPadModifier)
                    .padding(horizontal = 18.dp, vertical = if (immersiveMode) 8.dp else 10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(36.dp))
                        .background(palette.bottomBarSurface)
                        .border(1.dp, Color(0xFF282830), RoundedCornerShape(36.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppTab.entries.forEach { tab ->
                        val selected = tab == activeTab
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .testTag(tab.tag)
                                .clip(RoundedCornerShape(28.dp))
                                .background(if (selected) palette.bottomBarIndicator else Color.Transparent)
                                .clickable { onSelectTab(tab) }
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = iconForTab(tab),
                                contentDescription = tab.label,
                                tint = if (selected) Color.White else palette.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = tab.label,
                                color = if (selected) Color.White else palette.textSecondary,
                                fontSize = 10.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

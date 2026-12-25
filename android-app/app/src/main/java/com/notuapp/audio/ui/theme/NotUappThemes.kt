package com.notuapp.audio.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notuapp.audio.AppThemeId

@Immutable
data class NotUappPalette(
    val themeId: AppThemeId,
    val canvasTop: Color,
    val canvasBottom: Color,
    val playerCanvasTop: Color,
    val playerCanvasBottom: Color,
    val headerSurface: Color,
    val cardSurface: Color,
    val cardSurfaceElevated: Color,
    val cardBorder: Color,
    val divider: Color,
    val primaryAccent: Color,
    val onPrimaryAccent: Color,
    val accentForeground: Color,
    val secondaryAccent: Color,
    val onSecondaryAccent: Color,
    val playerCtaFill: Color,
    val playerCtaContent: Color,
    val playerSideButtonFill: Color,
    val playerDockSurface: Color,
    val miniPlayerSurface: Color,
    val bottomBarSurface: Color,
    val bottomBarIndicator: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val statusGreen: Color,
    val dangerRed: Color,
    val cardCornerRadius: Dp,
    val artworkCornerRadius: Dp
)

val Material3ExpressivePalette = NotUappPalette(
    themeId = AppThemeId.MATERIAL_3_EXPRESSIVE,
    canvasTop = Color(0xFF081326),
    canvasBottom = Color(0xFF060E1D),
    playerCanvasTop = Color(0xFF59253F),
    playerCanvasBottom = Color(0xFF4B1E35),
    headerSurface = Color(0xFF0B2752),
    cardSurface = Color(0xFF10213E),
    cardSurfaceElevated = Color(0xFF172D52),
    cardBorder = Color(0xFF233A63),
    divider = Color(0xFF1B2E50),
    primaryAccent = Color(0xFFECC8D9),
    onPrimaryAccent = Color(0xFF3F192D),
    accentForeground = Color(0xFFECC8D9),
    secondaryAccent = Color(0xFFB8CAFF),
    onSecondaryAccent = Color(0xFF0B2752),
    playerCtaFill = Color(0xFFECC8D9),
    playerCtaContent = Color(0xFF3F192D),
    playerSideButtonFill = Color(0xFF75435D),
    playerDockSurface = Color(0xFF3F192D),
    miniPlayerSurface = Color(0xFF59253F),
    bottomBarSurface = Color(0xFF0E182B),
    bottomBarIndicator = Color(0xFF354B7A),
    textPrimary = Color(0xFFF8F4F8),
    textSecondary = Color(0xFFC5B8C6),
    textMuted = Color(0xFF8B99B8),
    statusGreen = Color(0xFF4ADE80),
    dangerRed = Color(0xFFF87171),
    cardCornerRadius = 24.dp,
    artworkCornerRadius = 24.dp
)

val MidnightVioletWavePalette = NotUappPalette(
    themeId = AppThemeId.MIDNIGHT_VIOLET_WAVE,
    canvasTop = Color(0xFF26203A),
    canvasBottom = Color(0xFF1B1C2E),
    playerCanvasTop = Color(0xFF26203A),
    playerCanvasBottom = Color(0xFF1B1C2E),
    headerSurface = Color(0xFF26203A),
    cardSurface = Color(0xFF2B2A40),
    cardSurfaceElevated = Color(0xFF34334D),
    cardBorder = Color(0x22FFFFFF),
    divider = Color(0x18FFFFFF),
    primaryAccent = Color(0xFF524B7A),
    onPrimaryAccent = Color(0xFFF5F3FF),
    accentForeground = Color(0xFFC4BCE8),
    secondaryAccent = Color(0xFF9E97C2),
    onSecondaryAccent = Color(0xFF1B1C2E),
    playerCtaFill = Color(0xFFFFFFFF),
    playerCtaContent = Color(0xFF1B1C2E),
    playerSideButtonFill = Color(0x00000000),
    playerDockSurface = Color(0xFF2E2F44),
    miniPlayerSurface = Color(0xFF32314A),
    bottomBarSurface = Color(0xFF2E2F44),
    bottomBarIndicator = Color(0xFF524B7A),
    textPrimary = Color(0xFFF4F3FA),
    textSecondary = Color(0xFFB5B0CC),
    textMuted = Color(0xFF7C73A6),
    statusGreen = Color(0xFF4ADE80),
    dangerRed = Color(0xFFF87171),
    cardCornerRadius = 22.dp,
    artworkCornerRadius = 20.dp
)

val SamsungOneUi85Palette = NotUappPalette(
    themeId = AppThemeId.SAMSUNG_ONE_UI_85,
    canvasTop = Color(0xFF000000),
    canvasBottom = Color(0xFF000000),
    playerCanvasTop = Color(0xFF000000),
    playerCanvasBottom = Color(0xFF000000),
    headerSurface = Color(0xFF000000),
    cardSurface = Color(0xFF171719),
    cardSurfaceElevated = Color(0xFF222226),
    cardBorder = Color(0x00000000),
    divider = Color(0xFF27272B),
    primaryAccent = Color(0xFF3E8BFF),
    onPrimaryAccent = Color(0xFFFFFFFF),
    accentForeground = Color(0xFF3E8BFF),
    secondaryAccent = Color(0xFF6BA6FF),
    onSecondaryAccent = Color(0xFF000000),
    playerCtaFill = Color(0xFFFFFFFF),
    playerCtaContent = Color(0xFF000000),
    playerSideButtonFill = Color(0x00000000),
    playerDockSurface = Color(0xFF1A1A1E),
    miniPlayerSurface = Color(0xFF1B1B20),
    bottomBarSurface = Color(0xFF1A1A1F),
    bottomBarIndicator = Color(0xFF32323A),
    textPrimary = Color(0xFFFAFAFC),
    textSecondary = Color(0xFFA0A0A8),
    textMuted = Color(0xFF707078),
    statusGreen = Color(0xFF2BD67B),
    dangerRed = Color(0xFFFF5C5C),
    cardCornerRadius = 26.dp,
    artworkCornerRadius = 28.dp
)

fun paletteForTheme(themeId: AppThemeId): NotUappPalette = when (themeId) {
    AppThemeId.MATERIAL_3_EXPRESSIVE -> Material3ExpressivePalette
    AppThemeId.MIDNIGHT_VIOLET_WAVE -> MidnightVioletWavePalette
    AppThemeId.SAMSUNG_ONE_UI_85 -> SamsungOneUi85Palette
}

val LocalNotUappPalette = staticCompositionLocalOf { Material3ExpressivePalette }

private val NotUappTypography = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace)
)

@Composable
fun NotUappTheme(
    themeId: AppThemeId,
    content: @Composable () -> Unit
) {
    val palette = paletteForTheme(themeId)
    val m3Scheme = darkColorScheme(
        primary = palette.primaryAccent,
        onPrimary = palette.onPrimaryAccent,
        secondary = palette.secondaryAccent,
        onSecondary = palette.onSecondaryAccent,
        background = palette.canvasBottom,
        onBackground = palette.textPrimary,
        surface = palette.cardSurface,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.cardSurfaceElevated,
        onSurfaceVariant = palette.textSecondary,
        outline = palette.cardBorder,
        error = palette.dangerRed
    )

    CompositionLocalProvider(LocalNotUappPalette provides palette) {
        MaterialTheme(
            colorScheme = m3Scheme,
            typography = NotUappTypography,
            content = content
        )
    }
}

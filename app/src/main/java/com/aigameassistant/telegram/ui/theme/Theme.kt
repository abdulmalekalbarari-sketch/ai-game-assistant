package com.aigameassistant.telegram.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.aigameassistant.telegram.domain.model.AppThemeMode

data class GlassTokens(
    val backgroundBrush: Brush,
    val cardSurface: Color,
    val cardSurfaceStrong: Color,
    val cardBorder: Color,
    val primaryText: Color,
    val secondaryText: Color
)

val LocalGlassTokens = staticCompositionLocalOf {
    GlassTokens(
        backgroundBrush = Brush.verticalGradient(listOf(DarkBgTop, DarkBgMid, DarkBgBottom)),
        cardSurface = DarkGlassSurface,
        cardSurfaceStrong = DarkGlassSurfaceStrong,
        cardBorder = DarkGlassBorder,
        primaryText = Color(0xFFF8FAFC),
        secondaryText = Color(0xFF94A3B8)
    )
}

private val DarkColors = darkColorScheme(
    primary = CyanGlow,
    secondary = IndigoGlow,
    tertiary = EmeraldOk,
    background = DarkBgTop,
    surface = Color(0xFF111C30),
    onPrimary = Color(0xFF06121F),
    onBackground = Color(0xFFF8FAFC),
    onSurface = Color(0xFFF8FAFC),
    error = RoseDanger
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0284C7),
    secondary = IndigoGlow,
    tertiary = EmeraldOk,
    background = LightBgMid,
    surface = Color(0xFFFFFFFF),
    onPrimary = Color.White,
    onBackground = Color(0xFF0F172A),
    onSurface = Color(0xFF0F172A),
    error = RoseDanger
)

// Clean geometric Arabic typography (bundle res/font/cairo_regular.ttf for Cairo or uses modern SansSerif)
val CairoFontFamily: FontFamily = FontFamily.SansSerif

private val AppTypography = Typography(
    headlineSmall = TextStyle(fontFamily = CairoFontFamily, fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp),
    titleMedium = TextStyle(fontFamily = CairoFontFamily, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = CairoFontFamily, fontSize = 14.sp, fontWeight = FontWeight.Normal, lineHeight = 21.sp),
    labelMedium = TextStyle(fontFamily = CairoFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 16.sp)
)

@Composable
fun AIGameAssistantTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK_GLASS,
    content: @Composable () -> Unit
) {
    val isDark = themeMode == AppThemeMode.DARK_GLASS
    val tokens = if (isDark) {
        GlassTokens(
            backgroundBrush = Brush.verticalGradient(listOf(DarkBgTop, DarkBgMid, DarkBgBottom)),
            cardSurface = DarkGlassSurface,
            cardSurfaceStrong = DarkGlassSurfaceStrong,
            cardBorder = DarkGlassBorder,
            primaryText = Color(0xFFF8FAFC),
            secondaryText = Color(0xFF94A3B8)
        )
    } else {
        GlassTokens(
            backgroundBrush = Brush.verticalGradient(listOf(LightBgTop, LightBgMid, LightBgBottom)),
            cardSurface = LightGlassSurface,
            cardSurfaceStrong = LightGlassSurfaceStrong,
            cardBorder = LightGlassBorder,
            primaryText = Color(0xFF0F172A),
            secondaryText = Color(0xFF475569)
        )
    }

    CompositionLocalProvider(LocalGlassTokens provides tokens) {
        MaterialTheme(
            colorScheme = if (isDark) DarkColors else LightColors,
            typography = AppTypography,
            content = content
        )
    }
}

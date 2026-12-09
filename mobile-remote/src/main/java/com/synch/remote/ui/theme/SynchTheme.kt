package com.synch.remote.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class SynchAccentColors(
    val connected: Color = Color(0xFF34D399),
    val warning: Color = Color(0xFFFBBF24),
    val laser: Color = Color(0xFFFF2D55),
    val mirrorLive: Color = Color(0xFF262528),
    val surfaceBright: Color = Color(0xFF2C2C2F)
)

val LocalSynchAccents = staticCompositionLocalOf { SynchAccentColors() }

val MonolithMonoStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum",
    fontSize = 11.sp,
    lineHeight = 16.sp,
    letterSpacing = 0.2.sp
)

private val MonolithDarkColorScheme = darkColorScheme(
    primary = Color(0xFFC6C5D0),
    onPrimary = Color(0xFF3F4048),
    primaryContainer = Color(0xFF46464F),
    onPrimaryContainer = Color(0xFFD0CFDA),
    secondary = Color(0xFF9F9DA1),
    onSecondary = Color(0xFF202023),
    secondaryContainer = Color(0xFF3B3B3F),
    onSecondaryContainer = Color(0xFFC1BEC3),
    tertiary = Color(0xFFEFE3FF),
    onTertiary = Color(0xFF5A516C),
    tertiaryContainer = Color(0xFFE1D4F6),
    onTertiaryContainer = Color(0xFF514863),
    error = Color(0xFFFF7165),
    onError = Color(0xFF4A0003),
    errorContainer = Color(0xFFBB0112),
    onErrorContainer = Color(0xFFFFC8C1),
    background = Color(0xFF0E0E0F),
    onBackground = Color(0xFFE7E4E8),
    surface = Color(0xFF0E0E0F),
    onSurface = Color(0xFFE7E4E8),
    surfaceVariant = Color(0xFF262528),
    onSurfaceVariant = Color(0xFFACAAAD),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF131314),
    surfaceContainer = Color(0xFF1A191B),
    surfaceContainerHigh = Color(0xFF201F21),
    surfaceContainerHighest = Color(0xFF262528),
    inverseSurface = Color(0xFFE7E4E8),
    inverseOnSurface = Color(0xFF1A191B),
    outline = Color(0xFF767578),
    outlineVariant = Color(0xFF48474A)
)

private val MonolithTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.4).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.15).sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

private val MonolithShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun SynchTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSynchAccents provides SynchAccentColors()) {
        MaterialTheme(
            colorScheme = MonolithDarkColorScheme,
            typography = MonolithTypography,
            shapes = MonolithShapes,
            content = content
        )
    }
}

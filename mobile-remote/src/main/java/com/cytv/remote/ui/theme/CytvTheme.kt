package com.cytv.remote.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class CytvAccentColors(
    val connected: Color = Color(0xFF34D399),
    val warning: Color = Color(0xFFFBBF24),
    val laser: Color = Color(0xFFFF2D55),
    val mirrorLive: Color = Color(0xFF172554)
)

val LocalCytvAccents = staticCompositionLocalOf { CytvAccentColors() }

/**
 * Material 3 dark palette tuned for dim-room TV viewing using surfaceContainer hierarchy
 * instead of harsh borders.
 */
private val CytvDarkColorScheme = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF002638),
    primaryContainer = Color(0xFF0B3B56),
    onPrimaryContainer = Color(0xFFC2EBFF),
    secondary = Color(0xFF818CF8),
    onSecondary = Color(0xFF14184A),
    secondaryContainer = Color(0xFF232954),
    onSecondaryContainer = Color(0xFFDDE1FF),
    tertiary = Color(0xFF34D399),
    onTertiary = Color(0xFF003824),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF54161A),
    onErrorContainer = Color(0xFFFECACA),
    background = Color(0xFF070A10),
    onBackground = Color(0xFFEAF0F8),
    surface = Color(0xFF0B0F17),
    onSurface = Color(0xFFEAF0F8),
    surfaceVariant = Color(0xFF1C2538),
    onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainerLowest = Color(0xFF05070C),
    surfaceContainerLow = Color(0xFF101622),
    surfaceContainer = Color(0xFF151C2B),
    surfaceContainerHigh = Color(0xFF1C2538),
    surfaceContainerHighest = Color(0xFF253149),
    outline = Color(0xFF334155),
    outlineVariant = Color(0xFF1F2A3D)
)

@Composable
fun CytvTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalCytvAccents provides CytvAccentColors()) {
        MaterialTheme(
            colorScheme = CytvDarkColorScheme,
            content = content
        )
    }
}

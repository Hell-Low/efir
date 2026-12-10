package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = SignalMint,
    onPrimary = Color(0xFF00291C),
    primaryContainer = SignalMintContainerDark,
    onPrimaryContainer = SignalMintOnContainerDark,
    secondary = ElectricCyan,
    onSecondary = Color(0xFF002436),
    secondaryContainer = ElectricCyanContainerDark,
    onSecondaryContainer = ElectricCyanOnContainerDark,
    error = CoralAlert,
    onError = Color(0xFF3E0010),
    errorContainer = CoralAlertContainerDark,
    onErrorContainer = CoralAlertOnContainerDark,
    background = ObsidianBg,
    onBackground = Color(0xFFEAF2FA),
    surface = ObsidianSurface,
    onSurface = Color(0xFFEAF2FA),
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = Color(0xFF9FB0C4),
    outline = ObsidianOutline
)

private val LightColorScheme = lightColorScheme(
    primary = SignalMintDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD0FAEB),
    onPrimaryContainer = Color(0xFF003827),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD8F0FE),
    onSecondaryContainer = Color(0xFF043450),
    error = Color(0xFFD92D4E),
    onError = Color.White,
    errorContainer = Color(0xFFFFDCE2),
    onErrorContainer = Color(0xFF520819),
    background = LightBg,
    onBackground = LightOnBg,
    surface = LightSurface,
    onSurface = LightOnBg,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline
)

@Composable
fun EtherTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = EtherTypography,
        content = content
    )
}

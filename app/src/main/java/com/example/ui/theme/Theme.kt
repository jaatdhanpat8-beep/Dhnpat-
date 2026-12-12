package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = ElectricMint,
    onPrimary = OnElectricMint,
    primaryContainer = DeepMintContainer,
    onPrimaryContainer = ElectricMint,
    secondary = SignalCyan,
    onSecondary = OnSignalCyan,
    secondaryContainer = DeepCyanContainer,
    onSecondaryContainer = SignalCyan,
    tertiary = AlertAmber,
    onTertiary = Color(0xFF281800),
    tertiaryContainer = DeepAmberContainer,
    onTertiaryContainer = AlertAmber,
    error = LiveCrimson,
    onError = Color.White,
    errorContainer = DeepCrimsonContainer,
    onErrorContainer = Color(0xFFFCA5A5),
    background = ObsidianBg,
    onBackground = SlateWhite,
    surface = ObsidianSurface,
    onSurface = SlateWhite,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = SlateMuted,
    outline = ObsidianOutline,
    outlineVariant = Color(0xFF1F2B47)
)

private val LightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = Color.White,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = Color(0xFF002116),
    secondary = LightSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = Color(0xFF001F2E),
    tertiary = Color(0xFFB45309),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF451A03),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    background = LightCanvas,
    onBackground = LightOnCanvas,
    surface = LightSurface,
    onSurface = LightOnCanvas,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnMuted,
    outline = LightOutline,
    outlineVariant = Color(0xFFE2E8F0)
)

@Composable
fun PairDeckTheme(
    darkTheme: Boolean = true,
    useSystemTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = if (useSystemTheme) isSystemInDarkTheme() else darkTheme
    val colorScheme = if (isDark) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}

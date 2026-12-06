package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val HybridDarkColorScheme = darkColorScheme(
    primary = GoldAccent,
    onPrimary = ObsidianBg,
    primaryContainer = GoldTint,
    onPrimaryContainer = GoldBright,
    secondary = StatusInfo,
    onSecondary = ObsidianBg,
    tertiary = StatusGood,
    onTertiary = ObsidianBg,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = SurfaceCard,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceHeader,
    onSurfaceVariant = TextMuted,
    outline = GoldBorder,
    outlineVariant = SubtleBorder,
    error = StatusBad,
    onError = ObsidianBg
)

val HybridShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun HybridScannerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = HybridDarkColorScheme,
        typography = HybridTypography,
        shapes = HybridShapes,
        content = content
    )
}

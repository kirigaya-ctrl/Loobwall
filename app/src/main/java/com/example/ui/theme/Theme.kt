package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val LoopWallDarkScheme = darkColorScheme(
    primary = MintCyan,
    onPrimary = OnMintCyan,
    primaryContainer = MintCyanContainer,
    onPrimaryContainer = MintCyan,
    secondary = ElectricIndigo,
    onSecondary = OnIndigo,
    secondaryContainer = IndigoContainer,
    onSecondaryContainer = ElectricIndigo,
    tertiary = TrimAmber,
    onTertiary = ObsidianDeep,
    tertiaryContainer = TrimAmberContainer,
    onTertiaryContainer = TrimAmber,
    background = Obsidian,
    onBackground = TextPrimary,
    surface = SlateSurface,
    onSurface = TextPrimary,
    surfaceVariant = SlateElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianDeep,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateElevated,
    surfaceContainerHigh = SlateHigh,
    surfaceContainerHighest = BorderHairline,
    outline = BorderHairline,
    outlineVariant = SlateHigh,
    error = CoralError,
    onError = ObsidianDeep,
    errorContainer = CoralErrorContainer,
    onErrorContainer = CoralError
)

private val LoopWallShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun LoopWallTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = LoopWallDarkScheme,
        typography = LoopWallTypography,
        shapes = LoopWallShapes,
        content = content
    )
}

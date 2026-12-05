package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val VideoHdrColorScheme = darkColorScheme(
    primary = HdrAmber,
    onPrimary = OnHdrAmber,
    primaryContainer = HdrAmberContainer,
    onPrimaryContainer = OnHdrAmberContainer,
    secondary = DolbyCyan,
    onSecondary = OnDolbyCyan,
    secondaryContainer = DolbyCyanContainer,
    onSecondaryContainer = OnDolbyCyanContainer,
    tertiary = CinemaCoral,
    onTertiary = OnCinemaCoral,
    tertiaryContainer = CinemaCoralContainer,
    onTertiaryContainer = OnCinemaCoralContainer,
    background = ObsidianBg,
    onBackground = StudioTextPrimary,
    surface = StudioSurface,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioSurfaceHigh,
    onSurfaceVariant = StudioTextSecondary,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = StudioSurfaceLow,
    surfaceContainer = StudioSurface,
    surfaceContainerHigh = StudioSurfaceHigh,
    surfaceContainerHighest = StudioSurfaceHighest,
    outline = StudioBorder,
    outlineVariant = StudioBorder.copy(alpha = 0.55f),
    error = StudioError
)

private val StudioShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun VideoHdrPlusTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = VideoHdrColorScheme,
        typography = StudioTypography,
        shapes = StudioShapes,
        content = content
    )
}

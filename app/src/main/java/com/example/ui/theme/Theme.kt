package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val DeepSpaceColorScheme = darkColorScheme(
    primary = NeonPurple,
    onPrimary = TextPrimary,
    secondary = CyanAccent,
    onSecondary = TextPrimary,
    tertiary = NeonOrange,
    onTertiary = TextPrimary,
    background = SpaceBg,
    onBackground = TextPrimary,
    surface = SpaceSurface,
    onSurface = TextPrimary,
    surfaceVariant = SpaceSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    outline = SpaceCardBorder,
    error = DangerRed,
    onError = TextPrimary
)

@Composable
fun MetaAutoProTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = DeepSpaceColorScheme,
        typography = AppTypography,
        content = content
    )
}

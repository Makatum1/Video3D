package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val Video3DDarkColorScheme = darkColorScheme(
    primary = CyanAccent,
    onPrimary = DeepNavy,
    primaryContainer = NavyElevated,
    onPrimaryContainer = IceWhite,
    secondary = VioletAccent,
    onSecondary = IceWhite,
    secondaryContainer = NavySurface,
    onSecondaryContainer = IceWhite,
    tertiary = SolarOrange,
    onTertiary = DeepNavy,
    background = DeepNavy,
    onBackground = IceWhite,
    surface = NavySurface,
    onSurface = IceWhite,
    surfaceVariant = NavyElevated,
    onSurfaceVariant = SlateMuted,
    outline = NavyBorder,
    outlineVariant = NavyBorder.copy(alpha = 0.5f),
    error = RoseError,
    onError = DeepNavy,
)

private val Video3DShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun Video3DTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Video3DDarkColorScheme,
        typography = Video3DTypography,
        shapes = Video3DShapes,
        content = content,
    )
}

package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val TelevizioDarkColorScheme = darkColorScheme(
    primary = PureWhite,
    onPrimary = PureBlack,
    primaryContainer = CharcoalHigh,
    onPrimaryContainer = PureWhite,
    secondary = OffWhite,
    onSecondary = PureBlack,
    secondaryContainer = CharcoalElevated,
    onSecondaryContainer = OffWhite,
    tertiary = NeutralGray,
    onTertiary = PureBlack,
    background = PureBlack,
    onBackground = PureWhite,
    surface = DeepObsidian,
    onSurface = PureWhite,
    surfaceVariant = CharcoalSurface,
    onSurfaceVariant = NeutralGray,
    surfaceContainerLow = DeepObsidian,
    surfaceContainer = CharcoalSurface,
    surfaceContainerHigh = CharcoalElevated,
    surfaceContainerHighest = CharcoalHigh,
    outline = BorderMedium,
    outlineVariant = BorderSubtle,
    error = OffWhite,
    onError = PureBlack,
    errorContainer = ErrorGraySurface,
    onErrorContainer = ErrorLightText
)

// Crisp sharp rectangular geometry across the entire app
val TelevizioShapes = Shapes(
    extraSmall = RoundedCornerShape(0.dp),
    small = RoundedCornerShape(0.dp),
    medium = RoundedCornerShape(0.dp),
    large = RoundedCornerShape(0.dp),
    extraLarge = RoundedCornerShape(0.dp)
)

@Composable
fun LumaTVTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    // Always use minimalist monochrome dark theme in black, gray, and white
    MaterialTheme(
        colorScheme = TelevizioDarkColorScheme,
        typography = LumaTypography,
        shapes = TelevizioShapes,
        content = content
    )
}

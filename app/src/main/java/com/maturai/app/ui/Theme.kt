package com.maturai.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import java.util.Locale

val MaturBg = Color(0xFFF8F7F2)
val MaturCard = Color(0xFFDFF3EA)
val MaturBorder = Color(0xFFA7D8C7)
val MaturGreen = Color(0xFF4F8F77)
val MaturOnPrimary = Color(0xFFFFFFFF)
val MaturText = Color(0xFF2F3A35)
val MaturMuted = Color(0xFF5A6B63)
val MaturDanger = Color(0xFFC0392B)
val MaturWarn = Color(0xFF9C6B00)

val PtBrLocale: Locale = Locale.forLanguageTag("pt-BR")

@Composable
fun maturSliderColors(): SliderColors = SliderDefaults.colors(
    thumbColor = MaturGreen,
    activeTrackColor = MaturGreen,
    inactiveTrackColor = MaturCard,
    activeTickColor = MaturCard,
    inactiveTickColor = MaturGreen
)

private val MaturColorScheme = lightColorScheme(
    primary = MaturGreen,
    onPrimary = MaturOnPrimary,
    primaryContainer = MaturCard,
    onPrimaryContainer = MaturText,
    secondary = MaturGreen,
    onSecondary = MaturOnPrimary,
    secondaryContainer = MaturCard,
    onSecondaryContainer = MaturText,
    tertiary = MaturBorder,
    onTertiary = MaturText,
    tertiaryContainer = MaturCard,
    onTertiaryContainer = MaturText,
    background = MaturBg,
    onBackground = MaturText,
    surface = MaturCard,
    onSurface = MaturText,
    surfaceVariant = Color(0xFFEAF6F0),
    onSurfaceVariant = MaturMuted,
    surfaceContainerLowest = MaturBg,
    surfaceContainerLow = Color(0xFFF2F7F4),
    surfaceContainer = Color(0xFFEAF6F0),
    surfaceContainerHigh = MaturCard,
    surfaceContainerHighest = Color(0xFFD2EBE0),
    outline = MaturBorder,
    outlineVariant = Color(0xFFC8E4D8),
    error = MaturDanger,
    onError = MaturOnPrimary
)

@Composable
fun MaturAITheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MaturColorScheme,
        content = content
    )
}

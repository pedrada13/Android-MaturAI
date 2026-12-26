package com.maturai.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val MaturGreen = Color(0xFF70E000)
val MaturBg = Color(0xFF07110B)
val MaturCard = Color(0xFF09130D)
val MaturMuted = Color(0xFF9BB3A3)
val MaturBorder = Color(0x33FFFFFF)
val MaturText = Color(0xFFF4FFF7)
val MaturDanger = Color(0xFFFF6B6B)
val MaturWarn = Color(0xFFFFC857)

private val MaturColorScheme = darkColorScheme(
    primary = MaturGreen,
    onPrimary = MaturBg,
    background = MaturBg,
    onBackground = MaturText,
    surface = MaturCard,
    onSurface = MaturText,
    surfaceVariant = Color(0xFF102216),
    onSurfaceVariant = MaturMuted
)

@Composable
fun MaturAITheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MaturColorScheme,
        content = content
    )
}

package com.maturai.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val MaturBg = Color(0xFFF8F7F2)
val MaturCard = Color(0xFFDFF3EA)
val MaturBorder = Color(0xFFA7D8C7)
val MaturGreen = Color(0xFF4F8F77)
val MaturOnPrimary = Color(0xFFFFFFFF)
val MaturText = Color(0xFF2F3A35)
val MaturMuted = Color(0xFF5A6B63)
val MaturDanger = Color(0xFFC0392B)
val MaturWarn = Color(0xFF9C6B00)

private val MaturColorScheme = lightColorScheme(
    primary = MaturGreen,
    onPrimary = MaturOnPrimary,
    background = MaturBg,
    onBackground = MaturText,
    surface = MaturCard,
    onSurface = MaturText,
    surfaceVariant = Color(0xFFEAF6F0),
    onSurfaceVariant = MaturMuted,
    outline = MaturBorder,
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

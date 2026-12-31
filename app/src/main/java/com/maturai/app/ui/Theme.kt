package com.maturai.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import java.util.Locale

private data class MaturPalette(
    val isDark: Boolean,
    val bg: Color,
    val card: Color,
    val border: Color,
    val cardBorder: Color,
    val green: Color,
    val onPrimary: Color,
    val text: Color,
    val muted: Color,
    val danger: Color,
    val warn: Color,
    val warnBg: Color,
    val warnBorder: Color,
    val warnText: Color,
    val controlBg: Color,
    val menuBg: Color,
    val pillBg: Color,
    val statsBg: Color,
    val setupOverlayBg: Color,
    val videoBg: Color,
    val debugBg: Color,
    val debugBorder: Color,
    val debugText: Color
)

private val MintPalette = MaturPalette(
    isDark = false,
    bg = Color(0xFFF8F7F2),
    card = Color(0xFFDFF3EA),
    border = Color(0xFFA7D8C7),
    cardBorder = Color(0xFFA7D8C7),
    green = Color(0xFF4F8F77),
    onPrimary = Color(0xFFFFFFFF),
    text = Color(0xFF2F3A35),
    muted = Color(0xFF5A6B63),
    danger = Color(0xFFC0392B),
    warn = Color(0xFF9C6B00),
    warnBg = Color(0x26FFC107),
    warnBorder = Color(0x80D4A017),
    warnText = Color(0xFF5D4000),
    controlBg = Color(0x9BF8F7F2),
    menuBg = Color(0xF5F8F7F2),
    pillBg = Color(0xE8FFFFFF),
    statsBg = Color(0xD9F8F7F2),
    setupOverlayBg = Color(0xE8F8F7F2),
    videoBg = Color(0xFF2F3A35),
    debugBg = Color(0xF2F8F7F2),
    debugBorder = Color(0xFF4F8F77),
    debugText = Color(0xFF2F3A35)
)

// Cores exatas do tema escuro de camera.html e viewer.html
private val DarkPalette = MaturPalette(
    isDark = true,
    bg = Color(0xFF07110B),           // --bg:#07110b
    card = Color(0xFF09130D),         // --control-bg:#09130d (viewer.html)
    border = Color(0x20FFFFFF),       // --control-border:#ffffff20
    cardBorder = Color(0x18FFFFFF),   // --card-border:#ffffff18
    green = Color(0xFF5FA343),        // --g:#5fa343
    onPrimary = Color(0xFF07110B),    // --g-text:#07110b
    text = Color(0xFFF4FFF7),         // --text:#f4fff7
    muted = Color(0xFF9BB3A3),        // --muted:#9bb3a3
    danger = Color(0xFFC93C3C),       // #error:#c93c3c (camera.html)
    warn = Color(0xFFE0B44A),
    warnBg = Color(0x26FFC107),
    warnBorder = Color(0x80D4A017),
    warnText = Color(0xFFF2D479),
    controlBg = Color(0xDD09130D),    // --control-bg:#09130ddd (camera.html)
    menuBg = Color(0xF207100B),       // --card-bg / --menu-bg:#07100bf2
    pillBg = Color(0xDD000000),       // preto translúcido no tema escuro
    statsBg = Color(0xDD09130D),
    setupOverlayBg = Color(0xEB061009), // --setup-bg dark stop #061009
    videoBg = Color(0xFF020503),      // --video-bg:#020503
    debugBg = Color(0xEE000000),      // --debug-bg:#000e
    debugBorder = Color(0x885FA343),  // --debug-border:#5fa34388
    debugText = Color(0xFFB8DF9F)     // --debug-text:#b8df9f
)

private var activePalette by mutableStateOf(MintPalette)

val MaturBg: Color get() = activePalette.bg
val MaturCard: Color get() = activePalette.card
val MaturBorder: Color get() = activePalette.border
val MaturCardBorder: Color get() = activePalette.cardBorder
val MaturGreen: Color get() = activePalette.green
val MaturOnPrimary: Color get() = activePalette.onPrimary
val MaturText: Color get() = activePalette.text
val MaturMuted: Color get() = activePalette.muted
val MaturDanger: Color get() = activePalette.danger
val MaturWarn: Color get() = activePalette.warn
val MaturWarnBg: Color get() = activePalette.warnBg
val MaturWarnBorder: Color get() = activePalette.warnBorder
val MaturWarnText: Color get() = activePalette.warnText
val MaturControlBg: Color get() = activePalette.controlBg
val MaturMenuBg: Color get() = activePalette.menuBg
val MaturPillBg: Color get() = activePalette.pillBg
val MaturStatsBg: Color get() = activePalette.statsBg
val MaturSetupOverlayBg: Color get() = activePalette.setupOverlayBg
val MaturVideoBg: Color get() = activePalette.videoBg
val MaturDebugBg: Color get() = activePalette.debugBg
val MaturDebugBorder: Color get() = activePalette.debugBorder
val MaturDebugText: Color get() = activePalette.debugText

val MaturStatusConnected = Color(0xFF22C55E)
val MaturStatusWarning = Color(0xFFF5B700)
val MaturStatusDisconnected = Color(0xFFE53935)

val PtBrLocale: Locale = Locale.forLanguageTag("pt-BR")

@Composable
fun maturSliderColors(): SliderColors = SliderDefaults.colors(
    thumbColor = MaturGreen,
    activeTrackColor = MaturGreen,
    inactiveTrackColor = if (activePalette.isDark) Color(0x33FFFFFF) else MaturCard,
    activeTickColor = MaturCard,
    inactiveTickColor = MaturGreen
)

private val MaturLightColorScheme = lightColorScheme(
    primary = MintPalette.green,
    onPrimary = MintPalette.onPrimary,
    primaryContainer = MintPalette.card,
    onPrimaryContainer = MintPalette.text,
    secondary = MintPalette.green,
    onSecondary = MintPalette.onPrimary,
    secondaryContainer = MintPalette.card,
    onSecondaryContainer = MintPalette.text,
    tertiary = MintPalette.border,
    onTertiary = MintPalette.text,
    tertiaryContainer = MintPalette.card,
    onTertiaryContainer = MintPalette.text,
    background = MintPalette.bg,
    onBackground = MintPalette.text,
    surface = MintPalette.card,
    onSurface = MintPalette.text,
    surfaceVariant = Color(0xFFEAF6F0),
    onSurfaceVariant = MintPalette.muted,
    surfaceContainerLowest = MintPalette.bg,
    surfaceContainerLow = Color(0xFFF2F7F4),
    surfaceContainer = Color(0xFFEAF6F0),
    surfaceContainerHigh = MintPalette.card,
    surfaceContainerHighest = Color(0xFFD2EBE0),
    outline = MintPalette.border,
    outlineVariant = Color(0xFFC8E4D8),
    error = MintPalette.danger,
    onError = MintPalette.onPrimary
)

private val MaturDarkColorScheme = darkColorScheme(
    primary = DarkPalette.green,
    onPrimary = DarkPalette.onPrimary,
    primaryContainer = DarkPalette.card,
    onPrimaryContainer = DarkPalette.text,
    secondary = DarkPalette.green,
    onSecondary = DarkPalette.onPrimary,
    secondaryContainer = DarkPalette.card,
    onSecondaryContainer = DarkPalette.text,
    tertiary = DarkPalette.green,
    onTertiary = DarkPalette.onPrimary,
    tertiaryContainer = DarkPalette.card,
    onTertiaryContainer = DarkPalette.text,
    background = DarkPalette.bg,
    onBackground = DarkPalette.text,
    surface = DarkPalette.card,
    onSurface = DarkPalette.text,
    surfaceVariant = Color(0xFF0E1D14),
    onSurfaceVariant = DarkPalette.muted,
    surfaceContainerLowest = DarkPalette.videoBg,
    surfaceContainerLow = DarkPalette.bg,
    surfaceContainer = DarkPalette.card,
    surfaceContainerHigh = Color(0xFF0C1A11),
    surfaceContainerHighest = Color(0xFF12261A),
    outline = DarkPalette.border,
    outlineVariant = DarkPalette.cardBorder,
    error = DarkPalette.danger,
    onError = Color(0xFFFFFFFF)
)

@Composable
fun MaturAITheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    activePalette = if (darkTheme) DarkPalette else MintPalette
    MaterialTheme(
        colorScheme = if (darkTheme) MaturDarkColorScheme else MaturLightColorScheme,
        content = content
    )
}

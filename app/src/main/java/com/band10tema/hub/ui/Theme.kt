package com.band10tema.hub.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgDeep = Color(0xFF070B14)
val CardDark = Color(0xFF101829)
val CardElevated = Color(0xFF152036)
val BorderSubtle = Color(0xFF22314F)
val AccentCyan = Color(0xFF38BDF8)
val AccentEmerald = Color(0xFF10B981)
val AccentAmber = Color(0xFFF59E0B)
val AccentRose = Color(0xFFF43F5E)
val TextPrimary = Color(0xFFF1F5F9)
val TextMuted = Color(0xFF94A3B8)

private val DarkPalette = darkColorScheme(
    primary = AccentCyan,
    onPrimary = Color(0xFF06131F),
    secondary = AccentEmerald,
    onSecondary = Color(0xFF042015),
    tertiary = AccentAmber,
    background = BgDeep,
    onBackground = TextPrimary,
    surface = CardDark,
    onSurface = TextPrimary,
    surfaceVariant = CardElevated,
    onSurfaceVariant = TextMuted,
    error = AccentRose,
)

@Composable
fun Band10Theme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkPalette,
        content = content,
    )
}

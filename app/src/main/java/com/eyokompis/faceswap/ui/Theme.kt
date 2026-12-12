package com.eyokompis.faceswap.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Palette {
    val Bg = Color(0xFF0B0D12)
    val Surface = Color(0xFF141821)
    val Surface2 = Color(0xFF1B2030)
    val Outline = Color(0xFF2A3142)
    val TextHi = Color(0xFFE8ECF4)
    val TextLo = Color(0xFF8B94A8)
    val Violet = Color(0xFF8B7CFF)
    val Teal = Color(0xFF4FD1C5)
    val Error = Color(0xFFFF8A80)
}

private val Scheme = darkColorScheme(
    primary = Palette.Violet,
    onPrimary = Color.White,
    secondary = Palette.Teal,
    background = Palette.Bg,
    onBackground = Palette.TextHi,
    surface = Palette.Surface,
    onSurface = Palette.TextHi,
    surfaceVariant = Palette.Surface2,
    onSurfaceVariant = Palette.TextLo,
    outline = Palette.Outline,
    error = Palette.Error,
)

@Composable
fun DoppelTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Typography(), content = content)
}

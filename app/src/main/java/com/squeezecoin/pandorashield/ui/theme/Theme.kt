package com.squeezecoin.pandorashield.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Ink = Color(0xFF0B0E12)
val Panel = Color(0xFF151A22)
val PanelAlt = Color(0xFF1C2330)
val Lemon = Color(0xFFF4E04D)
val LemonDim = Color(0xFFC9B83A)
val Cream = Color(0xFFF4F1DE)
val Mute = Color(0xFF9AA3B2)
val PassGreen = Color(0xFF51CF66)
val HoldAmber = Color(0xFFFFA94D)
val BlockRed = Color(0xFFFF5C5C)

private val Scheme = darkColorScheme(
    primary = Lemon,
    onPrimary = Color(0xFF1A1600),
    secondary = LemonDim,
    onSecondary = Color(0xFF1A1600),
    background = Ink,
    onBackground = Cream,
    surface = Panel,
    onSurface = Cream,
    surfaceVariant = PanelAlt,
    onSurfaceVariant = Mute,
    error = BlockRed,
    outline = Color(0xFF2A3344),
)

@Composable
fun PandoraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}

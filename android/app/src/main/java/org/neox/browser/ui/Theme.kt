package org.neox.browser.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** NEOX's "Midnight Glass" look: deep navy, a violet-to-cyan accent, soft rounded glass panels. */
object Neox {
    val Night = Color(0xFF0B0F1A)
    val Panel = Color(0xFF141A2A)
    val PanelHigh = Color(0xFF1C2338)
    val Line = Color(0xFF2A3350)
    val Text = Color(0xFFE8ECF8)
    val Muted = Color(0xFF9AA3BF)
    val Violet = Color(0xFF8B7CFF)
    val Cyan = Color(0xFF4FD1E8)
    val Good = Color(0xFF4ADE9B)
    val Warn = Color(0xFFFFC857)
    val Bad = Color(0xFFFF6B7A)
    val Private = Color(0xFFB06CFF)
}

private val colors = darkColorScheme(
    primary = Neox.Violet,
    onPrimary = Color(0xFF0B0F1A),
    secondary = Neox.Cyan,
    onSecondary = Color(0xFF0B0F1A),
    background = Neox.Night,
    onBackground = Neox.Text,
    surface = Neox.Panel,
    onSurface = Neox.Text,
    surfaceVariant = Neox.PanelHigh,
    onSurfaceVariant = Neox.Muted,
    surfaceContainer = Neox.Panel,
    surfaceContainerHigh = Neox.PanelHigh,
    surfaceContainerLow = Neox.Night,
    outline = Neox.Line,
    error = Neox.Bad,
)

private val shapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
)

@Composable
fun NeoxTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, shapes = shapes, content = content)
}

package app.vokadr.editor.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Vokadr palette: warm coral + mint on a blue-black "ink" background. */
object Vk {
    val Ink = Color(0xFF111619)
    val Panel = Color(0xFF1A2226)
    val PanelHigh = Color(0xFF243036)
    val Line = Color(0xFF33424A)
    val Coral = Color(0xFFFF6B4A)
    val Mint = Color(0xFF4FD1B0)
    val Sand = Color(0xFFF4E9DA)
    val Muted = Color(0xFF8FA1A8)
    val CutTint = Color(0x99FF6B4A)
}

private val scheme = darkColorScheme(
    primary = Vk.Coral,
    onPrimary = Vk.Ink,
    secondary = Vk.Mint,
    onSecondary = Vk.Ink,
    background = Vk.Ink,
    onBackground = Vk.Sand,
    surface = Vk.Panel,
    onSurface = Vk.Sand,
    surfaceVariant = Vk.PanelHigh,
    onSurfaceVariant = Vk.Muted,
    outline = Vk.Line,
)

@Composable
fun VokadrTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

package app.bedsync.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// A dark palette: the app is mostly used in a bedroom, often with the lights off.
val Connected = Color(0xFF4ADE80)
val Waiting = Color(0xFFFBBF24)
val Offline = Color(0xFF8A93B2)
val StopRed = Color(0xFFE5484D)
val StopRedPressed = Color(0xFFB8373B)

private val colors = darkColorScheme(
    primary = Color(0xFF8EA8FF),
    onPrimary = Color(0xFF0B1230),
    primaryContainer = Color(0xFF2C3D7A),
    onPrimaryContainer = Color(0xFFDDE4FF),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF00201C),
    secondaryContainer = Color(0xFF134E48),
    onSecondaryContainer = Color(0xFFCCFBF1),
    background = Color(0xFF0D1120),
    onBackground = Color(0xFFE4E7F2),
    surface = Color(0xFF0D1120),
    onSurface = Color(0xFFE4E7F2),
    surfaceVariant = Color(0xFF222943),
    onSurfaceVariant = Color(0xFFB4BAD0),
    surfaceContainerLowest = Color(0xFF0A0E1A),
    surfaceContainerLow = Color(0xFF141a2e),
    surfaceContainer = Color(0xFF181F36),
    surfaceContainerHigh = Color(0xFF1F2742),
    surfaceContainerHighest = Color(0xFF28314F),
    outline = Color(0xFF4A5375),
    outlineVariant = Color(0xFF323A58),
    error = StopRed,
)

@Composable
fun BedSyncTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}

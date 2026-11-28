package app.x360pocket.presentation.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val XboxGreen = Color(0xFF107C10)
val XboxGreenBright = Color(0xFF52D152)
private val Background = Color(0xFF0D100E)
private val Surface = Color(0xFF151A17)
private val SurfaceHigh = Color(0xFF1E2521)

private val DarkScheme = darkColorScheme(
    primary = XboxGreenBright,
    onPrimary = Color.Black,
    primaryContainer = XboxGreen,
    onPrimaryContainer = Color.White,
    background = Background,
    onBackground = Color(0xFFE6EBE7),
    surface = Surface,
    onSurface = Color(0xFFE6EBE7),
    surfaceVariant = SurfaceHigh,
    onSurfaceVariant = Color(0xFFA9B4AC),
    error = Color(0xFFFF6B6B),
)

@Composable
fun X360Theme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkScheme, content = content)
}

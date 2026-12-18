package canner.andpy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtime = PythonRuntime(applicationContext)
        setContent {
            AndPyTheme {
                AndPyApp(runtime)
            }
        }
    }
}

private val AndPyColors = darkColorScheme(
    primary = Color(0xFF7AA2F7),
    onPrimary = Color(0xFF08101F),
    secondary = Color(0xFF9ECE6A),
    onSecondary = Color(0xFF0A1405),
    background = Color(0xFF0E1116),
    onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF11161D),
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF1B2230),
    onSurfaceVariant = Color(0xFFB0BAC5),
    outline = Color(0xFF334155),
    error = Color(0xFFF7768E)
)

@Composable
fun AndPyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AndPyColors,
        content = content
    )
}

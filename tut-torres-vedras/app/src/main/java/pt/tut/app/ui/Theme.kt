package pt.tut.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFFC62828), onPrimary = Color.White,
    secondary = Color(0xFF1565C0), tertiary = Color(0xFF2E7D32),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFEF9A9A), onPrimary = Color(0xFF5F0000),
    secondary = Color(0xFF90CAF9), tertiary = Color(0xFFA5D6A7),
)

@Composable
fun TutTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

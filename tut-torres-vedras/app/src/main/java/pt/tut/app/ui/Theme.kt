package pt.tut.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/* Tema "cidade ao pôr do sol": noite roxa, rosa e laranja neon, ciano. */
object Neon {
    val Night = Color(0xFF120A24)
    val Surface = Color(0xFF1D1235)
    val SurfaceHigh = Color(0xFF2A1A4A)
    val Pink = Color(0xFFFF2E88)
    val Orange = Color(0xFFFF8A00)
    val Purple = Color(0xFF7B2FF7)
    val Cyan = Color(0xFF00E5FF)
    val Gold = Color(0xFFFFC94D)
    val Text = Color(0xFFF4ECFF)
    val Muted = Color(0xFFB8A8D9)

    val Sunset = Brush.horizontalGradient(listOf(Purple, Pink, Orange))
    val SunsetVertical = Brush.verticalGradient(listOf(Color(0xFF2B0F4F), Color(0xFF7A1D5C), Color(0xFFB8442C)))
}

private val Scheme = darkColorScheme(
    primary = Neon.Pink, onPrimary = Color.White,
    primaryContainer = Color(0xFF4A1240), onPrimaryContainer = Color(0xFFFFD6EC),
    secondary = Neon.Cyan, onSecondary = Color(0xFF00242B),
    secondaryContainer = Color(0xFF0E3445), onSecondaryContainer = Color(0xFFCCF7FF),
    tertiary = Neon.Gold, onTertiary = Color(0xFF2B1A00),
    background = Neon.Night, onBackground = Neon.Text,
    surface = Neon.Surface, onSurface = Neon.Text,
    surfaceVariant = Neon.SurfaceHigh, onSurfaceVariant = Neon.Muted,
    surfaceContainer = Neon.Surface, surfaceContainerLow = Neon.Surface, surfaceContainerHigh = Neon.SurfaceHigh,
    surfaceContainerHighest = Neon.SurfaceHigh,
    outline = Color(0xFF6C5A92),
    error = Color(0xFFFF5370), errorContainer = Color(0xFF5C1022), onErrorContainer = Color(0xFFFFD9DF),
)

private val Base = Typography()
/** Títulos em itálico e muito carregados, ao estilo de jogo. */
private val GameStyle = TextStyle(fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic)
private val Type = Base.copy(
    headlineLarge = Base.headlineLarge.merge(GameStyle).copy(letterSpacing = 1.sp),
    headlineMedium = Base.headlineMedium.merge(GameStyle),
    headlineSmall = Base.headlineSmall.merge(GameStyle),
    titleLarge = Base.titleLarge.merge(GameStyle),
)

@Composable
fun TutTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Type, content = content)
}

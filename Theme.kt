package ai.janu.app.ui

import ai.janu.app.engine.JanuSettings
import ai.janu.app.services
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

object Janu {
    val Void = Color(0xFF07070D)
    val Ink = Color(0xFF0E0F1C)
    val Raised = Color(0xFF171932)
    val Line = Color(0xFF26294A)
    val Violet = Color(0xFF7C5CFF)
    val Azure = Color(0xFF3D7BFF)
    val Cyan = Color(0xFF27E1FF)
    val Text = Color(0xFFEDEFF8)
    val Mist = Color(0xFF9AA1BD)
    val Alert = Color(0xFFFF6B8A)
    val Ok = Color(0xFF4FE3B0)
}

private val DarkScheme = darkColorScheme(
    primary = Janu.Violet, onPrimary = Color.White, secondary = Janu.Azure, tertiary = Janu.Cyan,
    background = Janu.Void, onBackground = Janu.Text, surface = Janu.Ink, onSurface = Janu.Text,
    surfaceVariant = Janu.Raised, onSurfaceVariant = Janu.Mist, outline = Janu.Line, error = Janu.Alert,
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF5B3FE0), onPrimary = Color.White, secondary = Color(0xFF2A5FD8), tertiary = Color(0xFF0B8FA8),
    background = Color(0xFFF6F7FB), onBackground = Color(0xFF12142A), surface = Color.White, onSurface = Color(0xFF12142A),
    surfaceVariant = Color(0xFFE9EBF6), onSurfaceVariant = Color(0xFF555B7A), outline = Color(0xFFCDD1E6), error = Color(0xFFC0264A),
)

// One family, weight and size carry the hierarchy. Light weights at large sizes give the "instrument" feel.
private val JanuType = Typography(
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Light, fontSize = 28.sp, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 22.sp, letterSpacing = 0.2.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 16.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.3.sp),
)

@Composable
fun JanuTheme(content: @Composable () -> Unit) {
    val st by LocalContext.current.services.settings.flow.collectAsStateWithLifecycle(JanuSettings())
    val dark = when (st.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, typography = JanuType, content = content)
}

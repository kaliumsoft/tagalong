package cl.bartsch.tagalong

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Neutral surfaces with one blue accent (the camera's "scan" colour) and a green tertiary used only
// for "connected / saved" states. Every text/background pair here is >= 4.5:1.
internal val TagalongDarkScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF6EA8FE), onPrimary = Color(0xFF0B1B33),
    primaryContainer = Color(0xFF1D3A66), onPrimaryContainer = Color(0xFFD6E6FF),
    secondary = Color(0xFFB4C2D6), onSecondary = Color(0xFF1A2433),
    secondaryContainer = Color(0xFF2B3646), onSecondaryContainer = Color(0xFFDCE4F0),
    tertiary = Color(0xFF7EE2A8), onTertiary = Color(0xFF00210F),
    tertiaryContainer = Color(0xFF0F3D26), onTertiaryContainer = Color(0xFFB9F5D0),
    error = Color(0xFFFF8A80), onError = Color(0xFF3A0A06),
    errorContainer = Color(0xFF5C1A14), onErrorContainer = Color(0xFFFFDAD5),
    background = Color(0xFF0E1116), onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF161B22), onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF1F2630), onSurfaceVariant = Color(0xFFA9B4C2),
    outline = Color(0xFF5A6474), outlineVariant = Color(0xFF2C3440),
)

internal val TagalongLightScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF1F5FD6), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE8FF), onPrimaryContainer = Color(0xFF0B2A66),
    secondary = Color(0xFF4B5563), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3E8F0), onSecondaryContainer = Color(0xFF1B2330),
    tertiary = Color(0xFF137A43), onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCDEFD9), onTertiaryContainer = Color(0xFF062E17),
    error = Color(0xFFB42318), onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFDE4E1), onErrorContainer = Color(0xFF55120C),
    background = Color(0xFFF6F8FA), onBackground = Color(0xFF111827),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFEEF1F5), onSurfaceVariant = Color(0xFF4B5563),
    outline = Color(0xFF8A94A3), outlineVariant = Color(0xFFD5DBE3),
)

private val TagalongShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
)

/** App theme: follows the system light/dark setting. */
@Composable
fun TagalongTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) TagalongDarkScheme else TagalongLightScheme,
        shapes = TagalongShapes,
        content = content,
    )
}

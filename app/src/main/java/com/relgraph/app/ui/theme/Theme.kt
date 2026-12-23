package com.relgraph.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

val TealPrimary = Color(0xFF0E7C7B)
val TealBright = Color(0xFF64DFDF)
val IndigoAccent = Color(0xFF4F5D95)
val IndigoSoft = Color(0xFFA5B4FC)

private val RelGraphDarkColors = darkColorScheme(
    primary = TealBright,
    onPrimary = Color(0xFF062C2C),
    primaryContainer = Color(0xFF10494A),
    onPrimaryContainer = Color(0xFFB5F5F5),
    secondary = IndigoSoft,
    onSecondary = Color(0xFF1D254B),
    secondaryContainer = Color(0xFF333E6E),
    onSecondaryContainer = Color(0xFFE0E6FF),
    tertiary = Color(0xFF80ED99),
    onTertiary = Color(0xFF0A3316),
    background = Color(0xFF0D1418),
    onBackground = Color(0xFFE4ECEF),
    surface = Color(0xFF121C22),
    onSurface = Color(0xFFE4ECEF),
    surfaceVariant = Color(0xFF1C2B33),
    onSurfaceVariant = Color(0xFFACC0C9),
    outline = Color(0xFF405661),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005)
)

private val RelGraphLightColors = lightColorScheme(
    primary = TealPrimary,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC4F1EE),
    onPrimaryContainer = Color(0xFF00201F),
    secondary = IndigoAccent,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDEE3FF),
    onSecondaryContainer = Color(0xFF0E1B4D),
    tertiary = Color(0xFF2D6A4F),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF6F9FA),
    onBackground = Color(0xFF141E22),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF141E22),
    surfaceVariant = Color(0xFFE6EEF1),
    onSurfaceVariant = Color(0xFF42545C),
    outline = Color(0xFF72868F),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF)
)

@Composable
fun RelGraphTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> RelGraphDarkColors
        else -> RelGraphLightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}

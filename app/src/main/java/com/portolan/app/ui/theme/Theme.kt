package com.portolan.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF0D3B66),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF3A6EA5),
    onSecondary = Color(0xFFFFFFFF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9CC4F0),
    onPrimary = Color(0xFF0D3B66),
    secondary = Color(0xFFB4CDE8),
    onSecondary = Color(0xFF1B2F45),
)

/**
 * Field night mode: black surfaces and deep red accents, so nothing on screen is bright. The
 * red multiply overlay drawn over the whole activity (MainActivity) tints the rest.
 */
private val NightColors = darkColorScheme(
    primary = Color(0xFFCC4444),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF3A0A0A),
    onPrimaryContainer = Color(0xFFCC6666),
    secondary = Color(0xFFAA5555),
    onSecondary = Color(0xFF000000),
    secondaryContainer = Color(0xFF2A0A0A),
    onSecondaryContainer = Color(0xFFBB6666),
    background = Color(0xFF000000),
    onBackground = Color(0xFFB35A5A),
    surface = Color(0xFF0A0505),
    onSurface = Color(0xFFB35A5A),
    surfaceVariant = Color(0xFF1A0A0A),
    onSurfaceVariant = Color(0xFF994D4D),
    outline = Color(0xFF663333),
)

/**
 * The app theme. [nightMode] is the red/black field night mode and wins over [darkTheme].
 */
@Composable
fun PortolanTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    nightMode: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = when {
        nightMode -> NightColors
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, content = content)
}

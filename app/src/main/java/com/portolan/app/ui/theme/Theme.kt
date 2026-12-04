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
 * The app theme. [nightMode] is the red/black field night mode; it is accepted now and
 * given its own colour scheme in Phase 8. Until then it falls back to the dark scheme.
 */
@Composable
fun PortolanTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    nightMode: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme || nightMode) DarkColors else LightColors
    MaterialTheme(colorScheme = colors, content = content)
}

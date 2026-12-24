package com.shumer.revue.android

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The colours that carry meaning and that Material has no role for: how a pull request stands and
 * how its checks ended. They are GitHub's own, so a state reads the same here as on the site, and
 * each has a light and a dark tone because one tone is not readable on both grounds.
 */
@Immutable
data class StateColors(
    val open: Color,
    val merged: Color,
    val closed: Color,
    val draft: Color,
    val pending: Color,
)

private val lightStates = StateColors(
    open = Color(0xFF1A7F37),
    merged = Color(0xFF8250DF),
    closed = Color(0xFFCF222E),
    draft = Color(0xFF59636E),
    pending = Color(0xFF9A6700),
)

private val darkStates = StateColors(
    open = Color(0xFF3FB950),
    merged = Color(0xFFAB7DF8),
    closed = Color(0xFFF85149),
    draft = Color(0xFF9198A1),
    pending = Color(0xFFD29922),
)

val LocalStateColors = staticCompositionLocalOf { lightStates }

private val lightScheme = lightColorScheme(
    primary = Color(0xFF0969DA),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDF4FF),
    onPrimaryContainer = Color(0xFF0A3069),
    secondaryContainer = Color(0xFFDDF4FF),
    onSecondaryContainer = Color(0xFF0A3069),
    background = Color.White,
    onBackground = Color(0xFF1F2328),
    surface = Color.White,
    onSurface = Color(0xFF1F2328),
    surfaceVariant = Color(0xFFF6F8FA),
    onSurfaceVariant = Color(0xFF59636E),
    surfaceContainer = Color(0xFFF6F8FA),
    surfaceContainerLow = Color(0xFFF6F8FA),
    surfaceContainerHigh = Color(0xFFEFF2F5),
    surfaceContainerHighest = Color(0xFFE6EAEF),
    outline = Color(0xFF8C959F),
    outlineVariant = Color(0xFFD1D9E0),
    error = Color(0xFFCF222E),
    errorContainer = Color(0xFFFFEBE9),
    onErrorContainer = Color(0xFF82071E),
    tertiaryContainer = Color(0xFFFFF8C5),
    onTertiaryContainer = Color(0xFF4D2D00),
)

private val darkScheme = darkColorScheme(
    primary = Color(0xFF58A6FF),
    onPrimary = Color(0xFF0D1117),
    primaryContainer = Color(0xFF12305A),
    onPrimaryContainer = Color(0xFFCAE8FF),
    secondaryContainer = Color(0xFF12305A),
    onSecondaryContainer = Color(0xFFCAE8FF),
    background = Color(0xFF0D1117),
    onBackground = Color(0xFFF0F6FC),
    surface = Color(0xFF0D1117),
    onSurface = Color(0xFFF0F6FC),
    surfaceVariant = Color(0xFF151B23),
    onSurfaceVariant = Color(0xFF9198A1),
    surfaceContainer = Color(0xFF151B23),
    surfaceContainerLow = Color(0xFF151B23),
    surfaceContainerHigh = Color(0xFF212830),
    surfaceContainerHighest = Color(0xFF262C36),
    outline = Color(0xFF656C76),
    outlineVariant = Color(0xFF3D444D),
    error = Color(0xFFF85149),
    errorContainer = Color(0xFF4C1F21),
    onErrorContainer = Color(0xFFFFDCD7),
    tertiaryContainer = Color(0xFF3A2D12),
    onTertiaryContainer = Color(0xFFF2CC60),
)

/** Follows the device between light and dark. */
@Composable
fun RevueTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalStateColors provides if (dark) darkStates else lightStates) {
        MaterialTheme(colorScheme = if (dark) darkScheme else lightScheme, content = content)
    }
}

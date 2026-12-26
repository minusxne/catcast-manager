package dev.minusone.catcast.manager.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Pastel red; catcast, the player, is the same in blue. Errors are amber, since red wouldn't stand out here.
private val dark = darkColorScheme(
    primary = Color(0xFFF5A9A5), onPrimary = Color(0xFF45191A),
    primaryContainer = Color(0xFF4F2C2C), onPrimaryContainer = Color(0xFFFCDEDB),
    secondary = Color(0xFFF5A9A5), onSecondary = Color(0xFF45191A),
    secondaryContainer = Color(0xFF4F2C2C), onSecondaryContainer = Color(0xFFFCDEDB),
    background = Color(0xFF171213), onBackground = Color(0xFFF0E7E7),
    surface = Color(0xFF171213), onSurface = Color(0xFFF0E7E7), onSurfaceVariant = Color(0xFFB0A0A0),
    surfaceContainerLowest = Color(0xFF120D0E), surfaceContainerLow = Color(0xFF1E1718), surfaceContainer = Color(0xFF251C1D),
    surfaceContainerHigh = Color(0xFF302627), surfaceContainerHighest = Color(0xFF3B3031),
    outline = Color(0xFF807071), outlineVariant = Color(0xFF362A2B),
    error = Color(0xFFFFB870), onError = Color(0xFF452600), errorContainer = Color(0xFF40301C), onErrorContainer = Color(0xFFFFDDB8),
)

private val light = lightColorScheme(
    primary = Color(0xFFB34C4A), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFBDEDC), onPrimaryContainer = Color(0xFF5A1A1B),
    secondary = Color(0xFFB34C4A), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFBDEDC), onSecondaryContainer = Color(0xFF5A1A1B),
    background = Color(0xFFFCF5F5), onBackground = Color(0xFF221A1A),
    surface = Color(0xFFFCF5F5), onSurface = Color(0xFF221A1A), onSurfaceVariant = Color(0xFF6E5C5C),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFFFFFFF), surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFAEDEC), surfaceContainerHighest = Color(0xFFF0E3E3),
    outline = Color(0xFF9A8787), outlineVariant = Color(0xFFEDE1E1),
    error = Color(0xFF955800), onError = Color(0xFFFFFFFF), errorContainer = Color(0xFFFFE7C7), onErrorContainer = Color(0xFF4A2A00),
)

@Composable
fun CatcastTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, content = content)

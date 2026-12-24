package com.codexbar.android.ui.theme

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

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF2F5D62),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCDE7EA),
    onPrimaryContainer = Color(0xFF0B2A2D),
    secondary = Color(0xFF4F6165),
    secondaryContainer = Color(0xFFDCE6E8),
    onSecondaryContainer = Color(0xFF1C2B2E),
    tertiary = Color(0xFF7A5230),
    background = Color(0xFFF6F8F8),
    surface = Color(0xFFF6F8F8),
    onSurface = Color(0xFF181C1D),
    onSurfaceVariant = Color(0xFF50595B),
    surfaceVariant = Color(0xFFDDE4E5),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEFF3F3),
    surfaceContainerHigh = Color(0xFFE9EEEE),
    surfaceContainerHighest = Color(0xFFE2E8E9),
    outline = Color(0xFF7C8688),
    outlineVariant = Color(0xFFCBD3D4)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFA5CED3),
    onPrimary = Color(0xFF06373C),
    primaryContainer = Color(0xFF234A4F),
    onPrimaryContainer = Color(0xFFCDE7EA),
    secondary = Color(0xFFB7C9CD),
    secondaryContainer = Color(0xFF364548),
    onSecondaryContainer = Color(0xFFD7E5E8),
    tertiary = Color(0xFFE9BE97),
    background = Color(0xFF101415),
    surface = Color(0xFF101415),
    onSurface = Color(0xFFE1E5E6),
    onSurfaceVariant = Color(0xFFB4BDBF),
    surfaceVariant = Color(0xFF394143),
    surfaceContainerLowest = Color(0xFF0B0F10),
    surfaceContainerLow = Color(0xFF191E1F),
    surfaceContainer = Color(0xFF1D2324),
    surfaceContainerHigh = Color(0xFF272D2E),
    surfaceContainerHighest = Color(0xFF323839),
    errorContainer = Color(0xFF4F2320),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF869092),
    outlineVariant = Color(0xFF394143)
)

/** Follows the wallpaper colors on Android 12 and later. */
@Composable
fun CodexBarTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}

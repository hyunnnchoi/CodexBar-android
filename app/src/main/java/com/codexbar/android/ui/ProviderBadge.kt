package com.codexbar.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.codexbar.android.ui.format.providerIcon

/** The mark of a service on a tint of its own color. */
@Composable
fun ProviderBadge(id: String, accentColor: Long?, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val accent = accentOnSurface(accentColor)
    Box(
        modifier = modifier
            .size(size)
            .background(accent.copy(alpha = 0.16f), RoundedCornerShape(size * 0.3f)),
        contentAlignment = Alignment.Center
    ) {
        // The name stands next to it, so the mark itself is not read aloud.
        Icon(painterResource(providerIcon(id)), contentDescription = null, tint = accent, modifier = Modifier.size(size * 0.55f))
    }
}

/**
 * A brand color adjusted so that it stands out from the current surface. Some brands use near-white or
 * near-black, which would vanish in one of the two themes.
 */
@Composable
fun accentOnSurface(accentColor: Long?): Color {
    val accent = accentColor?.let { Color(it).copy(alpha = 1f) } ?: MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surfaceContainerLow.compositeOver(MaterialTheme.colorScheme.surface)
    val towards = MaterialTheme.colorScheme.onSurface
    return generateSequence(0f) { it + 0.1f }
        .takeWhile { it <= 1f }
        .map { lerp(accent, towards, it) }
        .firstOrNull { contrast(it, surface) >= 3f }
        ?: towards
}

private fun contrast(a: Color, b: Color): Float {
    val lighter = maxOf(a.luminance(), b.luminance())
    val darker = minOf(a.luminance(), b.luminance())
    return (lighter + 0.05f) / (darker + 0.05f)
}

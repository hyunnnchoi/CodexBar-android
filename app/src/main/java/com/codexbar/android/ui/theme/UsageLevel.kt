package com.codexbar.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/** How close a limit is. The colors are readable as text (4.5:1) on the surfaces of their theme. */
enum class UsageLevel(val light: Long, val dark: Long) {
    UNKNOWN(0xFF5F6368, 0xFFB0B3B8),
    PLENTY(0xFF1B6E3C, 0xFF81D99B),
    LOW(0xFF8A5100, 0xFFFFB95C),
    CRITICAL(0xFFB3261E, 0xFFFFB4AB)
}

fun usageLevel(usedFraction: Double?): UsageLevel = when {
    usedFraction == null -> UsageLevel.UNKNOWN
    usedFraction >= 0.90 -> UsageLevel.CRITICAL
    usedFraction >= 0.70 -> UsageLevel.LOW
    else -> UsageLevel.PLENTY
}

@Composable
fun UsageLevel.color(): Color =
    Color(if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) light else dark)

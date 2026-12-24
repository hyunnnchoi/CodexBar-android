package com.codexbar.android.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A bar filled with what is left.
 *
 * @param left 0–1, or null when unknown, which leaves the track empty.
 * @param timeLeft 0–1; draws a mark. Fill beyond the mark means usage is slower than time passes.
 */
@Composable
fun UsageGauge(
    left: Float?,
    color: Color,
    modifier: Modifier = Modifier,
    timeLeft: Float? = null,
    height: Dp = 8.dp
) {
    val fill by animateFloatAsState(left?.coerceIn(0f, 1f) ?: 0f, label = "gauge")
    val track = MaterialTheme.colorScheme.surfaceVariant
    val mark = MaterialTheme.colorScheme.onSurface
    val markGap = MaterialTheme.colorScheme.surfaceContainerLow
    Canvas(modifier.fillMaxWidth().height(height)) {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = radius)
        if (fill > 0f) {
            // Never narrower than it is high, so that "almost nothing" stays visible.
            val width = (size.width * fill).coerceAtLeast(size.height)
            drawRoundRect(color, size = Size(width, size.height), cornerRadius = radius)
        }
        if (left != null && timeLeft != null) {
            val width = 2.dp.toPx()
            val x = (size.width * timeLeft.coerceIn(0f, 1f)).coerceIn(size.height, size.width - size.height)
            drawRect(markGap, Offset(x - width * 1.5f, 0f), Size(width * 3, size.height))
            drawRect(mark, Offset(x - width / 2, 0f), Size(width, size.height))
        }
    }
}

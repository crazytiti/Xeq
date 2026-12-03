package com.xeq.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

@Composable
fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary)
            Box(Modifier.height(10.dp)) {}
            content()
        }
    }
}

@Composable
fun ValueLabel(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary)
    }
}

/**
 * Vertical slider for the EQ bands. Tap anywhere to set the value, drag to move it, double tap to
 * return that band to 0 dB. Values snap to 0.5 dB so a finger does not make them jitter.
 */
@Composable
fun VerticalSlider(
    value: Float,
    onValue: (Float) -> Unit,
    range: ClosedRange<Float>,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    var sizePx by remember { mutableStateOf(IntSize.Zero) }
    var lastRelease by remember { mutableStateOf(0L) }

    fun valueAt(y: Float): Float {
        val h = sizePx.height.toFloat()
        if (h <= 0f) return value
        val t = (y / h).coerceIn(0f, 1f)
        val raw = range.endInclusive - t * (range.endInclusive - range.start)
        return ((raw * 2f).toInt() / 2f).coerceIn(range.start, range.endInclusive)
    }

    Box(
        modifier = modifier
            .width(46.dp)
            .height(140.dp)
            .background(
                if (value != 0f) accent.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(10.dp),
            )
            .onSizeChanged { sizePx = it }
            .pointerInput(range) {
                awaitPointerEventScope {
                    while (true) {
                        // Initial pass: consuming here happens before the parent scrollable sees the
                        // event, so the page cannot scroll while a band is being dragged.
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.pressed) {
                            change.consume()
                            onValue(valueAt(change.position.y))
                        } else if (event.changes.any { it.previousPressed && !it.pressed }) {
                            val now = System.currentTimeMillis()
                            if (now - lastRelease < 350) onValue(0f)
                            lastRelease = now
                        }
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val h = size.height
            val t = ((range.endInclusive - value) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
            val cy = t * h

            // 0 dB reference line.
            drawLine(
                Color(0xFF3C4548),
                Offset(0f, h / 2f),
                Offset(size.width, h / 2f),
                1f,
            )
            drawLine(accent.copy(alpha = 0.35f), Offset(0f, cy), Offset(size.width, cy), 2f)
            drawLine(accent, Offset(size.width / 2f, cy), Offset(size.width / 2f, h), 3f)
            drawCircle(accent, radius = 11f, center = Offset(size.width / 2f, cy))
        }
    }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .padding(3.dp)
            .background(
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                shape,
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

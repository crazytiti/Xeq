package com.xeq.app.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.xeq.app.model.UI_BAND_FREQS
import kotlin.math.ln
import kotlin.math.sqrt

private const val F_MIN = 20f
private const val F_MAX = 20000f
private const val DB_MAX = 12f

private fun xFor(freqHz: Float, width: Float) =
    (ln(freqHz / F_MIN) / ln(F_MAX / F_MIN)) * width

private fun yFor(db: Float, height: Float) =
    height / 2f - (db / DB_MAX) * (height / 2f * 0.86f)

private fun dbFromY(y: Float, height: Float) =
    ((height / 2f - y) / (height / 2f * 0.86f)).coerceIn(-DB_MAX, DB_MAX)

private fun dist(dx: Float, dy: Float) = sqrt(dx * dx + dy * dy)

/**
 * Interactive response curve: drag a point to change its band.
 *
 * `freqs` are the frequencies actually used by the effect (the device band frequencies when the
 * device gives exactly 10 bands, otherwise the UI control points). `overlay` is the curve the
 * effect really applies, including bass boost and loudness, drawn as a second line.
 */
@Composable
fun EqGraph(
    gains: List<Float>,
    onGain: (Int, Float) -> Unit,
    accent: Color,
    freqs: List<Int> = UI_BAND_FREQS.toList(),
    overlay: List<Float>? = null,
    modifier: Modifier = Modifier,
) {
    var sizePx by remember { mutableStateOf(IntSize.Zero) }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(220.dp)
            .onSizeChanged { sizePx = it }
            .pointerInput(gains, freqs, sizePx) {
                awaitPointerEventScope {
                    while (true) {
                        // Initial pass, so the page does not scroll while a point is dragged.
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        if (!change.pressed) continue
                        val w = sizePx.width.toFloat()
                        val h = sizePx.height.toFloat()
                        if (w <= 0f || h <= 0f) continue

                        val idx = gains.indices.minByOrNull { i ->
                            dist(
                                change.position.x - xFor(freqs[i].toFloat(), w),
                                change.position.y - yFor(gains[i], h),
                            )
                        } ?: continue

                        val d = dist(
                            change.position.x - xFor(freqs[idx].toFloat(), w),
                            change.position.y - yFor(gains[idx], h),
                        )
                        if (d < 110f) {
                            change.consume()
                            onGain(idx, dbFromY(change.position.y, h))
                        }
                    }
                }
            }
    ) {
        val w = size.width
        val h = size.height
        val grid = Color(0xFF3C4548)
        val text = Paint().apply {
            color = android.graphics.Color.parseColor("#B7BEC0")
            textSize = 22f
            textAlign = Paint.Align.CENTER
        }

        // Octave grid.
        var f = 31f
        while (f <= F_MAX) {
            val x = xFor(f, w)
            drawLine(grid.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, h), 1f)
            f *= 2f
        }
        drawLine(grid, Offset(0f, h / 2f), Offset(w, h / 2f), 1.5f)

        if (gains.isNotEmpty()) {
            // Curve the user controls.
            val path = Path()
            path.moveTo(0f, yFor(gains.first(), h))
            for (i in gains.indices) {
                path.lineTo(xFor(freqs[i].toFloat(), w), yFor(gains[i], h))
            }
            path.lineTo(w, yFor(gains.last(), h))
            drawPath(path, accent, alpha = 0.9f)

            // Fill under the curve.
            val fill = Path().apply { addPath(path) }
            fill.lineTo(w, h / 2f)
            fill.lineTo(0f, h / 2f)
            fill.close()
            drawPath(fill, accent.copy(alpha = 0.14f))

            // Curve the effect really applies (bass boost + loudness included).
            if (overlay != null && overlay.size == gains.size) {
                val extra = Color(0xFFE0A458)
                var px = 0f
                var py = yFor(overlay.first(), h)
                for (i in overlay.indices) {
                    val x = xFor(freqs[i].toFloat(), w)
                    val y = yFor(overlay[i], h)
                    drawLine(extra, Offset(px, py), Offset(x, y), 2.5f)
                    px = x
                    py = y
                }
                drawLine(extra, Offset(px, py), Offset(w, py), 2.5f)
            }

            // Control points.
            for (i in gains.indices) {
                val c = Offset(xFor(freqs[i].toFloat(), w), yFor(gains[i], h))
                drawCircle(accent, radius = 9f, center = c)
            }

            // Frequency labels.
            for (i in freqs.indices) {
                val x = xFor(freqs[i].toFloat(), w)
                drawContext.canvas.nativeCanvas.drawText(
                    if (freqs[i] >= 1000) "${freqs[i] / 1000}k" else "${freqs[i]}",
                    x,
                    h - 10f,
                    text,
                )
            }
        }
    }
}

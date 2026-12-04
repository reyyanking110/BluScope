package dev.bluscope.diagnostics.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.bluscope.diagnostics.core.model.RssiSample

/**
 * Live RSSI trace.
 *
 * Drawn with a fixed dBm axis (-100..-30) rather than auto-scaling to the data, because
 * auto-scaling makes a flat, healthy link look dramatic. A ±1 dB wobble should look flat.
 * The y=0 line is a light grid at the -60/-80 dBm thresholds the diagnostics use.
 */
@Composable
fun RssiSparkline(
    samples: List<RssiSample>,
    modifier: Modifier = Modifier,
    lineColor: Color = Color(0xFF2563EB),
    showThresholds: Boolean = true,
) {
    val description = if (samples.isEmpty()) {
        "Signal chart, no data yet"
    } else {
        "Signal chart, ${samples.size} samples, latest ${samples.last().rssi} dBm"
    }

    Box(modifier = modifier.semantics { contentDescription = description }) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val count = samples.size
            if (count < 2) return@Canvas

            fun yFor(rssi: Int): Float {
                val clamped = rssi.coerceIn(AXIS_MIN, AXIS_MAX).toFloat()
                val fraction = (clamped - AXIS_MIN) / (AXIS_MAX - AXIS_MIN)
                return size.height - fraction * size.height
            }

            if (showThresholds) {
                listOf(-60, -80).forEach { threshold ->
                    val y = yFor(threshold)
                    drawLine(
                        color = lineColor.copy(alpha = 0.12f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1f,
                    )
                }
            }

            val dx = size.width / (count - 1)
            val path = Path()
            samples.forEachIndexed { index, sample ->
                val point = Offset(index * dx, yFor(sample.rssi))
                if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
            }

            // Filled area under the trace for legibility on dark surfaces.
            val fill = Path().apply {
                addPath(path)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(
                path = fill,
                brush = Brush.verticalGradient(
                    colors = listOf(lineColor.copy(alpha = 0.25f), lineColor.copy(alpha = 0f)),
                ),
            )

            drawPath(path = path, color = lineColor, style = Stroke(width = 2.5f))

            // Emphasise the most recent sample.
            val last = samples.last()
            drawCircle(
                color = lineColor,
                radius = 4f,
                center = Offset(size.width, yFor(last.rssi)),
            )
        }
    }
}

private const val AXIS_MIN = -100f
private const val AXIS_MAX = -30f

/** Exposed for tests: proves the axis is fixed rather than data-driven. */
internal fun axisRange(): Pair<Float, Float> = AXIS_MIN to AXIS_MAX

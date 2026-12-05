package com.frequncer.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

/** Min/max peak per column, so a long sound draws fast at any width. */
fun peaks(samples: FloatArray, columns: Int): Array<FloatArray> {
    val mins = FloatArray(columns)
    val maxs = FloatArray(columns)
    if (samples.isEmpty() || columns <= 0) return arrayOf(mins, maxs)
    for (c in 0 until columns) {
        val start = (c.toLong() * samples.size / columns).toInt()
        val end = max(start + 1, ((c + 1).toLong() * samples.size / columns).toInt()).coerceAtMost(samples.size)
        var lo = 0f
        var hi = 0f
        for (i in start until end) {
            lo = min(lo, samples[i])
            hi = max(hi, samples[i])
        }
        mins[c] = lo
        maxs[c] = hi
    }
    return arrayOf(mins, maxs)
}

@Composable
fun Waveform(samples: FloatArray, modifier: Modifier = Modifier, color: Color = Color(0xFF7FD8BE)) {
    // 1000 columns is plenty for a phone screen; recomputed only when the sound changes.
    val p = remember(samples) { peaks(samples, 1000) }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(160.dp)
            .background(Color(0xFF1B1F24)),
    ) {
        val mid = size.height / 2
        val cols = p[0].size
        val step = size.width / cols
        for (c in 0 until cols) {
            val x = c * step
            drawLine(
                color,
                Offset(x, mid - p[1][c] * mid),
                Offset(x, mid - p[0][c] * mid),
                strokeWidth = max(1f, step),
            )
        }
        drawLine(Color(0x55FFFFFF), Offset(0f, mid), Offset(size.width, mid))
    }
}

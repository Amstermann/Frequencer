package com.frequncer.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.size
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Min/max summary of a sound in fixed-size buckets, so drawing stays fast at any zoom:
 * zoomed out we combine buckets, zoomed in we read the raw samples.
 */
class PeakSummary(val samples: FloatArray) {
    val bucketSize = max(1, samples.size / 16_384)
    private val count = (samples.size + bucketSize - 1) / bucketSize
    private val mins = FloatArray(count)
    private val maxs = FloatArray(count)

    init {
        for (b in 0 until count) {
            var lo = 0f
            var hi = 0f
            val end = min(samples.size, (b + 1) * bucketSize)
            for (i in b * bucketSize until end) {
                lo = min(lo, samples[i])
                hi = max(hi, samples[i])
            }
            mins[b] = lo
            maxs[b] = hi
        }
    }

    /** Min and max of samples [from, to). */
    fun range(from: Int, to: Int, out: FloatArray) {
        var lo = 0f
        var hi = 0f
        val a = from.coerceIn(0, samples.size)
        val z = to.coerceIn(a, samples.size)
        if (z - a >= bucketSize * 2) {
            for (b in a / bucketSize until min(count, (z + bucketSize - 1) / bucketSize)) {
                lo = min(lo, mins[b])
                hi = max(hi, maxs[b])
            }
        } else {
            for (i in a until z) {
                lo = min(lo, samples[i])
                hi = max(hi, samples[i])
            }
        }
        out[0] = lo
        out[1] = hi
    }
}

enum class Locator { START, END }

/**
 * Waveform with start/end locators and a playhead.
 * - One finger near a locator drags it; one finger elsewhere scrolls when zoomed in.
 * - Two fingers pinch to zoom and drag to scroll.
 * - A tap (finger down and up without moving) moves the playhead there: [onSeek].
 * Positions are fractions (0..1) of the sound.
 */
@Composable
fun WaveformEditor(
    samples: FloatArray,
    start: Float,
    end: Float,
    playhead: Float,
    chops: List<Chop>,
    onLocatorChange: (Locator, Float) -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    // Called when a flag drag begins and ends (for undo).
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
    // Beat grid and song parts, as fractions of the sound (parts: start, end, colour).
    beats: List<Float> = emptyList(),
    bars: List<Float> = emptyList(),
    parts: List<Triple<Float, Float, Color>> = emptyList(),
    // Height of the wave strip (its width when it is turned on its side with [verticalTrack]).
    thickness: Dp = 180.dp,
) {
    val summary = remember(samples) { PeakSummary(samples) }
    // Visible window: [viewStart, viewStart + 1/zoom]. Reset when the sound changes.
    var zoom by remember(samples) { mutableFloatStateOf(1f) }
    var viewStart by remember(samples) { mutableFloatStateOf(0f) }
    // Allow zooming in until roughly 4 samples fill the screen width per 1000 px.
    val maxZoom = max(1f, samples.size / 250f)
    val grabRadius = with(LocalDensity.current) { 28.dp.toPx() }

    val currentStart by rememberUpdatedState(start)
    val currentEnd by rememberUpdatedState(end)
    val onChange by rememberUpdatedState(onLocatorChange)
    val seek by rememberUpdatedState(onSeek)
    val dragStart by rememberUpdatedState(onDragStart)
    val dragEnd by rememberUpdatedState(onDragEnd)

    fun clampView() {
        viewStart = viewStart.coerceIn(0f, 1f - 1f / zoom)
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(thickness)
            .background(Color(0xFF1B1F24))
            .pointerInput(samples) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val width = size.width.toFloat()
                    fun fracAt(x: Float) = (viewStart + x / width / zoom).coerceIn(0f, 1f)
                    fun xOf(frac: Float) = (frac - viewStart) * zoom * width

                    // Which locator (if any) the finger landed on.
                    val dStart = abs(down.position.x - xOf(currentStart))
                    val dEnd = abs(down.position.x - xOf(currentEnd))
                    var dragging: Locator? = when {
                        min(dStart, dEnd) > grabRadius -> null
                        dStart <= dEnd -> Locator.START
                        else -> Locator.END
                    }

                    // Stays a tap until the finger moves past the touch slop or a second one lands.
                    var isTap = true
                    var dragStarted = false
                    val slop = viewConfiguration.touchSlop

                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size >= 2) isTap = false
                        if (isTap && pressed.size == 1 &&
                            (pressed[0].position - down.position).getDistance() > slop
                        ) isTap = false
                        if (isTap) {
                            pressed.forEach { it.consume() }
                            continue
                        }
                        if (pressed.size >= 2) {
                            dragging = null  // a second finger turns the gesture into zoom
                            val centroid = event.calculateCentroid(useCurrent = true)
                            val anchor = fracAt(centroid.x)
                            zoom = (zoom * event.calculateZoom()).coerceIn(1f, maxZoom)
                            viewStart = anchor - centroid.x / width / zoom
                            viewStart -= event.calculatePan().x / width / zoom
                            clampView()
                            event.changes.forEach { it.consume() }
                        } else if (pressed.size == 1) {
                            val change = pressed[0]
                            val target = dragging
                            if (target != null) {
                                if (!dragStarted) {
                                    dragStarted = true
                                    dragStart()
                                }
                                onChange(target, fracAt(change.position.x))
                            } else {
                                viewStart -= (change.position.x - change.previousPosition.x) / width / zoom
                                clampView()
                            }
                            change.consume()
                        }
                    } while (event.changes.any { it.pressed })
                    if (dragStarted) dragEnd()
                    if (isTap) seek(fracAt(down.position.x))
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val mid = h / 2
        val visible = 1f / zoom
        fun xOf(frac: Float) = (frac - viewStart) / visible * w

        // Waveform: one min/max line per pixel column.
        val out = FloatArray(2)
        val first = viewStart * samples.size
        val perPx = visible * samples.size / w
        val wave = Color(0xFF7FD8BE)
        var x = 0
        while (x < w.toInt()) {
            val from = (first + x * perPx).toInt()
            val to = max(from + 1, (first + (x + 1) * perPx).toInt())
            summary.range(from, to, out)
            drawLine(wave, Offset(x.toFloat(), mid - out[1] * mid), Offset(x.toFloat(), mid - out[0] * mid), 1f)
            x++
        }
        drawLine(Color(0x33FFFFFF), Offset(0f, mid), Offset(w, mid))

        // Beat grid: faint lines on beats, brighter ones on bar starts. Beats are left out
        // when they would be closer than 4 px.
        if (beats.size > 1 && (beats[1] - beats[0]) / visible * w >= 4f) {
            for (b in beats) {
                val bx = xOf(b)
                if (bx in 0f..w) drawLine(Color(0x22FFFFFF), Offset(bx, 0f), Offset(bx, h), 1f)
            }
        }
        for (b in bars) {
            val bx = xOf(b)
            if (bx in 0f..w) drawLine(Color(0x66FFFFFF), Offset(bx, 0f), Offset(bx, h), 1.5f)
        }
        // Song parts: a coloured band along the top.
        val partBand = 6.dp.toPx()
        for ((a, b, color) in parts) {
            val px0 = max(0f, xOf(a))
            val px1 = min(w, xOf(b))
            if (px1 - px0 > 1f) drawRect(color, Offset(px0, 0f), Size(px1 - px0 - 1f, partBand))
        }

        // Found sounds: a coloured band along the bottom and a thin line at each start.
        val band = 8.dp.toPx()
        for (c in chops) {
            val cx0 = xOf(c.start)
            val cx1 = xOf(c.end)
            if (cx1 < 0f || cx0 > w) continue
            val color = Color(c.category.color)
            drawRect(color, Offset(max(0f, cx0), h - band), Size(min(w, cx1) - max(0f, cx0), band))
            if (cx0 >= 0f) drawLine(color.copy(alpha = 0.7f), Offset(cx0, 0f), Offset(cx0, h - band), 1.5f)
        }

        // Dim everything outside the start..end region.
        val shade = Color(0x99000000)
        val xs = xOf(start).coerceIn(0f, w)
        val xe = xOf(end).coerceIn(0f, w)
        if (xs > 0f) drawRect(shade, Offset.Zero, Size(xs, h))
        if (xe < w) drawRect(shade, Offset(xe, 0f), Size(w - xe, h))

        // Locators with a grab handle at the top.
        val handle = 14.dp.toPx()
        fun locator(frac: Float, color: Color) {
            val lx = xOf(frac)
            if (lx < -handle || lx > w + handle) return
            drawLine(color, Offset(lx, 0f), Offset(lx, h), 3f)
            drawRect(color, Offset(lx - handle / 2, 0f), Size(handle, handle))
        }
        locator(start, Color(0xFF4CAF50))
        locator(end, Color(0xFFE53935))

        // Playhead.
        if (playhead >= 0f) {
            val px = xOf(playhead)
            if (px in 0f..w) drawLine(Color.White, Offset(px, 0f), Offset(px, h), 2f)
        }

        // Zoom indicator: where the visible window sits in the whole sound.
        if (zoom > 1.01f) {
            val barY = h - 4.dp.toPx()
            drawLine(Color(0x55FFFFFF), Offset(0f, barY), Offset(w, barY), 4f)
            drawLine(Color.White, Offset(viewStart * w, barY), Offset((viewStart + visible) * w, barY), 4f)
        }
    }
}

/**
 * Turns a left-to-right strip on its side: [length] tall and [thickness] wide, the strip's start
 * at the top. Touches are turned with it, so flags, taps and pinch work the same way.
 */
fun Modifier.verticalTrack(length: Dp, thickness: Dp): Modifier = this
    .size(width = thickness, height = length)
    .layout { measurable, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val p = measurable.measure(Constraints.fixed(h, w))
        layout(w, h) {
            p.placeWithLayer((w - p.width) / 2, (h - p.height) / 2) { rotationZ = 90f }
        }
    }

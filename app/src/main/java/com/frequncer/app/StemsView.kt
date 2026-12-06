package com.frequncer.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** Colour of a stem by its name (the full mix is grey). */
fun stemColour(label: String): Color = when (label) {
    "Drums" -> Color(DrumType.KICK.color)
    "Bass" -> Color(DrumType.TOM.color)
    "Vocals" -> Color(DrumType.CRASH.color)
    "Other" -> Color(DrumType.OTHER.color)
    else -> Color(0xFF8A93A0)
}

/** Loudest sample in each of [n] equal slices of [samples]. */
private fun peaks(samples: FloatArray, n: Int): FloatArray {
    val out = FloatArray(n)
    if (samples.isEmpty()) return out
    val per = (samples.size / n).coerceAtLeast(1)
    for (k in 0 until n) {
        var p = 0f
        var i = k * per
        val stop = minOf(samples.size, i + per)
        while (i < stop) {
            val v = abs(samples[i])
            if (v > p) p = v
            i++
        }
        out[k] = p
    }
    return out
}

/**
 * F3 / T3: the song and its stems side by side, each a wave running top to bottom, with the
 * green and red flags across all of them. Tap a stem to hear and work on it.
 */
@Composable
fun StemColumns(stems: List<Pair<String, Sound>>, current: Sound?, start: Float, end: Float, onPick: (Int) -> Unit) {
    val height = 300.dp
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        stems.forEachIndexed { i, (label, stem) ->
            val colour = stemColour(if (i == 0) "" else label)
            val on = stem === current
            val pk = remember(stem) { peaks(stem.samples, 150) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (i == 0) "Song" else label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = colour, maxLines = 1)
                Canvas(
                    Modifier.fillMaxWidth().height(height)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .then(if (on) Modifier.border(2.dp, colour, RoundedCornerShape(8.dp)) else Modifier)
                        .clickable { onPick(i) },
                ) {
                    val mid = size.width / 2
                    val step = size.height / pk.size
                    for (k in pk.indices) {
                        val a = pk[k].coerceAtMost(1f) * (mid - 2f)
                        drawLine(colour, Offset(mid - a, k * step), Offset(mid + a, k * step), step.coerceAtLeast(1f))
                    }
                    drawLine(Color(0xFF3FB950), Offset(0f, start * size.height), Offset(size.width, start * size.height), 3f)
                    drawLine(Color(0xFFF85149), Offset(0f, end * size.height), Offset(size.width, end * size.height), 3f)
                }
            }
        }
    }
}

/** One channel of the stem mixer: level 0..1.5, mute and solo. */
data class MixChannel(val level: Float = 1f, val mute: Boolean = false, val solo: Boolean = false)

/** Vertical fader: drag up and down, double-tap for 100 %. */
@Composable
private fun Fader(value: Float, colour: Color, onChange: (Float) -> Unit) {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val max = 1.5f
    Box(
        Modifier.width(26.dp).height(110.dp)
            .pointerInput(Unit) {
                detectDragGestures { c, drag ->
                    c.consume()
                    change((current - drag.y / size.height * max).coerceIn(0f, max))
                }
            }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { change(1f) }) },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.width(26.dp).height(110.dp)) {
            val x = size.width / 2
            drawLine(Color(0xFF101216), Offset(x, 0f), Offset(x, size.height), 8f)
            val y = size.height * (1f - current / max)
            drawLine(colour, Offset(x, y), Offset(x, size.height), 8f)
            drawLine(Color.White, Offset(2f, y), Offset(size.width - 2f, y), 10f)
            val unity = size.height * (1f - 1f / max)
            drawLine(Color(0x55FFFFFF), Offset(0f, unity), Offset(4f, unity), 2f)
        }
    }
}

@Composable
private fun SmallToggle(text: String, on: Boolean, onColour: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(24.dp).clip(RoundedCornerShape(5.dp))
            .background(if (on) onColour else LocalAppColors.current.surface2)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (on) Color(0xFF16181C) else MaterialTheme.colorScheme.onSurface) }
}

/** F3 / K8: a channel per stem with a fader, mute (M) and solo (S). */
@Composable
fun StemMixer(names: List<String>, channels: List<MixChannel>, colours: List<Color>? = null, onChange: (Int, MixChannel) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        names.forEachIndexed { i, name ->
            val ch = channels.getOrElse(i) { MixChannel() }
            val colour = colours?.getOrNull(i) ?: stemColour(name)
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(name, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = colour, maxLines = 1)
                Text("${(ch.level * 100).toInt()}%", fontSize = 10.sp, color = LocalAppColors.current.muted)
                Fader(ch.level, colour) { onChange(i, ch.copy(level = it)) }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    SmallToggle("M", ch.mute, Color(0xFFE5534B)) { onChange(i, ch.copy(mute = !ch.mute)) }
                    SmallToggle("S", ch.solo, Color(0xFFE6D84A)) { onChange(i, ch.copy(solo = !ch.solo)) }
                }
            }
        }
    }
}

/** Sums the stems with the mixer's levels, mutes and solos (solo wins over everything). */
fun mixStems(stems: List<FloatArray>, channels: List<MixChannel>): FloatArray {
    val n = stems.minOfOrNull { it.size } ?: return FloatArray(0)
    val anySolo = channels.any { it.solo }
    val out = FloatArray(n)
    stems.forEachIndexed { k, st ->
        val ch = channels.getOrElse(k) { MixChannel() }
        val audible = if (anySolo) ch.solo else !ch.mute
        if (!audible || ch.level == 0f) return@forEachIndexed
        val g = ch.level
        for (i in 0 until n) out[i] += st[i] * g
    }
    for (i in 0 until n) out[i] = out[i].coerceIn(-1f, 1f)
    return out
}

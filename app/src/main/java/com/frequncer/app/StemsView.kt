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
fun stemColour(label: String): Color = DrumType.entries.firstOrNull { it.label == label }?.let { Color(it.color) } ?: when (label) {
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

/**
 * One channel of a mixer: level 0..1.5, mute and solo; [pan] -1 (left) .. 1 (right);
 * [tone] -1 (darker, low-pass) .. 1 (thinner, high-pass); [tune] -1..1 = -12..+12 semitones;
 * [length] 0.1..1 of the sound kept.
 */
data class MixChannel(
    val level: Float = 1f,
    val mute: Boolean = false,
    val solo: Boolean = false,
    val pan: Float = 0f,
    val tone: Float = 0f,
    val tune: Float = 0f,
    val length: Float = 1f,
) {
    val semitones: Int get() = Math.round(tune * 12f)
    /** Filter for [tone]: negative Hz = low-pass, positive = high-pass, null = off. */
    val toneHz: Float? get() = when {
        tone < -.02f -> -(20000f * Math.pow(2.0, tone * 6.0).toFloat())   // down to ~310 Hz
        tone > .02f -> 20f * Math.pow(2.0, tone * 7.0).toFloat()          // up to ~2.6 kHz
        else -> null
    }
}

/** A round control in the mixer: what it reads and writes in a [MixChannel], its range, reset value and label. */
class MixKnob(
    val label: String,
    val min: Float,
    val max: Float,
    val reset: Float,
    val get: (MixChannel) -> Float,
    val set: (MixChannel, Float) -> MixChannel,
    val text: (Float) -> String,
)

val PanKnob = MixKnob("Pan", -1f, 1f, 0f, { it.pan }, { c, v -> c.copy(pan = v) }) { v ->
    when { v < -.02f -> "L${(-v * 100).toInt()}"; v > .02f -> "R${(v * 100).toInt()}"; else -> "C" }
}
val ToneKnob = MixKnob("Tone", -1f, 1f, 0f, { it.tone }, { c, v -> c.copy(tone = v) }) { v ->
    when { v < -.02f -> "Dark"; v > .02f -> "Thin"; else -> "Flat" }
}
val TuneKnob = MixKnob("Tune", -1f, 1f, 0f, { it.tune }, { c, v -> c.copy(tune = v) }) { v -> "%+d st".format(Math.round(v * 12f)) }
val LengthKnob = MixKnob("Length", .1f, 1f, 1f, { it.length }, { c, v -> c.copy(length = v) }) { v -> "${(v * 100).toInt()}%" }

/** Small knob: drag up or down, double-tap to reset. */
@Composable
private fun Knob(knob: MixKnob, value: Float, colour: Color, onChange: (Float) -> Unit) {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val k by rememberUpdatedState(knob)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier.size(28.dp)
                .pointerInput(Unit) {
                    detectDragGestures { c, drag ->
                        c.consume()
                        val range = k.max - k.min
                        change((current - drag.y / (120.dp.toPx()) * range).coerceIn(k.min, k.max))
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { change(k.reset) }) },
        ) {
            val r = size.minDimension / 2 - 3f
            val c = Offset(size.width / 2, size.height / 2)
            drawCircle(Color(0xFF101216), r + 2f, c)
            val frac = (current - k.min) / (k.max - k.min)
            val sweep = 270f
            drawArc(Color(0x33FFFFFF), 135f, sweep, false, Offset(c.x - r, c.y - r), androidx.compose.ui.geometry.Size(2 * r, 2 * r),
                style = androidx.compose.ui.graphics.drawscope.Stroke(4f))
            val zero = ((k.reset - k.min) / (k.max - k.min)) * sweep
            val at = frac * sweep
            drawArc(colour, 135f + minOf(zero, at), abs(at - zero).coerceAtLeast(2f), false, Offset(c.x - r, c.y - r),
                androidx.compose.ui.geometry.Size(2 * r, 2 * r), style = androidx.compose.ui.graphics.drawscope.Stroke(4f))
            val a = Math.toRadians((135f + at).toDouble())
            drawLine(Color.White, c, Offset(c.x + (r - 3f) * Math.cos(a).toFloat(), c.y + (r - 3f) * Math.sin(a).toFloat()), 3f)
        }
        Text(k.label, fontSize = 8.sp, color = LocalAppColors.current.muted, maxLines = 1)
        Text(k.text(current), fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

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
fun StemMixer(
    names: List<String>,
    channels: List<MixChannel>,
    colours: List<Color>? = null,
    knobs: List<MixKnob> = emptyList(),
    onChange: (Int, MixChannel) -> Unit,
) {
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
                knobs.forEach { kb -> Knob(kb, kb.get(ch), colour) { onChange(i, kb.set(ch, it)) } }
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

/** Sums the stems with the mixer's levels, mutes, solos (solo wins over everything) and tone, in mono. */
fun mixStems(stems: List<FloatArray>, channels: List<MixChannel>, rate: Int = 44100): FloatArray {
    val (l, r) = mixStemsStereo(stems, channels, rate)
    return FloatArray(l.size) { ((l[it] + r[it]) * .5f).coerceIn(-1f, 1f) }
}

/**
 * The stem mix as left and right: levels, mutes, solos, tone, and pan (balance: the far side
 * is turned down, the near side stays at full level, so a centred stem is the same on both).
 */
fun mixStemsStereo(stems: List<FloatArray>, channels: List<MixChannel>, rate: Int): Pair<FloatArray, FloatArray> {
    val n = stems.minOfOrNull { it.size } ?: return FloatArray(0) to FloatArray(0)
    val anySolo = channels.any { it.solo }
    val left = FloatArray(n)
    val right = FloatArray(n)
    stems.forEachIndexed { k, st ->
        val ch = channels.getOrElse(k) { MixChannel() }
        val audible = if (anySolo) ch.solo else !ch.mute
        if (!audible || ch.level == 0f) return@forEachIndexed
        val x = ch.toneHz?.let { hz -> Dsp.biquad(st, rate, abs(hz), lowPass = hz < 0) } ?: st
        val gl = ch.level * minOf(1f, 1f - ch.pan)
        val gr = ch.level * minOf(1f, 1f + ch.pan)
        for (i in 0 until n) {
            left[i] += x[i] * gl
            right[i] += x[i] * gr
        }
    }
    for (i in 0 until n) {
        left[i] = left[i].coerceIn(-1f, 1f)
        right[i] = right[i].coerceIn(-1f, 1f)
    }
    return left to right
}

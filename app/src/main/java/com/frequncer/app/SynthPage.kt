package com.frequncer.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Synth page: build a drum from a tone and a noise. Start from a sound or Random, shape it,
 * hear it on every change, then save it to My sounds, put it on a pad, or open it in Edit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SynthPage(
    patch: SynthPatch,
    onPatch: (SynthPatch) -> Unit,
    onSave: (FloatArray, DrumType) -> Unit,
    onPad: (FloatArray, DrumType) -> Unit,
    onEdit: (FloatArray, DrumType) -> Unit,
) {
    val p = patch
    var cat by remember { mutableStateOf(DrumType.KICK) }
    var randomLock by remember { mutableStateOf(false) }
    var autoPlay by remember { mutableStateOf(true) }
    var sound by remember { mutableStateOf<FloatArray?>(null) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(p) {
        delay(120)   // while a control moves, wait for it to settle
        val y = withContext(Dispatchers.Default) { DrumSynth.render(p) }
        sound = y
        if (autoPlay && !first) preview(y, DrumSynth.RATE)
        first = false
    }
    fun set(q: SynthPatch) = onPatch(q)
    val cs = MaterialTheme.colorScheme
    val muted = LocalAppColors.current.muted

    // Starting sounds and Random.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DrumSynth.PRESETS.forEach { pre ->
            FilterChip(selected = p.name == pre.name, onClick = {
                set(pre)
                cat = when (pre.name) {
                    "Kick", "808", "Zap" -> DrumType.KICK
                    "Snare" -> DrumType.SNARE
                    "Hat", "Open hat" -> DrumType.HIHAT
                    "Tom" -> DrumType.TOM
                    else -> DrumType.OTHER
                }
            }, label = { Text(pre.name) })
        }
        FilterChip(selected = p.name == "Random", onClick = { set(if (randomLock) DrumSynth.random(cat) else DrumSynth.random()) },
            label = { Text(if (randomLock) "🎲 Random ${cat.label}" else "🎲 Random") })
        // Lock: Random keeps to the drum picked below (Kick, Snare, ...).
        FilterChip(selected = randomLock, onClick = { randomLock = !randomLock },
            label = { Text(if (randomLock) "\uD83D\uDD12" else "\uD83D\uDD13") })
    }
    // The sound's shape.
    val wave = sound
    Canvas(Modifier.fillMaxWidth().height(70.dp).clip(RoundedCornerShape(10.dp)).background(cs.surfaceVariant)) {
        if (wave == null || wave.isEmpty()) return@Canvas
        val w = size.width.toInt().coerceAtLeast(1)
        val mid = size.height / 2
        for (x in 0 until w) {
            val a = (x.toLong() * wave.size / w).toInt()
            val b = ((x + 1).toLong() * wave.size / w).toInt().coerceAtLeast(a + 1).coerceAtMost(wave.size)
            var peak = 0f
            for (i in a until b) peak = maxOf(peak, abs(wave[i]))
            drawLine(cs.primary, Offset(x.toFloat(), mid - peak * mid), Offset(x.toFloat(), mid + peak * mid), 1f)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = { wave?.let { preview(it, DrumSynth.RATE) } }, modifier = Modifier.weight(1f)) { Text("Play") }
        FilterChip(selected = autoPlay, onClick = { autoPlay = !autoPlay }, label = { Text("Play on change") })
    }
    Text("Save, pad and Edit use this drum:", fontSize = 12.sp, color = muted)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DrumType.SHOWN.forEach { t -> FilterChip(selected = cat == t, onClick = { cat = t }, label = { Text(t.label, color = Color(t.color)) }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { wave?.let { onSave(it, cat) } }, modifier = Modifier.weight(1f)) { Text("Save", fontSize = 12.sp) }
        OutlinedButton(onClick = { wave?.let { onPad(it, cat) } }, modifier = Modifier.weight(1f)) { Text("On pad", fontSize = 12.sp) }
        OutlinedButton(onClick = { wave?.let { onEdit(it, cat) } }, modifier = Modifier.weight(1f)) { Text("Edit", fontSize = 12.sp) }
    }

    // Tone: oscillator and its pitch movement.
    Section("Tone") {
        Choice(listOf("Sine", "Triangle", "Saw"), p.wave) { set(p.copy(wave = it)) }
        LabeledSlider("Pitch", p.oscFreq, { set(p.copy(oscFreq = it)) }, hz(p.oscHz))
        Text("Pitch movement", fontSize = 12.sp, color = muted)
        Choice(listOf("Drop", "Wobble", "Random"), p.modMode) { set(p.copy(modMode = it)) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
            Dial("Amount", p.modAmount, { set(p.copy(modAmount = it)) }, "%+d st".format(p.semitones.roundToInt()), size = 64)
            Dial(if (p.modMode == 0) "Speed" else "Rate", p.modRate, { set(p.copy(modRate = it)) },
                if (p.modMode == 0) ms(p.modSeconds) else hz(p.modHz), size = 64)
        }
        LabeledSlider("Attack", p.oscAttack, { set(p.copy(oscAttack = it)) }, ms(SynthPatch.attackSeconds(p.oscAttack)))
        LabeledSlider("Decay", p.oscDecay, { set(p.copy(oscDecay = it)) }, ms(SynthPatch.decaySeconds(p.oscDecay)))
    }
    // Noise: filtered, with its own envelope.
    Section("Noise") {
        Choice(listOf("Low", "Band", "High"), p.filterMode) { set(p.copy(filterMode = it)) }
        LabeledSlider("Filter", p.filterFreq, { set(p.copy(filterFreq = it)) }, hz(p.filterHz))
        LabeledSlider("Resonance", p.filterQ, { set(p.copy(filterQ = it)) }, "Q %.1f".format(p.q))
        Text("Envelope", fontSize = 12.sp, color = muted)
        Choice(listOf("Smooth", "Straight", "Clap"), p.noiseEnv) { set(p.copy(noiseEnv = it)) }
        LabeledSlider("Attack", p.noiseAttack, { set(p.copy(noiseAttack = it)) }, ms(SynthPatch.attackSeconds(p.noiseAttack)))
        LabeledSlider("Decay", p.noiseDecay, { set(p.copy(noiseDecay = it)) }, ms(SynthPatch.decaySeconds(p.noiseDecay)))
    }
    // Mix and tone shaping.
    Section("Mix") {
        LabeledSlider("Tone ↔ Noise", p.mix, { set(p.copy(mix = it)) }, "${(p.mix * 100).roundToInt()}% noise")
        LabeledSlider("EQ frequency", p.eqFreq, { set(p.copy(eqFreq = it)) }, hz(p.eqHz))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
            Dial("EQ gain", p.eqGain, { set(p.copy(eqGain = it)) }, "%+.0f dB".format(p.eqDb), size = 64)
            Dial("Distort", p.distort, { set(p.copy(distort = it)) }, "${(p.distort * 100).roundToInt()}%", size = 64)
            Dial("Level", p.level, { set(p.copy(level = it)) }, "${(p.level * 100).roundToInt()}%", size = 64)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun Choice(options: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        options.forEachIndexed { i, o ->
            FilterChip(selected = selected == i, onClick = { onPick(i) }, label = { Text(o) }, modifier = Modifier.weight(1f))
        }
    }
}

private fun hz(f: Float) = if (f >= 1000f) "%.1f kHz".format(f / 1000f) else "${f.roundToInt()} Hz"
private fun ms(s: Float) = if (s >= 1f) "%.2f s".format(s) else "${(s * 1000).roundToInt()} ms"

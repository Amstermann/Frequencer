package com.frequncer.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Home, Edit and FX: the new pages' layouts. Their sound features come in a later step, so
 * each page says so at the top; nothing here changes a sound yet.
 */

@Composable
private fun ComingNote(text: String) {
    Text(
        text,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.secondaryContainer).padding(10.dp),
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun PageTitle(title: String) {
    Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
}

/** A round dial: drag up or right to turn it up. */
@Composable
fun Dial(label: String, value: Float, onChange: (Float) -> Unit, valueText: String, size: Int = 88) {
    val cs = MaterialTheme.colorScheme
    val track = LocalAppColors.current.surface2
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier.size(size.dp).pointerInput(Unit) {
                detectDragGestures { pointer, drag ->
                    pointer.consume()
                    change((current + (drag.x - drag.y) / 300f).coerceIn(0f, 1f))
                }
            },
        ) {
            val sw = this.size.minDimension * .08f
            val r = this.size.minDimension / 2f - sw
            val tl = Offset(center.x - r, center.y - r)
            drawArc(track, 135f, 270f, false, tl, Size(2 * r, 2 * r), style = Stroke(sw))
            drawArc(cs.primary, 135f, 270f * value, false, tl, Size(2 * r, 2 * r), style = Stroke(sw))
            drawCircle(track, r * .72f)
            val a = Math.toRadians((135.0 + 270.0 * value))
            drawLine(cs.onSurface, center, Offset(center.x + (r * .55f * cos(a)).toFloat(), center.y + (r * .55f * sin(a)).toFloat()), sw * .7f)
        }
        Text(label, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Text(valueText, fontSize = 11.sp, color = LocalAppColors.current.muted)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomePage() {
    var mood by remember { mutableIntStateOf(3) }
    var energy by remember { mutableFloatStateOf(.75f) }
    var tempo by remember { mutableFloatStateOf(.5f) }
    var mySounds by remember { mutableStateOf(true) }
    val moods = listOf("Chill" to 0xFF56C2D6, "Hype" to 0xFFE5534B, "Dark" to 0xFFB07CE8, "Lo-fi" to 0xFFF0A13C, "Boom bap" to 0xFFE6D84A, "House" to 0xFF5BBF6A)
    PageTitle("Home")
    ComingNote("Preview: one-tap beats arrive in step 3. Moods, reels, Spin and the dials don't make sound yet.")
    Text("Pick a mood", color = LocalAppColors.current.muted, fontSize = 12.sp)
    moods.chunked(3).forEach { rowMoods ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            rowMoods.forEach { (name, col) ->
                val i = moods.indexOfFirst { it.first == name }
                Box(
                    Modifier.weight(1f).height(54.dp).clip(RoundedCornerShape(14.dp)).background(Color(col))
                        .then(if (i == mood) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(14.dp)) else Modifier)
                        .clickable { mood = i },
                    contentAlignment = Alignment.Center,
                ) { Text(name, color = Color(0xFF16181C), fontWeight = FontWeight.ExtraBold) }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Kit" to "Dusty", "Groove" to "Swing", "FX" to "Tape").forEach { (lab, v) ->
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(lab, fontSize = 11.sp, color = LocalAppColors.current.muted)
                Text(v, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 4.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.primary).padding(6.dp), color = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
    Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().height(60.dp)) { Text("Spin", fontSize = 22.sp) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
        Dial("Energy", energy, { energy = it }, "${(energy * 100).roundToInt()}%")
        Dial("Tempo", tempo, { tempo = it }, "${(70 + tempo * 110).roundToInt()} BPM")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Use my sounds", modifier = Modifier.weight(1f))
        Switch(checked = mySounds, onCheckedChange = { mySounds = it })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) { Text("Again") }
        Button(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) { Text("Keep") }
        OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) { Text("Export") }
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, onChange: (Float) -> Unit, valueText: String) {
    Column {
        Row {
            Text(label, modifier = Modifier.weight(1f), fontSize = 13.sp)
            Text(valueText, fontSize = 12.sp, color = LocalAppColors.current.muted)
        }
        Slider(value = value, onValueChange = onChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditPage() {
    val names = listOf("Gain", "Tune", "Drive", "Stretch", "Start", "Filter")
    val values = remember { mutableStateOf(listOf(.62f, .5f, .2f, .5f, .05f, .75f)) }
    var stars by remember { mutableIntStateOf(4) }
    var cat by remember { mutableStateOf(DrumType.SNARE) }
    PageTitle("Edit")
    ComingNote("Preview: editing a sound arrives in step 3. In My sounds you'll double-tap a sound to open it here.")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("No sound open", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        (1..5).forEach { i ->
            Text(if (i <= stars) "★" else "☆", fontSize = 20.sp, color = if (i <= stars) Color(0xFFFFC94A) else LocalAppColors.current.muted,
                modifier = Modifier.clickable { stars = i }.padding(2.dp))
        }
    }
    val wave = MaterialTheme.colorScheme.primary
    val bg = MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(8.dp)).background(bg)) {
        val n = 80
        for (i in 0 until n) {
            val x = size.width * i / n
            val a = size.height / 2 * kotlin.math.exp(-i / n.toFloat() * 4f) * (.6f + .4f * ((i * 37) % 10) / 10f)
            drawLine(wave, Offset(x, size.height / 2 - a), Offset(x, size.height / 2 + a), 3f)
        }
        drawLine(Color(0xFF3FB950), Offset(size.width * .06f, 0f), Offset(size.width * .06f, size.height), 5f)
        drawLine(Color(0xFFF85149), Offset(size.width * .85f, 0f), Offset(size.width * .85f, size.height), 5f)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("Play", "Trim", "Reverse", "Normalize").forEach { OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) { Text(it, fontSize = 11.sp, maxLines = 1) } }
    }
    names.forEachIndexed { i, n ->
        LabeledSlider(n, values.value[i], { v -> values.value = values.value.toMutableList().also { it[i] = v } }, "${(values.value[i] * 100).roundToInt()}%")
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DrumType.SHOWN.forEach { t -> FilterChip(selected = cat == t, onClick = { cat = t }, label = { Text(t.label, color = Color(t.color)) }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) { Text("Save") }
        OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) { Text("Save as copy") }
    }
}

val EFFECTS = listOf(
    "Delay", "Tempo delay", "Reverb", "Timbre", "Crush", "Pitch", "Comb filter", "Ring mod", "Stutter",
    "Gate", "Filter", "Cutter", "Reverse", "Doubler", "Talkbox", "Vibroflanger", "Compressor", "Distortion",
)

@Composable
private fun XYPad(label: String, x: String, y: String, color: Color) {
    var pos by remember { mutableStateOf(Offset(.6f, .3f)) }
    val bg = MaterialTheme.colorScheme.surfaceVariant
    val grid = LocalAppColors.current.line
    BoxWithConstraints(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(12.dp)).background(bg)
        .pointerInput(Unit) {
            detectTapGestures { pos = Offset(it.x / size.width, it.y / size.height) }
        }
        .pointerInput(Unit) {
            detectDragGestures { change, _ ->
                change.consume()
                pos = Offset((change.position.x / size.width).coerceIn(0f, 1f), (change.position.y / size.height).coerceIn(0f, 1f))
            }
        }) {
        Canvas(Modifier.matchParentSize()) {
            for (i in 1..3) {
                drawLine(grid, Offset(size.width * i / 4, 0f), Offset(size.width * i / 4, size.height))
                drawLine(grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4))
            }
            drawCircle(color, 15.dp.toPx(), Offset(pos.x * size.width, pos.y * size.height))
        }
        Text(label, color = color, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
        Text("X: $x", fontSize = 10.sp, color = LocalAppColors.current.muted, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
        Text("Y: $y", fontSize = 10.sp, color = LocalAppColors.current.muted, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FxPage() {
    var xy by remember { mutableStateOf(false) }
    var noise by remember { mutableFloatStateOf(.45f) }
    val chain = remember { mutableStateOf(listOf("Filter", "Doubler", "Delay", "Reverb")) }
    PageTitle("Effects")
    ComingNote("Preview: noise reduction and the 18 effects arrive in step 3. You can try the layout now.")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {}, enabled = false) { Text("Noise reduction", fontSize = 12.sp) }
        Slider(value = noise, onValueChange = { noise = it }, modifier = Modifier.weight(1f))
        Text("${(noise * 100).roundToInt()}%", fontSize = 12.sp)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = !xy, onClick = { xy = false }, label = { Text("Chain") })
        FilterChip(selected = xy, onClick = { xy = true }, label = { Text("2 XY pads") })
    }
    if (!xy) {
        chain.value.forEach { fx ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fx, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("Remove", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { chain.value = chain.value - fx }.padding(4.dp))
                }
                var a by remember(fx) { mutableFloatStateOf(.5f) }
                Slider(value = a, onValueChange = { a = it })
            }
        }
        Text("Add an effect", fontSize = 12.sp, color = LocalAppColors.current.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            EFFECTS.filter { it !in chain.value }.forEach { fx ->
                FilterChip(selected = false, onClick = { chain.value = chain.value + fx }, label = { Text("+ $fx", fontSize = 11.sp) })
            }
        }
    } else {
        XYPad("Pad 1", "Filter", "Reverb", MaterialTheme.colorScheme.primary)
        XYPad("Pad 2", "Delay", "Stutter", Color(0xFF56C2D6))
        Text("Tap a square, then tap X or Y on a pad to put it there", fontSize = 11.sp, color = LocalAppColors.current.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            EFFECTS.forEach { fx -> FilterChip(selected = fx in listOf("Filter", "Reverb", "Delay", "Stutter"), onClick = {}, label = { Text(fx, fontSize = 11.sp) }) }
        }
    }
}

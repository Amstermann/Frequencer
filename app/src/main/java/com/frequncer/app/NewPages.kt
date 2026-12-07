package com.frequncer.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.luminance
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


/**
 * One reel, as in the H6 preview: its name (tap to lock it from Spin, a lock shows), the value
 * before, the current one in the pill and the one after. Drag it up or down to roll it; flick
 * it quickly and it keeps spinning like a fruit machine, slows down and lands on a value. Tap
 * the value above or below to move to it.
 */
@Composable
private fun Reel(
    label: String,
    items: List<String>,
    index: Int,
    locked: Boolean,
    onLock: () -> Unit,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val muted = LocalAppColors.current.muted
    val n = items.size
    val scope = rememberCoroutineScope()
    val pick by rememberUpdatedState(onPick)
    val pos = remember { androidx.compose.animation.core.Animatable(index.toFloat()) }
    var rolling by remember { mutableStateOf(false) }
    fun wrap(i: Int) = ((i % n) + n) % n
    // A new value from outside (Spin, a tap): roll the short way to it.
    LaunchedEffect(index) {
        if (rolling) return@LaunchedEffect
        val base = Math.round(pos.value)
        val step = ((index - wrap(base)) + n) % n
        val delta = if (step > n / 2) step - n else step
        if (delta != 0) pos.animateTo((base + delta).toFloat(), androidx.compose.animation.core.tween(250))
    }
    val rowH = 32.dp
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(cs.surfaceVariant).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(6.dp)).clickable { onLock() }.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (locked) cs.onSurface else muted)
            if (locked) Text(" \uD83D\uDD12", fontSize = 12.sp)
        }
        Box(
            Modifier.fillMaxWidth().height(rowH * 3).clip(RoundedCornerShape(10.dp))
                .pointerInput(n) {
                    val rowPx = rowH.toPx()
                    val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                    detectVerticalDragGestures(
                        onDragStart = { tracker.resetTracking(); rolling = true },
                        onDragEnd = {
                            // Items per second; a quick flick goes a long way, then lands.
                            val v = -tracker.calculateVelocity().y / rowPx
                            val target = Math.round(pos.value + v * .45f).toFloat()
                            val ms = (250 + kotlin.math.abs(target - pos.value) * 90).coerceAtMost(2500f).toInt()
                            scope.launch {
                                pos.animateTo(target, androidx.compose.animation.core.tween(ms, easing = androidx.compose.animation.core.FastOutSlowInEasing))
                                rolling = false
                                pick(wrap(target.toInt()))
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                pos.animateTo(Math.round(pos.value).toFloat())
                                rolling = false
                                pick(wrap(Math.round(pos.value)))
                            }
                        },
                    ) { change, dy ->
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        scope.launch { pos.snapTo(pos.value - dy / rowPx) }
                    }
                }
                .pointerInput(n) {
                    detectTapGestures { o ->
                        val row = (o.y / rowH.toPx()).toInt()   // 0 above, 1 the pill, 2 below
                        pick(wrap(Math.round(pos.value) + if (row == 0) -1 else 1))
                    }
                },
        ) {
            // The pill stays in the middle; the values roll through it.
            Box(
                Modifier.fillMaxWidth().height(rowH).align(Alignment.Center).clip(RoundedCornerShape(10.dp))
                    .background(if (locked) cs.primary.copy(alpha = .6f) else cs.primary),
            )
            val v = pos.value
            val first = kotlin.math.floor(v).toInt()
            val frac = v - first
            for (k in -2..2) {
                val off = k - frac   // rows from the middle
                if (kotlin.math.abs(off) > 1.6f) continue
                val inPill = kotlin.math.abs(off) < .5f
                Text(
                    items[wrap(first + k)], maxLines = 1,
                    fontSize = if (inPill) 14.sp else 13.sp,
                    fontWeight = if (inPill) FontWeight.ExtraBold else FontWeight.Bold,
                    color = if (inPill) Color(0xFF16181C) else muted,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().align(Alignment.Center)
                        .offset { androidx.compose.ui.unit.IntOffset(0, (off * rowH.toPx()).roundToInt()) },
                )
            }
        }
    }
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
        // Fixed width, centred, same-width digits: the value stays put as it changes.
        Text(valueText, fontSize = 11.sp, color = LocalAppColors.current.muted, maxLines = 1,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.width((size + 24).dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomePage(home: HomeBeats, dm: DrumMachine, onStatus: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    // Energy remakes the beat a moment after the dial stops; Tempo just changes the speed.
    LaunchedEffect(home.energy) {
        if (!home.made || home.energy == home.madeEnergy) return@LaunchedEffect
        kotlinx.coroutines.delay(300)
        onStatus(home.make())
    }
    LaunchedEffect(home.hits) {
        if (!home.made || home.hits == home.madeHits) return@LaunchedEffect
        kotlinx.coroutines.delay(300)
        onStatus(home.make())
    }
    LaunchedEffect(home.bpm) { if (home.made) dm.changeBpm(home.bpm.toFloat()) }
    home.moods.chunked(3).forEach { rowMoods ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            rowMoods.forEach { m ->
                val i = home.moods.indexOf(m)
                Box(
                    Modifier.weight(1f).height(54.dp).clip(RoundedCornerShape(14.dp)).background(Color(m.colour))
                        .then(if (i == home.mood && home.made) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(14.dp)) else Modifier)
                        .clickable {
                            home.pickMood(i)
                            onStatus(home.make())
                        },
                    contentAlignment = Alignment.Center,
                ) { Text(m.name, color = Color(0xFF16181C), fontWeight = FontWeight.ExtraBold) }
            }
        }
    }
    // Reels: tap the value above or below to change it; Spin changes all that are not locked
    // (tap a reel's name to lock it).
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val reels = listOf(
            Triple("Kit", home.kits, home.kit) to home.kitLocked,
            Triple("Groove", home.grooves, home.groove) to home.grooveLocked,
            Triple("FX", home.fxs, home.fx) to home.fxLocked,
        )
        reels.forEachIndexed { k, (reel, locked) ->
            val (lab, list, idx) = reel
            Reel(
                label = lab, items = list, index = idx, locked = locked,
                onLock = {
                    when (k) {
                        0 -> home.kitLocked = !home.kitLocked
                        1 -> home.grooveLocked = !home.grooveLocked
                        else -> home.fxLocked = !home.fxLocked
                    }
                },
                onPick = { i ->
                    when (k) {
                        0 -> home.kit = i
                        1 -> home.groove = i
                        else -> home.fx = i
                    }
                    onStatus(home.make())
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
    Button(onClick = { home.spin(); onStatus(home.make()) }, modifier = Modifier.fillMaxWidth().height(60.dp)) { Text("Spin", fontSize = 22.sp) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
        Dial("Energy", home.energy, { home.energy = it }, "${(home.energy * 100).roundToInt()}%", size = 80)
        Dial("Hits", home.hits, { home.hits = it }, when {
            home.hits < .05f -> "Basic"
            home.hits > .95f -> "Busy"
            home.hits < .45f -> "Simpler ${((.5f - home.hits) * 200).roundToInt()}%"
            home.hits > .55f -> "Busier ${((home.hits - .5f) * 200).roundToInt()}%"
            else -> "As the mood"
        }, size = 80)
        Dial("Tempo", home.tempo, { home.tempo = it }, "${home.bpmLabel} BPM", size = 80)
    }
    // Arrows: Nudge (hold to push the beat back or ahead, like a DJ jog wheel, to line it up
    // with other music) or Tempo (0.5 BPM a tap).
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        NudgeArrow("◀", home.arrowsTempo, bend = .94f, onTempo = { home.stepBpm(-.5f) }, modifier = Modifier.weight(1f))
        // One square: each press swaps between Nudge and Tempo.
        val cs = MaterialTheme.colorScheme
        Box(
            Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(cs.primary)
                .clickable { home.arrowsTempo = !home.arrowsTempo },
            contentAlignment = Alignment.Center,
        ) { Text(if (home.arrowsTempo) "Tempo" else "Nudge", color = cs.onPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
        NudgeArrow("▶", home.arrowsTempo, bend = 1.06f, onTempo = { home.stepBpm(.5f) }, modifier = Modifier.weight(1f))
    }
    // Tap tempo: tap along with the music, the Tempo dial follows.
    OutlinedButton(onClick = { home.tap(android.os.SystemClock.uptimeMillis()) }, modifier = Modifier.fillMaxWidth()) {
        Text(if (home.tapCount >= 2) "Tap tempo  ${home.bpmLabel} BPM" else "Tap tempo")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Use my sounds", modifier = Modifier.weight(1f))
        Switch(checked = home.mySounds, onCheckedChange = {
            home.mySounds = it
            if (home.made) onStatus(home.make())
        })
    }
    // Built-in drums: picked at random from all kits, or only from the chosen kit.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        ModeLabel("All sounds", lit = !home.kitOnly) { home.kitOnly = false; if (home.made) onStatus(home.make()) }
        Switch(checked = home.kitOnly, onCheckedChange = { home.kitOnly = it; if (home.made) onStatus(home.make()) })
        ModeLabel("Kit's sounds only", lit = home.kitOnly) { home.kitOnly = true; if (home.made) onStatus(home.make()) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { onStatus(home.again()) }, enabled = home.made, modifier = Modifier.weight(1f)) { Text("Again") }
        Button(onClick = {
            onStatus(runCatching { "Kept as ${dm.saveKit().name} (in Drums > saved kits)" }.getOrElse { "Could not keep it: ${it.message}" })
        }, enabled = home.made, modifier = Modifier.weight(1f)) { Text("Keep") }
        OutlinedButton(onClick = {
            onStatus("Exporting...")
            scope.launch {
                onStatus(try {
                    "Beat saved to " + withContext(Dispatchers.IO) { dm.exportAudio(2) }
                } catch (e: Throwable) {
                    "Export failed: ${e.message}"
                })
            }
        }, enabled = home.made, modifier = Modifier.weight(1f)) { Text("Export") }
    }
    Text("Stop in the bottom bar stops it. The beat is in the Drums page to change by hand.", fontSize = 11.sp, color = LocalAppColors.current.muted)
}

@Composable
fun LabeledSlider(label: String, value: Float, onChange: (Float) -> Unit, valueText: String) {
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
fun EditPage(
    soundName: String,
    cat: DrumType,
    onCat: (DrumType) -> Unit,
    params: EditParams,
    onParams: (EditParams) -> Unit,
    stars: Int?,
    onStars: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(soundName, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
        // Stars rate sounds kept in My sounds (open one with a double-tap there).
        if (stars != null) {
            (1..5).forEach { i ->
                Text(if (i <= stars) "★" else "☆", fontSize = 20.sp, color = if (i <= stars) Color(0xFFFFC94A) else LocalAppColors.current.muted,
                    modifier = Modifier.clickable { onStars(if (i == stars) 0 else i) }.padding(2.dp))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        FilterChip(selected = params.reverse, onClick = { onParams(params.copy(reverse = !params.reverse)) }, label = { Text("Reverse") }, modifier = Modifier.weight(1f))
        FilterChip(selected = params.normalize, onClick = { onParams(params.copy(normalize = !params.normalize)) }, label = { Text("Normalize") }, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { onParams(EditParams()) }, enabled = !params.isNeutral, modifier = Modifier.weight(1f)) { Text("Reset", fontSize = 11.sp, maxLines = 1) }
    }
    val values = listOf(params.gain, params.tune, params.drive, params.stretch, params.start, params.filter)
    listOf("Gain", "Tune", "Drive", "Stretch", "Start", "Filter").forEachIndexed { i, n ->
        LabeledSlider(n, values[i], { v ->
            onParams(when (i) {
                0 -> params.copy(gain = v)
                1 -> params.copy(tune = v)
                2 -> params.copy(drive = v)
                3 -> params.copy(stretch = v)
                4 -> params.copy(start = v)
                else -> params.copy(filter = v)
            })
        }, params.label(i))
    }
    Text("Envelope: drag the white dots on the wave (attack, decay and sustain, release).", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.muted)
    Text("Edits play straight away with Play. Save keeps the edited sound (between the flags).", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.muted)
    Text("Save puts it in this folder of My sounds:", style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DrumType.SHOWN.forEach { t -> FilterChip(selected = cat == t, onClick = { onCat(t) }, label = { Text(t.label, color = Color(t.color)) }) }
    }
}

/** A Nudge / Tempo label: lit in the accent colour when its side of the switch is on; tap to pick it. */
@Composable
private fun ModeLabel(text: String, lit: Boolean, onTap: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = if (lit) FontWeight.Bold else FontWeight.Normal,
        color = if (lit) cs.onPrimary else LocalAppColors.current.muted,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (lit) cs.primary else Color.Transparent)
            .clickable { onTap() }.padding(horizontal = 6.dp, vertical = 3.dp),
    )
}

/**
 * One Home arrow. Tempo mode: a tap moves 0.5 BPM; held, it keeps going, slowly at first and
 * then faster. Nudge mode (DJ jog): held, the beat plays a little faster (▶) or slower (◀),
 * gently at first and more the longer it is held; let go and it is back to normal speed.
 */
@Composable
private fun NudgeArrow(label: String, tempoMode: Boolean, bend: Float, onTempo: () -> Unit, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val step by rememberUpdatedState(onTempo)
    var held by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Box(
        modifier.height(44.dp).clip(RoundedCornerShape(22.dp))
            .border(1.dp, cs.outline, RoundedCornerShape(22.dp))
            .background(if (held) cs.primary.copy(alpha = .25f) else Color.Transparent)
            .pointerInput(tempoMode) {
                awaitEachGesture {
                    awaitFirstDown()
                    held = true
                    val job = scope.launch {
                        if (tempoMode) {
                            step()
                            delay(450)
                            var wait = 260L
                            while (true) {
                                step()
                                delay(wait)
                                wait = maxOf(35L, (wait * .88f).toLong())
                            }
                        } else {
                            // From 1.5% up to 10% faster or slower over about 2 seconds.
                            val dir = if (bend > 1f) 1f else -1f
                            var amount = .015f
                            while (true) {
                                NativeAudio.seqSetBend(1f + dir * amount)
                                delay(50)
                                amount = minOf(.10f, amount + .002f)
                            }
                        }
                    }
                    waitForUpOrCancellation()
                    job.cancel()
                    held = false
                    NativeAudio.seqSetBend(1f)
                }
            },
        contentAlignment = Alignment.Center,
    ) { Text(label, color = cs.primary, fontSize = 18.sp) }
}

/** What can go in suggested export file names: key and the label shown in Settings. */
val NAME_PARTS = listOf(
    "sample" to "Sample name", "key" to "Key", "bpm" to "BPM", "mood" to "Mood",
    "kit" to "Kit", "groove" to "Groove", "fx" to "FX", "date" to "Date and time",
)

/** Settings: light or dark, background play, metronome loudness, file names, colour scheme. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPage(
    dark: Boolean, onDark: (Boolean) -> Unit,
    scheme: Int, onScheme: (Int) -> Unit,
    click: Float, onClick: (Float) -> Unit,
    background: Boolean, onBackground: (Boolean) -> Unit,
    nameParts: Set<String>, onNameParts: (Set<String>) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Dark theme", modifier = Modifier.weight(1f))
        Switch(checked = dark, onCheckedChange = onDark)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Keep playing in the background and with the screen off", modifier = Modifier.weight(1f))
        Switch(checked = background, onCheckedChange = onBackground)
    }
    LabeledSlider("Metronome click", click, onClick, "${(click * 100).roundToInt()}%")
    Text("Put in export file names automatically:", style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        NAME_PARTS.forEach { (key, label) ->
            FilterChip(selected = key in nameParts, onClick = {
                onNameParts(if (key in nameParts) nameParts - key else nameParts + key)
            }, label = { Text(label) })
        }
    }
    Text("Mood, kit, groove and FX go on drum loops made on Home; sample name and key on sounds.",
        fontSize = 11.sp, color = LocalAppColors.current.muted)
    // Colour scheme: the one in use, with an arrow that opens the list of all 20.
    var open by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(cs.surfaceVariant)
            .clickable { open = !open }.padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Colour scheme", modifier = Modifier.weight(1f))
        Text(SCHEMES.getOrNull(scheme)?.name.orEmpty(), color = cs.primary, fontSize = 13.sp)
        Text(if (open) "  ▲" else "  ▼", color = cs.primary)
    }
    if (open) SchemeList(scheme, dark, onScheme)
}

/** The sources with their own FX switch; same order as the audio engine's sends. */
val FX_SOURCES = listOf("Drums", "Pads", "Sound", "Previews")
const val FX_DRUMS = 0
const val FX_SOUND = 2

/** The 18 effects as a grid of squares, 3 rows of 6. */
@Composable
private fun EffectGrid(isOn: (String) -> Boolean, onTap: (String) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    EffectGrid({ fx -> if (isOn(fx)) listOf(accent) else emptyList() }, { false }, onTap)
}

/**
 * The grid with each square in the colours it is used in ([colours]; two = split in half,
 * e.g. on both XY pads) and a white frame round the [marked] one.
 */
@Composable
private fun EffectGrid(colours: (String) -> List<Color>, marked: (String) -> Boolean, onTap: (String) -> Unit) {
    val surface = MaterialTheme.colorScheme.surfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        EFFECTS.chunked(6).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { fx ->
                    val cols = colours(fx)
                    val on = cols.isNotEmpty()
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(8.dp))
                            .background(surface)
                            .drawBehind {
                                cols.forEachIndexed { k, c ->
                                    val w = size.width / cols.size
                                    drawRect(c, Offset(k * w, 0f), androidx.compose.ui.geometry.Size(w, size.height))
                                }
                            }
                            .then(if (marked(fx)) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(8.dp)) else Modifier)
                            .clickable { onTap(fx) }.padding(2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(fx, fontSize = 10.sp, lineHeight = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            color = if (on) Color(0xFF16181C) else MaterialTheme.colorScheme.onSurface, maxLines = 2)
                    }
                }
            }
        }
    }
}

val EFFECTS = listOf(
    "Delay", "Tempo delay", "Reverb", "Timbre", "Crush", "Pitch", "Comb filter", "Ring mod", "Stutter",
    "Gate", "Filter", "Cutter", "Reverse", "Doubler", "Talkbox", "Flanger", "Compressor", "Distortion",
)

/** One XY pad: the effect on each axis and where the dot is (0..1; y grows downwards). */
data class PadState(val xFx: String, val yFx: String, val x: Float = .5f, val y: Float = .5f)

/**
 * Something picked on Chop, Parts, Drums, Kit or Sounds for the Edit page: its [sound], its
 * category, and where it came from (a file in My sounds, a kit pad). [working], [source],
 * [params] and [flags] keep the edits when you leave Edit and come back.
 */
class EditPick(val name: String, val sound: Sound, val cat: DrumType, val file: java.io.File? = null, val kitPad: Int? = null) {
    var working: Sound? = null
    var source: Sound? = null
    var params = EditParams()
    var flags = 0f to 1f
}

/** The song as it was before Edit opened a pick. */
class EditStash(val sound: Sound?, val start: Float, val end: Float, val chops: List<Chop>, val selectedChop: Int, val cue: Float)

/** Everything on the FX page. */
data class FxState(
    /** Which sources play through the effects, in [FX_SOURCES] order (never the metronome). */
    val sends: List<Boolean> = List(FX_SOURCES.size) { true },
    /** Save, Save loop and exports write the sound with the effects (else as it is, dry). */
    val saveWithFx: Boolean = true,
    val noiseOn: Boolean = false,
    val noise: Float = .45f,
    val xyMode: Boolean = false,
    val chain: List<FxSlot> = emptyList(),
    val pads: List<PadState> = listOf(PadState("Filter", "Reverb", .2f, .7f), PadState("Delay", "Stutter", .2f, .8f)),
) {
    /** The effects, in order: the chain, or in XY mode each pad's two axes. */
    val slots: List<FxSlot>
        get() = if (xyMode) pads.flatMap { listOf(FxSlot(it.xFx, it.x), FxSlot(it.yFx, 1f - it.y)) } else chain
    val noiseAmount: Float get() = if (noiseOn) noise else 0f
    val isEmpty: Boolean get() = noiseAmount == 0f && slots.all { it.amount == 0f }
    /** The effects heard on [source] (an index of [FX_SOURCES]); none when its switch is off. */
    fun soundOff(): FxState = copy(sends = sends.toMutableList().also { it[FX_SOUND] = false })
    fun liveFor(source: Int): List<FxSlot> = if (sends.getOrElse(source) { false }) slots.filter { it.amount > 0f } else emptyList()
}

@Composable
private fun XYPad(label: String, pad: PadState, color: Color, onMove: (Float, Float) -> Unit, onAxis: (Boolean) -> Unit) {
    // Lighter than the page on a dark theme, darker on a light one, with clear grid lines.
    val surface = MaterialTheme.colorScheme.surfaceVariant
    val dark = surface.luminance() < .5f
    val bg = androidx.compose.ui.graphics.lerp(surface, if (dark) Color.White else Color.Black, if (dark) .12f else .08f)
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = if (dark) .4f else .35f)
    val move by rememberUpdatedState(onMove)
    BoxWithConstraints(Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(12.dp)).background(bg)
        .pointerInput(Unit) {
            detectTapGestures { move((it.x / size.width).coerceIn(0f, 1f), (it.y / size.height).coerceIn(0f, 1f)) }
        }
        .pointerInput(Unit) {
            detectDragGestures { change, _ ->
                change.consume()
                move((change.position.x / size.width).coerceIn(0f, 1f), (change.position.y / size.height).coerceIn(0f, 1f))
            }
        }) {
        Canvas(Modifier.matchParentSize()) {
            for (i in 1..3) {
                val w = if (i == 2) 3f else 2f  // the middle lines a little stronger
                drawLine(grid, Offset(size.width * i / 4, 0f), Offset(size.width * i / 4, size.height), w)
                drawLine(grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), w)
            }
            drawCircle(color, 15.dp.toPx(), Offset(pad.x * size.width, pad.y * size.height))
        }
        Text(label, color = color, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
        // Tap an axis label to put the chosen square's effect there.
        Text("X: ${pad.xFx} ${(pad.x * 100).roundToInt()}%", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(Alignment.BottomStart).clickable { onAxis(true) }.padding(8.dp))
        Text("Y: ${pad.yFx} ${((1 - pad.y) * 100).roundToInt()}%", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(Alignment.TopEnd).clickable { onAxis(false) }.padding(8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FxPage(state: FxState, hasSound: Boolean, busy: Boolean, onState: (FxState) -> Unit, onApply: () -> Unit) {
    var picked by remember { mutableStateOf<String?>(null) }
    Text("Plays through the effects:", fontSize = 12.sp, color = LocalAppColors.current.muted)
    FX_SOURCES.chunked(2).forEachIndexed { r, pair ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            pair.forEachIndexed { c, name ->
                val k = r * 2 + c
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Switch(checked = state.sends[k], onCheckedChange = { on ->
                        onState(state.copy(sends = state.sends.toMutableList().also { it[k] = on }))
                    })
                    Text(name, fontSize = 13.sp)
                }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = state.noiseOn, onClick = { onState(state.copy(noiseOn = !state.noiseOn)) }, label = { Text("Noise reduction", fontSize = 12.sp) })
        Slider(value = state.noise, onValueChange = { onState(state.copy(noise = it)) }, modifier = Modifier.weight(1f))
        Text("${(state.noise * 100).roundToInt()}%", fontSize = 12.sp)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(selected = !state.xyMode, onClick = { onState(state.copy(xyMode = false)) }, label = { Text("Chain") })
        FilterChip(selected = state.xyMode, onClick = { onState(state.copy(xyMode = true)) }, label = { Text("2 XY pads") })
        if (busy) Text("Cleaning...", fontSize = 12.sp, color = LocalAppColors.current.muted)
    }
    if (!state.xyMode) {
        if (state.chain.isEmpty()) Text("Add effects below. They play in order, top to bottom.", fontSize = 12.sp, color = LocalAppColors.current.muted)
        state.chain.forEachIndexed { i, slot ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(slot.name, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("${(slot.amount * 100).roundToInt()}%", fontSize = 12.sp, modifier = Modifier.padding(end = 8.dp))
                    if (i > 0) Text("▲", fontSize = 14.sp, modifier = Modifier.clickable {
                        onState(state.copy(chain = state.chain.toMutableList().also { c -> c.add(i - 1, c.removeAt(i)) }))
                    }.padding(4.dp))
                    Text("Remove", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onState(state.copy(chain = state.chain.filterIndexed { k, _ -> k != i })) }.padding(4.dp))
                }
                Slider(value = slot.amount, onValueChange = { v ->
                    onState(state.copy(chain = state.chain.toMutableList().also { c -> c[i] = slot.copy(amount = v) }))
                })
            }
        }
        Text("Tap a square to add it to the chain, tap again to take it out.", fontSize = 12.sp, color = LocalAppColors.current.muted)
        EffectGrid({ fx -> state.chain.any { it.name == fx } }) { fx ->
            onState(state.copy(chain = if (state.chain.any { it.name == fx }) state.chain.filter { it.name != fx } else state.chain + FxSlot(fx)))
        }
    } else {
        val colours = listOf(MaterialTheme.colorScheme.primary, Color(0xFF56C2D6))
        state.pads.forEachIndexed { k, pad ->
            XYPad("Pad ${k + 1}", pad, colours[k], { x, y ->
                onState(state.copy(pads = state.pads.toMutableList().also { it[k] = pad.copy(x = x, y = y) }))
            }) { isX ->
                val fx = picked ?: return@XYPad
                onState(state.copy(pads = state.pads.toMutableList().also { it[k] = if (isX) pad.copy(xFx = fx) else pad.copy(yFx = fx) }))
                picked = null
            }
        }
        Text(if (picked == null) "Tap a square to choose an effect, then where it goes." else "Put $picked on:",
            fontSize = 12.sp, color = if (picked == null) LocalAppColors.current.muted else MaterialTheme.colorScheme.onSurface)
        picked?.let { fx ->
            // Where the picked effect goes: an axis of a pad, in that pad's colour.
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                state.pads.forEachIndexed { k, pad ->
                    listOf(true, false).forEach { isX ->
                        Button(
                            onClick = {
                                onState(state.copy(pads = state.pads.toMutableList().also { it[k] = if (isX) pad.copy(xFx = fx) else pad.copy(yFx = fx) }))
                                picked = null
                            },
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = colours[k], contentColor = Color(0xFF16181C)),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Pad ${k + 1} ${if (isX) "X" else "Y"}", fontSize = 11.sp, maxLines = 1) }
                    }
                }
            }
        }
        // Each square in the colour of the pad it is on (both colours if on both pads).
        EffectGrid(
            { fx -> state.pads.indices.filter { k -> fx == state.pads[k].xFx || fx == state.pads[k].yFx }.map { colours[it] } },
            { fx -> fx == picked },
        ) { fx -> picked = if (picked == fx) null else fx }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!state.isEmpty) {
            OutlinedButton(onClick = { onState(FxState(pads = state.pads, xyMode = state.xyMode, sends = state.sends, saveWithFx = state.saveWithFx)) }) { Text("Clear effects") }
        }
        Button(onClick = onApply, enabled = hasSound && state.liveFor(FX_SOUND).isNotEmpty()) { Text("Apply to sound") }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(checked = state.saveWithFx, onCheckedChange = { onState(state.copy(saveWithFx = it)) })
        Text(if (state.saveWithFx) "Save and export with effects" else "Save and export without effects (dry)", fontSize = 13.sp)
    }
    Text("Effects play live as you move them. " +
        "Apply to sound writes them into the loaded sound and switches Sound off, so they are not heard twice. " +
        "Noise reduction cleans the loaded sound.", fontSize = 11.sp, color = LocalAppColors.current.muted)
}

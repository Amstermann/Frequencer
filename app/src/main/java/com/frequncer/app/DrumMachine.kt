package com.frequncer.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full sequencer, one lane (drum row): steps per quarter note (1 = 1/4, 2 = 1/8, 3 = 1/8T,
 * 4 = 1/16, 6 = 1/16T, 8 = 1/32), how many steps before it loops (1..16), direction
 * (0 forward, 1 backward, 2 pendulum, 3 random) and swing (0..1).
 */
data class Lane(val perQuarter: Int = 4, val length: Int = 16, val direction: Int = 0, val swing: Float = 0f) {
    val rateLabel: String get() = RATES.firstOrNull { it.second == perQuarter }?.first ?: "1/16"
    companion object {
        val RATES = listOf("1/4" to 1, "1/8" to 2, "1/8T" to 3, "1/16" to 4, "1/16T" to 6, "1/32" to 8)
        val DIRECTIONS = listOf("Forward", "Backward", "Pendulum", "Random")
    }
}

/**
 * Full sequencer, one step of one lane: loudness, chance it plays (0..1), roll (1..4 hits in
 * the step), nudge (ms, late > 0), pitch (semitones) and decay (0..1 of the sound's length).
 */
data class StepSet(val vel: Float = 1f, val chance: Float = 1f, val roll: Int = 1, val nudgeMs: Float = 0f, val pitch: Int = 0, val decay: Float = 1f)

private fun defaultSteps() = List(DrumType.entries.size) { List(16) { StepSet() } }

/** Pad used to preview a sound (hit squares, my sounds) without touching the kit. */
const val PREVIEW_PAD = 6

/** Plays a sound once on the preview pad. */
fun preview(samples: FloatArray, sampleRate: Int) {
    if (samples.isEmpty()) return
    NativeAudio.loadPad(PREVIEW_PAD, samples, sampleRate)
    NativeAudio.triggerPad(PREVIEW_PAD)
}

/**
 * The drum machine: a kit of six sounds (pads 0..5) and a 16-step pattern the engine plays.
 * State lives here (not in a composable) so it survives switching screens. Changes made with
 * [edit] can be undone.
 */
class DrumMachine(private val library: SoundLibrary, private val undo: UndoStack) {
    val types = DrumType.entries
    var kit by mutableStateOf<List<KitSound?>>(List(types.size) { null })
        private set
    /** Drums (row numbers) whose sound stays when Home's Spin or Random kit picks new ones. */
    var soundLocks by mutableStateOf(setOf<Int>())
    fun toggleLock(i: Int) { soundLocks = if (i in soundLocks) soundLocks - i else soundLocks + i }
    /** One 16-bit step mask per drum row. */
    var rows by mutableStateOf(List(types.size) { 0 })
        private set
    var bpm by mutableFloatStateOf(120f)
        private set
    var playing by mutableStateOf(false)
        private set
    var savedKits by mutableStateOf<List<SavedKit>>(emptyList())
        private set
    /** Groove feel taken from a song (timing + loudness per step), null = straight. */
    var feel by mutableStateOf<GrooveFeel?>(null)
        private set
    var feelOn by mutableStateOf(false)
        private set

    init {
        // A basic beat so Play makes sense straight away: kick 1 and 3, snare 2 and 4, 8th hats.
        setPattern(listOf(0x0101, 0x1010, 0x5555))
        NativeAudio.seqSetBpm(bpm)
        refreshKits()
    }

    private data class SeqState(val lanes: List<Lane>, val steps: List<List<StepSet>>, val swing: Float, val humanize: Float)
    private class State(val kit: List<KitSound?>, val rows: List<Int>, val bpm: Float, val feel: GrooveFeel?, val feelOn: Boolean, val seq: SeqState)

    private fun seqState() = SeqState(lanes, stepSets, globalSwing, humanize)
    private fun state() = State(kit, rows, bpm, feel, feelOn, seqState())

    // ---- Full sequencer: lanes, per-step settings, global swing and humanize ----
    var lanes by mutableStateOf(List(types.size) { Lane() })
        private set
    var stepSets by mutableStateOf(defaultSteps())
        private set
    var globalSwing by mutableFloatStateOf(0f)
        private set
    var humanize by mutableFloatStateOf(0f)
        private set

    fun setLane(row: Int, lane: Lane) {
        if (row !in types.indices) return
        val l = lane.copy(length = lane.length.coerceIn(1, 16), direction = lane.direction.coerceIn(0, 3), swing = lane.swing.coerceIn(0f, 1f))
        lanes = lanes.toMutableList().also { it[row] = l }
        NativeAudio.seqSetLane(row, l.perQuarter, l.length, l.direction, l.swing)
    }

    fun setStepSet(row: Int, step: Int, p: StepSet) {
        if (row !in types.indices || step !in 0 until 16) return
        val c = p.copy(vel = p.vel.coerceIn(0.05f, 1f), chance = p.chance.coerceIn(0f, 1f), roll = p.roll.coerceIn(1, 4),
            nudgeMs = p.nudgeMs.coerceIn(-60f, 60f), pitch = p.pitch.coerceIn(-24, 24), decay = p.decay.coerceIn(0.05f, 1f))
        stepSets = stepSets.toMutableList().also { rowList -> rowList[row] = rowList[row].toMutableList().also { it[step] = c } }
        NativeAudio.seqSetVelocity(row, step, c.vel)
        NativeAudio.seqSetStepParams(row, step, c.chance, c.roll, c.nudgeMs, c.pitch.toFloat(), c.decay)
    }

    fun setGlobal(swing: Float, humanizeAmount: Float) {
        globalSwing = swing.coerceIn(0f, 1f)
        humanize = humanizeAmount.coerceIn(0f, 1f)
        NativeAudio.seqSetGlobal(globalSwing, humanize)
    }

    private fun applySeq(s: SeqState) {
        s.lanes.forEachIndexed { r, l -> if (l != lanes[r]) setLane(r, l) }
        s.steps.forEachIndexed { r, row -> row.forEachIndexed { st, p -> if (p != stepSets[r][st]) setStepSet(r, st, p) } }
        if (s.swing != globalSwing || s.humanize != humanize) setGlobal(s.swing, s.humanize)
    }

    /** Lane [row]'s steps moved one place later (+1) or earlier (-1), within its length, with their settings. */
    fun shiftLane(row: Int, by: Int) {
        val len = lanes[row].length
        val mask = rows[row]
        val sets = stepSets[row]
        val newSets = sets.toMutableList()
        var m = mask and ((1 shl len) - 1).inv()
        for (s in 0 until len) {
            val to = Math.floorMod(s + by, len)
            if ((mask shr s) and 1 == 1) m = m or (1 shl to)
            newSets[to] = sets[s]
        }
        rows = rows.toMutableList().also { it[row] = m }
        for (s in 0 until 16) {
            NativeAudio.seqSetStep(row, s, (m shr s) and 1 == 1)
            if (newSets[s] != sets[s]) setStepSet(row, s, newSets[s])
        }
    }

    /** Random hits on lane [row] (about [density] of its steps), with new loudness. */
    fun randomLane(row: Int, density: Float = .4f) {
        val r = kotlin.random.Random(System.nanoTime())
        var m = 0
        for (s in 0 until lanes[row].length) if (r.nextFloat() < density) m = m or (1 shl s)
        rows = rows.toMutableList().also { it[row] = m }
        for (s in 0 until 16) {
            NativeAudio.seqSetStep(row, s, (m shr s) and 1 == 1)
            setStepSet(row, s, stepSets[row][s].copy(vel = .5f + r.nextFloat() * .5f))
        }
    }

    /** Clears lane [row]: no hits, every step back to plain. */
    fun clearLane(row: Int) {
        rows = rows.toMutableList().also { it[row] = 0 }
        for (s in 0 until 16) {
            NativeAudio.seqSetStep(row, s, false)
            if (stepSets[row][s] != StepSet()) setStepSet(row, s, StepSet())
        }
    }

    /** Saves the sequencer settings as JSON text (for saved kits). */
    fun seqJson(): String {
        val o = org.json.JSONObject()
        o.put("swing", globalSwing.toDouble()).put("humanize", humanize.toDouble())
        o.put("lanes", org.json.JSONArray(lanes.map {
            org.json.JSONObject().put("q", it.perQuarter).put("len", it.length).put("dir", it.direction).put("swing", it.swing.toDouble())
        }))
        o.put("steps", org.json.JSONArray(stepSets.map { row ->
            org.json.JSONArray(row.map {
                org.json.JSONArray(listOf(it.vel.toDouble(), it.chance.toDouble(), it.roll, it.nudgeMs.toDouble(), it.pitch, it.decay.toDouble()))
            })
        }))
        return o.toString()
    }

    /** Loads settings saved by [seqJson]; anything missing is plain. */
    private fun seqFromJson(text: String?): SeqState {
        val plain = SeqState(List(types.size) { Lane() }, defaultSteps(), 0f, 0f)
        if (text == null) return plain
        return runCatching {
            val o = org.json.JSONObject(text)
            val ls = o.optJSONArray("lanes")
            val ss = o.optJSONArray("steps")
            SeqState(
                List(types.size) { r ->
                    ls?.optJSONObject(r)?.let { Lane(it.optInt("q", 4), it.optInt("len", 16), it.optInt("dir", 0), it.optDouble("swing", 0.0).toFloat()) } ?: Lane()
                },
                List(types.size) { r ->
                    List(16) { st ->
                        ss?.optJSONArray(r)?.optJSONArray(st)?.let {
                            StepSet(it.optDouble(0, 1.0).toFloat(), it.optDouble(1, 1.0).toFloat(), it.optInt(2, 1), it.optDouble(3, 0.0).toFloat(), it.optInt(4, 0), it.optDouble(5, 1.0).toFloat())
                        } ?: StepSet()
                    }
                },
                o.optDouble("swing", 0.0).toFloat(),
                o.optDouble("humanize", 0.0).toFloat(),
            )
        }.getOrDefault(plain)
    }

    private fun restore(s: State) {
        s.kit.forEachIndexed { i, k -> if (k !== kit[i]) setSound(i, k) }
        if (s.rows != rows) setPattern(s.rows)
        if (s.bpm != bpm) changeBpm(s.bpm)
        if (s.feel !== feel || s.feelOn != feelOn) setFeel(s.feel, s.feelOn)
        if (s.seq != seqState()) applySeq(s.seq)
    }

    /** Plays the pattern with this groove's timing and loudness (or straight with null / off). */
    fun setFeel(f: GrooveFeel?, on: Boolean = f != null) {
        feel = f
        feelOn = on && f != null
        NativeAudio.seqSetFeel(feelOn, f?.offsetsMs ?: FloatArray(16), f?.velocities ?: FloatArray(96))
    }

    /** The drum machine plays a song's groove: its pattern, tempo, timing and loudness. */
    fun useGroove(g: Groove) {
        setPattern(g.pattern)
        changeBpm(g.bpm.coerceIn(60f, 200f).toInt().toFloat())
        setFeel(GrooveFeel(g.source, g.offsetsMs, g.velocities))
    }

    /** Runs [block] as one undoable change called [label]. */
    fun <T> edit(label: String, block: () -> T): T {
        val before = state()
        val result = block()
        val after = state()
        if (after.kit != before.kit || after.rows != before.rows || after.bpm != before.bpm ||
            after.feel !== before.feel || after.feelOn != before.feelOn || after.seq != before.seq
        ) {
            undo.add(label, "drums", { restore(before) }, { restore(after) })
        }
        return result
    }

    private var dragBefore: State? = null

    /** Start of a drag (faders, knobs): the change is recorded as one undo step by [endEdit]. */
    fun beginEdit() {
        if (dragBefore == null) dragBefore = state()
    }

    fun endEdit(label: String) {
        val before = dragBefore ?: return
        dragBefore = null
        val after = state()
        if (after.rows != before.rows || after.seq != before.seq || after.bpm != before.bpm) {
            undo.add(label, "drums", { restore(before) }, { restore(after) })
        }
    }

    /** Records a tempo change made by dragging the slider (it changes live while dragging). */
    fun recordBpmChange(from: Float) {
        val to = bpm
        if (from != to) undo.add("Tempo ${to.toInt()} BPM", "drums", { changeBpm(from) }, { changeBpm(to) })
    }

    fun refreshKits() {
        savedKits = library.kits()
    }

    fun setSound(i: Int, sound: KitSound?) {
        kit = kit.toMutableList().also { it[i] = sound }
        loadPad(i)
    }

    /** Kit mixer: level, mute and solo per drum (solo wins). Applies to the pads, the pattern and the export. */
    var channels by mutableStateOf(List(types.size) { MixChannel() })
        private set

    fun setChannel(i: Int, ch: MixChannel) {
        channels = channels.toMutableList().also { it[i] = ch }
        // Solo affects every pad, so all are reloaded (drum hits are short).
        types.indices.forEach { loadPad(it) }
    }

    private fun gain(i: Int): Float {
        val ch = channels[i]
        val audible = if (channels.any { it.solo }) ch.solo else !ch.mute
        return if (audible) ch.level else 0f
    }

    /** The drum's sound as the kit mixer sets it: tune, length (with a short fade) and level. */
    private fun mixed(i: Int): FloatArray {
        val sound = kit[i] ?: return FloatArray(0)
        val ch = channels[i]
        var x = sound.samples
        if (ch.semitones != 0) x = Dsp.resample(x, Math.pow(2.0, ch.semitones / 12.0).toFloat())
        if (ch.length < .999f && x.isNotEmpty()) {
            val n = (x.size * ch.length).toInt().coerceIn(1, x.size)
            val fade = minOf(n, sound.sampleRate / 200)   // 5 ms
            x = x.copyOf(n)
            for (k in 0 until fade) x[n - 1 - k] *= k.toFloat() / fade
        }
        val g = gain(i)
        return if (g == 1f) x else FloatArray(x.size) { (x[it] * g).coerceIn(-1f, 1f) }
    }

    private fun loadPad(i: Int) {
        NativeAudio.loadPad(i, mixed(i), kit[i]?.sampleRate ?: 44100)
        NativeAudio.setPadPan(i, channels[i].pan)
    }

    fun hit(i: Int) = NativeAudio.triggerPad(i)

    fun isOn(row: Int, step: Int) = (rows[row] shr step) and 1 == 1

    fun toggle(row: Int, step: Int) {
        val on = !isOn(row, step)
        rows = rows.toMutableList().also { it[row] = if (on) it[row] or (1 shl step) else it[row] and (1 shl step).inv() }
        NativeAudio.seqSetStep(row, step, on)
    }

    fun setPattern(masks: List<Int>) {
        rows = masks.take(types.size).let { it + List(types.size - it.size) { 0 } }
        for (r in types.indices) for (s in 0 until 16) NativeAudio.seqSetStep(r, s, (rows[r] shr s) and 1 == 1)
    }

    fun clearPattern() = setPattern(List(types.size) { 0 })

    // ---- 8 patterns (A to H), each with its own hi-hat velocity lane ----
    var patternIndex by mutableIntStateOf(0)
        private set
    private val slots = MutableList(8) { List(types.size) { 0 } }
    private val seqSlots = MutableList(8) { SeqState(List(types.size) { Lane() }, defaultSteps(), 0f, 0f) }
    /** Hi-hat loudness per step (0..1) of the pattern being played. */
    val hatVelocity: List<Float> get() = stepSets[DrumType.HIHAT.ordinal].map { it.vel }

    /** Keeps the current pattern in its slot and switches to pattern [k] (0 = A). */
    fun selectPattern(k: Int) {
        if (k == patternIndex || k !in slots.indices) return
        slots[patternIndex] = rows
        seqSlots[patternIndex] = seqState()
        patternIndex = k
        setPattern(slots[k])
        applySeq(seqSlots[k])
    }

    /** Copies the current pattern into pattern [k] (keeps playing the current one). */
    fun copyPatternTo(k: Int) {
        if (k !in slots.indices) return
        slots[k] = rows
        seqSlots[k] = seqState()
    }

    fun setHatVelocity(step: Int, v: Float) {
        if (step !in 0 until 16) return
        val hat = DrumType.HIHAT.ordinal
        setStepSet(hat, step, stepSets[hat][step].copy(vel = v))
    }

    fun changeBpm(value: Float) {
        bpm = value
        NativeAudio.seqSetBpm(value)
    }

    fun togglePlay() {
        if (playing) NativeAudio.seqStop() else NativeAudio.seqPlay()
        playing = !playing
    }

    fun stop() {
        NativeAudio.seqStop()
        playing = false
    }

    /** Picks a random sound for every drum from its my-sounds folder. Returns the empty folders. */
    fun randomKit(): List<DrumType> {
        val empty = mutableListOf<DrumType>()
        types.forEachIndexed { i, type ->
            val files = library.sounds(type)
            if (i in soundLocks && kit[i] != null) return@forEachIndexed
            if (files.isEmpty()) empty += type else setSound(i, library.load(files.random()))
        }
        return empty
    }

    fun saveKit(): SavedKit {
        val saved = library.saveKit(kit, rows.toIntArray(), bpm, seqJson())
        // Sounds that were only in memory are files now: remember that.
        kit = kit.mapIndexed { i, s ->
            val f = saved.sounds[i]
            if (s != null && s.file == null && f != null) KitSound(f.nameWithoutExtension, s.samples, s.sampleRate, f) else s
        }
        refreshKits()
        return saved
    }

    /** Loads a saved kit: its sounds, pattern and tempo. Returns sounds whose files are gone. */
    fun loadKit(saved: SavedKit): Int {
        var missing = 0
        saved.sounds.forEachIndexed { i, f ->
            if (f == null) setSound(i, null)
            else if (f.exists()) setSound(i, library.load(f))
            else { setSound(i, null); missing++ }
        }
        setPattern(saved.rows.toList())
        changeBpm(saved.bpm)
        applySeq(seqFromJson(saved.seq))
        return missing
    }

    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    fun exportMidi(bars: Int): String {
        val bytes = NativeAudio.drumMidi(rows.toIntArray(), bars, bpm)
        return library.export("Frequncer ${bpm.toInt()}bpm ${bars}bar ${stamp()}.mid", "audio/midi", bytes)
    }

    /** The app's live effects, applied to the exported loop. */
    var outputFx: ((FloatArray, Int) -> FloatArray)? = null

    fun exportAudio(bars: Int): String {
        val sounds = Array(types.size) { mixed(it) }
        val rates = IntArray(types.size) { kit[it]?.sampleRate ?: 44100 }
        // Loudness per row and step, as set in the velocity lanes.
        val velocities = FloatArray(types.size * 16) { stepSets[it / 16][it % 16].vel }
        val loop = NativeAudio.renderDrumLoop(sounds, rates, rows.toIntArray(), bars, bpm, 44100, velocities)
        val bytes = NativeAudio.encodeWav(outputFx?.invoke(loop, 44100) ?: loop, 44100)
        return library.export("Frequncer ${bpm.toInt()}bpm ${bars}bar ${stamp()}.wav", "audio/wav", bytes)
    }
}

/**
 * Knob left of the hat velocity lane: turning it up makes the hats' loudness more random
 * (each turn starts from the lane as it was, with new random amounts); back to 0 = as drawn.
 * Double-tap for a new random pattern at the same amount.
 */
@Composable
private fun RandomKnob(dm: DrumMachine, colour: Color) {
    var amount by remember { mutableFloatStateOf(0f) }
    var base by remember { mutableStateOf(dm.hatVelocity) }
    var rolls by remember { mutableStateOf(List(16) { kotlin.random.Random.nextFloat() }) }
    fun applyAmount(a: Float) {
        amount = a
        for (st in 0 until 16) dm.setHatVelocity(st, base[st] * (1f - a * rolls[st]))
    }
    Column(Modifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier.size(34.dp)
                .pointerInput(Unit) {
                    detectDragGestures(onDragStart = {
                        // A new turn: start from the lane as it is now (or as drawn, if the knob was at 0).
                        if (amount == 0f) base = dm.hatVelocity
                        rolls = List(16) { kotlin.random.Random.nextFloat() }
                    }) { change, drag ->
                        change.consume()
                        applyAmount((amount - drag.y / 120.dp.toPx()).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        rolls = List(16) { kotlin.random.Random.nextFloat() }
                        applyAmount(amount)
                    })
                },
        ) {
            val r = size.minDimension / 2 - 3f
            val c = Offset(size.width / 2, size.height / 2)
            val box = androidx.compose.ui.geometry.Size(2 * r, 2 * r)
            val tl = Offset(c.x - r, c.y - r)
            drawCircle(Color(0xFF101216), r + 2f, c)
            drawArc(Color(0x33FFFFFF), 135f, 270f, false, tl, box, style = androidx.compose.ui.graphics.drawscope.Stroke(4f))
            drawArc(colour, 135f, (amount * 270f).coerceAtLeast(2f), false, tl, box, style = androidx.compose.ui.graphics.drawscope.Stroke(4f))
            val a = Math.toRadians((135f + amount * 270f).toDouble())
            drawLine(Color.White, c, Offset(c.x + (r - 3f) * Math.cos(a).toFloat(), c.y + (r - 3f) * Math.sin(a).toFloat()), 3f)
        }
        Text("Rand ${(amount * 100).toInt()}%", fontSize = 8.sp, maxLines = 1)
    }
}

/** Timing (ms per step) and loudness (6 rows x 16 steps) of a groove found in [source]. */
class GrooveFeel(val source: String, val offsetsMs: FloatArray, val velocities: FloatArray)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DrumMachineScreen(dm: DrumMachine, onPick: (Int) -> Unit = {}, onFull: () -> Unit = {}, onStatus: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(-1) }
    var bars by remember { mutableIntStateOf(1) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(dm.playing) {
        while (dm.playing) {
            withFrameNanos { }
            step = NativeAudio.seqCurrentStep()
        }
        step = -1
    }

    fun work(label: String, block: () -> String) {
        busy = true
        onStatus("$label...")
        scope.launch {
            val msg = try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: Throwable) {
                "$label failed: ${e.message}"
            }
            onStatus(msg)
            busy = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Kit", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            dm.types.forEachIndexed { i, type ->
                val sound = dm.kit[i]
                Box(
                    Modifier
                        .size(width = 64.dp, height = 56.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (sound != null) Color(type.color).copy(alpha = 0.45f) else Color(0xFF2A2D33))
                        .pointerInput(sound) { detectTapGestures(onPress = { if (sound != null) { dm.hit(i); onPick(i) } }) },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(type.label, fontSize = 13.sp, color = Color.White)
                        Text(
                            sound?.name ?: "empty",
                            fontSize = 10.sp,
                            color = Color.LightGray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                work("Picking a random kit") {
                    val empty = dm.edit("Random kit") { dm.randomKit() }
                    if (empty.size == dm.types.size) "My sounds is empty: add hits first (Sound screen)"
                    else if (empty.isEmpty()) "Random kit loaded"
                    else "Random kit loaded (no saved ${empty.joinToString { it.label }} yet)"
                }
            }, enabled = !busy) { Text("Random kit") }
            OutlinedButton(onClick = {
                work("Saving kit") { "Saved as ${dm.saveKit().name}" }
            }, enabled = !busy && dm.kit.any { it != null }) { Text("Save kit") }
        }
        if (dm.savedKits.isNotEmpty()) {
            Text("Saved kits (tap to load)", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                dm.savedKits.forEach { k ->
                    AssistChip(
                        onClick = {
                            work("Loading ${k.name}") {
                                val missing = dm.edit("Load ${k.name}") { dm.loadKit(k) }
                                if (missing == 0) "${k.name} loaded" else "${k.name} loaded ($missing sounds were deleted)"
                            }
                        },
                        label = { Text(k.name) },
                        enabled = !busy,
                    )
                }
            }
        }

        // Groove feel from a song: on/off.
        dm.feel?.let { f ->
            FilterChip(
                selected = dm.feelOn,
                onClick = { dm.edit(if (dm.feelOn) "Groove feel off" else "Groove feel on") { dm.setFeel(f, !dm.feelOn) } },
                label = { Text("Groove feel of ${f.source.take(30)}") },
            )
        }

        // F6: 8 patterns, A to H. Tap one to play and edit it; "Copy to next" starts a variation.
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            "ABCDEFGH".forEachIndexed { k, letter ->
                val on = dm.patternIndex == k
                Box(
                    Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (on) MaterialTheme.colorScheme.primary else LocalAppColors.current.surface2)
                        .clickable { dm.selectPattern(k) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$letter", fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        if (dm.patternIndex < 7) {
            OutlinedButton(onClick = {
                dm.copyPatternTo(dm.patternIndex + 1)
                onStatus("Pattern ${"ABCDEFGH"[dm.patternIndex]} copied to ${"ABCDEFGH"[dm.patternIndex + 1]}")
            }) { Text("Copy to ${"ABCDEFGH"[dm.patternIndex + 1]}") }
        }

        // Pattern: one row per drum, 16 steps; beats shaded in fours, the playing step lit.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Maximize: the full sequencer (rate, length, direction, swing per drum; velocity,
                // chance, roll, nudge, pitch, decay per step) with the phone held sideways.
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(LocalAppColors.current.surface2)
                        .clickable(onClickLabel = "Full screen sequencer") { onFull() },
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.material3.Icon(
                        Icons.of("M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"),
                        contentDescription = "Full screen sequencer",
                        modifier = Modifier.size(18.dp),
                    )
                }
            Text("Pattern ${"ABCDEFGH"[dm.patternIndex]}", style = MaterialTheme.typography.titleSmall)
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            dm.types.forEachIndexed { row, type ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Name, and a lock: a locked drum keeps its sound when Spin or Random kit runs.
                    val locked = row in dm.soundLocks
                    Row(Modifier.width(44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(type.label, fontSize = 10.sp, maxLines = 1, modifier = Modifier.weight(1f))
                        Text(
                            if (locked) "\uD83D\uDD12" else "\uD83D\uDD13",
                            fontSize = 10.sp,
                            color = if (locked) Color.Unspecified else Color.White.copy(alpha = .35f),
                            modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable { dm.toggleLock(row) }.padding(2.dp),
                        )
                    }
                    for (s in 0 until 16) {
                        val on = dm.isOn(row, s)
                        val base = if ((s / 4) % 2 == 0) Color(0xFF30353C) else Color(0xFF262A30)
                        Box(
                            Modifier
                                .padding(end = if (s % 4 == 3) 3.dp else 1.dp)
                                .size(width = 17.dp, height = 26.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(
                                    if (!on) base
                                    else {
                                        // With groove feel, quieter hits are paler.
                                        val v = dm.feel?.velocities?.getOrNull(row * 16 + s)?.takeIf { dm.feelOn && it > 0f } ?: 1f
                                        Color(type.color).copy(alpha = 0.35f + 0.65f * v)
                                    },
                                )
                                .then(if (s == step) Modifier.border(2.dp, Color.White, RoundedCornerShape(3.dp)) else Modifier)
                                .clickable { dm.edit("${type.label} step ${s + 1}") { dm.toggle(row, s) } },
                        )
                    }
                }
            }
        }
        // D5: hi-hat velocity lane. Drag up and down across the bars to set each step's loudness.
        Text("Hat velocity (drag the bars; turn the knob for random loudness, little to a lot)", style = MaterialTheme.typography.bodySmall)
        val hatColour = Color(DrumType.HIHAT.color)
        Row(verticalAlignment = Alignment.Bottom) {
        RandomKnob(dm, hatColour)
        Spacer(Modifier.width(4.dp))
        Row(
            Modifier.height(50.dp)
                .pointerInput(Unit) {
                    fun set(x: Float, y: Float) {
                        val step = (x / size.width * 16).toInt().coerceIn(0, 15)
                        dm.setHatVelocity(step, 1f - y / size.height)
                    }
                    detectDragGestures(onDragStart = { set(it.x, it.y) }) { change, _ ->
                        change.consume()
                        set(change.position.x, change.position.y)
                    }
                }
                .pointerInput(Unit) { detectTapGestures { set2 -> dm.setHatVelocity((set2.x / size.width * 16).toInt().coerceIn(0, 15), 1f - set2.y / size.height) } },
            verticalAlignment = Alignment.Bottom,
        ) {
            for (st in 0 until 16) {
                val on = dm.isOn(DrumType.HIHAT.ordinal, st)
                Box(
                    Modifier.padding(end = if (st % 4 == 3) 3.dp else 1.dp).width(17.dp)
                        .fillMaxHeight(if (on) dm.hatVelocity[st] else 0.1f)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (on) hatColour else Color(0xFF2E333B)),
                )
            }
        }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { dm.togglePlay() }) { Text(if (dm.playing) "Stop" else "Play") }
            OutlinedButton(onClick = { dm.edit("Clear pattern") { dm.clearPattern() } }) { Text("Clear") }
            Text("${dm.bpm.toInt()} BPM")
        }
        var bpmBefore by remember { mutableStateOf<Float?>(null) }
        Slider(
            value = dm.bpm,
            onValueChange = {
                if (bpmBefore == null) bpmBefore = dm.bpm
                dm.changeBpm(it.toInt().toFloat())
            },
            onValueChangeFinished = {
                bpmBefore?.let { dm.recordBpmChange(it) }
                bpmBefore = null
            },
            valueRange = 60f..200f,
        )

        Text("Export loop", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Bars:")
            listOf(1, 2, 4).forEach { b ->
                FilterChip(selected = bars == b, onClick = { bars = b }, label = { Text("$b") })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { work("Exporting MIDI") { "MIDI saved to ${dm.exportMidi(bars)}" } }, enabled = !busy) {
                Text("Export MIDI")
            }
            Button(
                onClick = { work("Exporting audio loop") { "Audio loop saved to ${dm.exportAudio(bars)}" } },
                enabled = !busy && dm.kit.any { it != null },
            ) { Text("Export audio") }
        }
        Spacer(Modifier.height(8.dp))
    }
}

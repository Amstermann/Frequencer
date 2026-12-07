package com.frequncer.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** What the fader bar under the lanes edits, for the picked lane. */
private enum class SeqTab(val label: String) { VEL("Vel"), CHANCE("Chance"), ROLL("Roll"), NUDGE("Nudge"), PITCH("Pitch"), DECAY("Decay") }

/** Steps sit at the same x in the lanes and in the fader bar: these margins are shared. */
private const val EDGE_DP = 10f

private fun stepX(s: Int, width: Float, edge: Float): Float = edge + (s + .5f) * (width - 2 * edge) / 16f

private fun stepAt(x: Float, width: Float, edge: Float): Int =
    ((x - edge) / ((width - 2 * edge) / 16f)).toInt().coerceIn(0, 15)

private fun DrawScope.diamond(c: Offset, r: Float, color: Color, filled: Boolean = true) {
    val p = Path().apply {
        moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close()
    }
    if (filled) drawPath(p, color) else drawPath(p, color, style = Stroke(2f))
}

/**
 * Full-screen drum sequencer, made for the phone held sideways (picked design X4 with the
 * Nudge, Pitch and Roll views of X5, X6 and X7): drum names on the left, the lanes with
 * diamond hits in the middle, and under them a fader bar whose faders sit exactly under their
 * steps. Right: the picked lane's Track settings, Global swing and humanize, and step tools.
 */
@Composable
fun FullSequencer(dm: DrumMachine, onClose: () -> Unit, transport: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val app = LocalAppColors.current
    var sel by remember { mutableIntStateOf(DrumType.HIHAT.ordinal) }
    var tab by remember { mutableStateOf(SeqTab.VEL) }
    // Each lane's playing step, read from the engine every frame while playing.
    var laneSteps by remember { mutableStateOf(List(6) { -1 }) }
    LaunchedEffect(dm.playing) {
        while (dm.playing) {
            withFrameNanos { }
            laneSteps = List(6) { NativeAudio.seqLaneStep(it) }
        }
        laneSteps = List(6) { -1 }
    }
    Column(Modifier.fillMaxSize().background(cs.background).padding(horizontal = 6.dp, vertical = 4.dp)) {
        // Top bar: leave full screen, patterns A to H, transport, tempo.
        Row(Modifier.fillMaxWidth().height(54.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(app.surface2).clickable(onClickLabel = "Leave full screen") { onClose() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.of("M9 4v5H4M15 4v5h5M9 20v-5H4M15 20v-5h5"), contentDescription = "Leave full screen", modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(6.dp))
            "ABCDEFGH".forEachIndexed { k, letter ->
                val on = dm.patternIndex == k
                Box(
                    Modifier.padding(end = 3.dp).size(26.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (on) cs.primary else app.surface2).clickable { dm.selectPattern(k) },
                    contentAlignment = Alignment.Center,
                ) { Text("$letter", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (on) cs.onPrimary else cs.onSurface) }
            }
            Box(Modifier.weight(1f)) { transport() }
            Text("%.1f".format(dm.bpm), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(" BPM", fontSize = 10.sp, color = app.muted)
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(Modifier.weight(.62f).fillMaxWidth()) {
                    LaneNames(dm, sel) { sel = it }
                    Lanes(dm, sel, tab, laneSteps, Modifier.weight(1f).fillMaxHeight()) { sel = it }
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.weight(.38f).fillMaxWidth()) {
                    TabList(tab) { tab = it }
                    FaderBar(dm, sel, tab, laneSteps[sel], Modifier.weight(1f).fillMaxHeight())
                }
            }
            Spacer(Modifier.width(6.dp))
            Column(
                Modifier.width(168.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                TrackPanel(dm, sel)
                GlobalPanel(dm)
                ToolsPanel(dm, sel, tab)
            }
        }
    }
}

@Composable
private fun LaneNames(dm: DrumMachine, sel: Int, onSelect: (Int) -> Unit) {
    val app = LocalAppColors.current
    Column(Modifier.width(112.dp).fillMaxHeight()) {
        dm.types.forEachIndexed { i, type ->
            val c = Color(type.color)
            val lane = dm.lanes[i]
            Row(
                Modifier.weight(1f).fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(6.dp))
                    .background(if (i == sel) app.surface2 else Color.Transparent).clickable { onSelect(i) }.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(18.dp).clip(CircleShape).background(c.copy(alpha = if (i == sel) 1f else .18f)),
                    contentAlignment = Alignment.Center,
                ) { Text("${i + 1}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (i == sel) Color(0xFF14161B) else c) }
                Spacer(Modifier.width(5.dp))
                Column {
                    Text(type.label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (i == sel) MaterialTheme.colorScheme.onSurface else c, maxLines = 1)
                    Text("${lane.rateLabel} · ${"→←⇄⚄"[lane.direction]} · ${lane.length}", fontSize = 9.sp, color = app.muted, maxLines = 1)
                }
            }
        }
    }
}

/** The lanes: tap a step to add or remove a hit, drag a lane's end bar to set its length. */
@Composable
private fun Lanes(dm: DrumMachine, sel: Int, tab: SeqTab, laneSteps: List<Int>, modifier: Modifier, onSelect: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val app = LocalAppColors.current
    val text = rememberTextMeasurer()
    val dmState by rememberUpdatedState(dm)
    Canvas(
        modifier.clip(RoundedCornerShape(8.dp)).pointerInput(Unit) {
            val edge = EDGE_DP * density
            awaitEachGesture {
                val down = awaitFirstDown()
                val d = dmState
                val row = (down.position.y / (size.height / 6f)).toInt().coerceIn(0, 5)
                val st = (size.width - 2 * edge) / 16f
                val endX = edge + d.lanes[row].length * st
                if (abs(down.position.x - endX) < 18.dp.toPx()) {
                    // Drag the end bar: the lane's length.
                    d.beginEdit()
                    onSelect(row)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull() ?: break
                        if (!ch.pressed) break
                        ch.consume()
                        val len = (((ch.position.x - edge) / st) + .5f).toInt().coerceIn(1, 16)
                        if (len != d.lanes[row].length) d.setLane(row, d.lanes[row].copy(length = len))
                    }
                    d.endEdit("${d.types[row].label} length ${d.lanes[row].length}")
                } else {
                    // A tap toggles the step (and picks the lane).
                    var moved = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull() ?: break
                        if ((ch.position - down.position).getDistance() > 24.dp.toPx()) moved = true
                        if (!ch.pressed) break
                    }
                    if (!moved) {
                        val s = stepAt(down.position.x, size.width.toFloat(), edge)
                        onSelect(row)
                        if (s < d.lanes[row].length) d.edit("${d.types[row].label} step ${s + 1}") { d.toggle(row, s) }
                    }
                }
            }
        },
    ) {
        val edge = EDGE_DP * density
        val rowH = size.height / 6f
        val st = (size.width - 2 * edge) / 16f
        // Beat numbers are in the fader bar; here: beat shading.
        for (b in 0 until 4) if (b % 2 == 1) drawRect(app.surface2.copy(alpha = .35f), Offset(edge + b * 4 * st, 0f), Size(4 * st, size.height))
        for (i in 0 until 6) {
            val c = Color(dm.types[i].color)
            val y = (i + .5f) * rowH
            val lane = dm.lanes[i]
            if (i == sel) drawRect(c.copy(alpha = .12f), Offset(edge - 4f, i * rowH + 2f), Size(lane.length * st + 8f, rowH - 4f))
            drawLine(if (i == sel) c else app.line, Offset(edge, y), Offset(edge + lane.length * st, y), if (i == sel) 2.5f else 1.5f)
            for (s in 0 until lane.length) {
                val x = stepX(s, size.width, edge)
                val tick = if (s % 4 == 0) rowH * .22f else rowH * .12f
                drawLine(app.muted.copy(alpha = if (s % 4 == 0) .7f else .35f), Offset(x, y - tick), Offset(x, y + tick), 1.5f)
            }
            // End bar (drag it) with the length.
            val ex = edge + lane.length * st
            drawLine(c, Offset(ex, y - rowH * .3f), Offset(ex, y + rowH * .3f), 5f)
            // Playhead of this lane.
            val now = laneSteps[i]
            if (now in 0 until lane.length) drawCircle(cs.onSurface.copy(alpha = .25f), rowH * .36f, Offset(stepX(now, size.width, edge), y))
            for (s in 0 until lane.length) {
                if (!dm.isOn(i, s)) continue
                val p = dm.stepSets[i][s]
                val nudge = p.nudgeMs / (60000f / dm.bpm / lane.perQuarter) * st
                val x = stepX(s, size.width, edge) + nudge
                val r = rowH * (.17f + .17f * p.vel)
                if (nudge != 0f) drawLine(c, Offset(stepX(s, size.width, edge), y), Offset(x, y), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
                diamond(Offset(x, y), r, c, filled = p.chance >= 1f)
                // Rolls: small diamonds after the hit.
                for (k in 1 until p.roll) diamond(Offset(x + k * st / p.roll, y), r * .45f, c)
                if (p.chance < 1f && tab == SeqTab.CHANCE) {
                    drawText(text, "${(p.chance * 100).roundToInt()}%", Offset(x + r + 2f, y - 7.sp.toPx()), TextStyle(fontSize = 8.sp, color = app.muted))
                }
            }
        }
    }
}

@Composable
private fun TabList(tab: SeqTab, onTab: (SeqTab) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val app = LocalAppColors.current
    Column(Modifier.width(112.dp).fillMaxHeight().padding(end = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SeqTab.entries.forEach { t ->
            val on = t == tab
            Box(
                Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (on) cs.primary else app.surface2.copy(alpha = .5f))
                    .clickable { onTab(t) }.padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) { Text(t.label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (on) cs.onPrimary else app.muted) }
        }
    }
}

/** 0..1 position of a step's value on its fader, and the label shown over it. */
private fun faderValue(p: StepSet, tab: SeqTab): Pair<Float, String> = when (tab) {
    SeqTab.VEL -> p.vel to "${(p.vel * 127).roundToInt()}"
    SeqTab.CHANCE -> p.chance to "${(p.chance * 100).roundToInt()}%"
    SeqTab.ROLL -> p.roll / 4f to "×${p.roll}"
    SeqTab.NUDGE -> (.5f + p.nudgeMs / 120f) to (if (p.nudgeMs == 0f) "0" else "%+d".format(p.nudgeMs.roundToInt()))
    SeqTab.PITCH -> (.5f + p.pitch / 48f) to (if (p.pitch == 0) "0" else "%+d".format(p.pitch))
    SeqTab.DECAY -> p.decay to "${(p.decay * 100).roundToInt()}%"
}

private fun withFader(p: StepSet, tab: SeqTab, v: Float): StepSet = when (tab) {
    SeqTab.VEL -> p.copy(vel = v.coerceIn(.05f, 1f))
    SeqTab.CHANCE -> p.copy(chance = (v * 20).roundToInt() / 20f)
    SeqTab.ROLL -> p.copy(roll = (v * 4 + .5f).toInt().coerceIn(1, 4))
    SeqTab.NUDGE -> p.copy(nudgeMs = ((v - .5f) * 120f).roundToInt().toFloat().coerceIn(-60f, 60f).let { if (abs(it) < 3) 0f else it })
    SeqTab.PITCH -> p.copy(pitch = ((v - .5f) * 48f).roundToInt().coerceIn(-24, 24))
    SeqTab.DECAY -> p.copy(decay = v.coerceIn(.05f, 1f))
}

/**
 * The picked lane's steps as faders, each exactly under its step: draw across them with a
 * finger. Nudge and Pitch go up or down from the middle line; Roll is 4 stacked blocks.
 */
@Composable
private fun FaderBar(dm: DrumMachine, row: Int, tab: SeqTab, playing: Int, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val app = LocalAppColors.current
    val text = rememberTextMeasurer()
    val c = Color(dm.types[row].color)
    val rowState by rememberUpdatedState(row)
    val tabState by rememberUpdatedState(tab)
    val dmState by rememberUpdatedState(dm)
    Canvas(
        modifier.clip(RoundedCornerShape(8.dp)).background(app.surface2.copy(alpha = .45f)).pointerInput(Unit) {
            val edge = EDGE_DP * density
            val top = 14.dp.toPx()
            val bottom = 6.dp.toPx()
            fun set(pos: Offset) {
                val d = dmState
                val r = rowState
                val s = stepAt(pos.x, size.width.toFloat(), edge)
                if (s >= d.lanes[r].length || !d.isOn(r, s)) return
                val v = (1f - (pos.y - top) / (size.height - top - bottom)).coerceIn(0f, 1f)
                val now = d.stepSets[r][s]
                val next = withFader(now, tabState, v)
                if (next != now) d.setStepSet(r, s, next)
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                dmState.beginEdit()
                set(down.position)
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull() ?: break
                    if (!ch.pressed) break
                    ch.consume()
                    set(ch.position)
                }
                dmState.endEdit("${dmState.types[rowState].label} ${tabState.label.lowercase()}")
            }
        },
    ) {
        val edge = EDGE_DP * density
        val top = 14.dp.toPx()
        val bottom = 6.dp.toPx()
        val span = size.height - top - bottom
        val st = (size.width - 2 * edge) / 16f
        val bipolar = tab == SeqTab.NUDGE || tab == SeqTab.PITCH
        val mid = top + span / 2
        if (bipolar) drawLine(app.line, Offset(edge, mid), Offset(size.width - edge, mid), 1.5f)
        val lane = dm.lanes[row]
        for (s in 0 until 16) {
            val x = stepX(s, size.width, edge)
            // Dotted guide from the step above down through its fader (X4).
            drawLine(app.muted.copy(alpha = .25f), Offset(x, 0f), Offset(x, size.height), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 5f)))
            if (s == playing) drawRect(cs.onSurface.copy(alpha = .07f), Offset(x - st / 2, 0f), Size(st, size.height))
            if (s >= lane.length) continue
            if (!dm.isOn(row, s)) {
                diamond(Offset(x, size.height - bottom), 3.dp.toPx(), app.line)
                continue
            }
            val p = dm.stepSets[row][s]
            val (v, label) = faderValue(p, tab)
            when {
                tab == SeqTab.ROLL -> {
                    val bh = (span - 6f) / 4f
                    for (k in 0 until 4) {
                        val y = size.height - bottom - (k + 1) * bh - k * 2f
                        drawRoundRect(if (k < p.roll) c else app.line, Offset(x - st * .32f, y), Size(st * .64f, bh),
                            androidx.compose.ui.geometry.CornerRadius(3f))
                    }
                }
                bipolar -> {
                    val y = top + (1f - v) * span
                    drawLine(app.line, Offset(x, top), Offset(x, top + span), 4f)
                    drawLine(c, Offset(x, mid), Offset(x, y), 4f)
                    diamond(Offset(x, y), 5.dp.toPx(), c)
                }
                else -> {
                    val y = top + (1f - v) * span
                    for (g in 0..8) {
                        val gy = top + g * span / 8f
                        drawLine(app.line, Offset(x - 4.dp.toPx(), gy), Offset(x + 4.dp.toPx(), gy), 1f)
                    }
                    drawLine(c, Offset(x, top + span), Offset(x, y), 3f)
                    diamond(Offset(x, y), 5.dp.toPx(), c)
                }
            }
            val m = text.measure(label, TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold, color = cs.onSurface))
            drawText(m, topLeft = Offset(x - m.size.width / 2f, 1f))
        }
    }
}

/** Small knob: drag up or right to turn up. [onEnd] when let go (for undo). */
@Composable
private fun MiniKnob(label: String, value: Float, text: String, color: Color, onStart: () -> Unit, onChange: (Float) -> Unit, onEnd: () -> Unit) {
    val app = LocalAppColors.current
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 9.sp, color = app.muted, maxLines = 1)
        Canvas(
            Modifier.size(34.dp).pointerInput(Unit) {
                detectDragGestures(onDragStart = { onStart() }, onDragEnd = { onEnd() }, onDragCancel = { onEnd() }) { p, drag ->
                    p.consume()
                    change((current + (drag.x - drag.y) / 250f).coerceIn(0f, 1f))
                }
            },
        ) {
            val sw = size.minDimension * .1f
            val r = size.minDimension / 2f - sw
            val tl = Offset(center.x - r, center.y - r)
            drawArc(app.surface2, 135f, 270f, false, tl, Size(2 * r, 2 * r), style = Stroke(sw))
            drawArc(color, 135f, 270f * value, false, tl, Size(2 * r, 2 * r), style = Stroke(sw))
            val a = Math.toRadians(135.0 + 270.0 * value)
            drawLine(color, center, Offset(center.x + (r * .7f * cos(a)).toFloat(), center.y + (r * .7f * sin(a)).toFloat()), sw * .8f)
        }
        Text(text, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun Panel(title: String, color: Color, content: @Composable () -> Unit) {
    val app = LocalAppColors.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(app.surface2.copy(alpha = .6f)).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = color, letterSpacing = 1.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        content()
    }
}

@Composable
private fun SmallButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val app = LocalAppColors.current
    Box(
        modifier.height(28.dp).clip(RoundedCornerShape(6.dp)).background(app.surface2).clickable { onClick() }.padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}

@Composable
private fun TrackPanel(dm: DrumMachine, row: Int) {
    val app = LocalAppColors.current
    val type = dm.types[row]
    val c = Color(type.color)
    val lane = dm.lanes[row]
    Panel("TRACK · ${type.label.uppercase()}", c) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Rate", fontSize = 9.sp, color = app.muted)
                // Tap: the next rate (1/4, 1/8, 1/8T, 1/16, 1/16T, 1/32).
                SmallButton(lane.rateLabel, Modifier.fillMaxWidth()) {
                    val i = Lane.RATES.indexOfFirst { it.second == lane.perQuarter }
                    val next = Lane.RATES[(i + 1) % Lane.RATES.size]
                    dm.edit("${type.label} rate ${next.first}") { dm.setLane(row, lane.copy(perQuarter = next.second)) }
                }
            }
            Column(Modifier.weight(1f)) {
                Text("Length", fontSize = 9.sp, color = app.muted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SmallButton("−") { if (lane.length > 1) dm.edit("${type.label} length ${lane.length - 1}") { dm.setLane(row, lane.copy(length = lane.length - 1)) } }
                    Text("${lane.length}", fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp))
                    SmallButton("+") { if (lane.length < 16) dm.edit("${type.label} length ${lane.length + 1}") { dm.setLane(row, lane.copy(length = lane.length + 1)) } }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Direction", fontSize = 9.sp, color = app.muted)
                SmallButton("${"→←⇄⚄"[lane.direction]} ${Lane.DIRECTIONS[lane.direction]}", Modifier.fillMaxWidth()) {
                    val d = (lane.direction + 1) % 4
                    dm.edit("${type.label} ${Lane.DIRECTIONS[d].lowercase()}") { dm.setLane(row, lane.copy(direction = d)) }
                }
            }
            MiniKnob("Swing", lane.swing, "${(lane.swing * 100).roundToInt()}%", c, { dm.beginEdit() },
                { dm.setLane(row, dm.lanes[row].copy(swing = it)) }) { dm.endEdit("${type.label} swing") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Shift", fontSize = 9.sp, color = app.muted)
            SmallButton("◀") { dm.edit("${type.label} shift earlier") { dm.shiftLane(row, -1) } }
            SmallButton("▶") { dm.edit("${type.label} shift later") { dm.shiftLane(row, 1) } }
            Spacer(Modifier.weight(1f))
            SmallButton("🎲") { dm.edit("Random ${type.label}") { dm.randomLane(row) } }
            SmallButton("✕") { dm.edit("Clear ${type.label}") { dm.clearLane(row) } }
        }
    }
}

@Composable
private fun GlobalPanel(dm: DrumMachine) {
    val cs = MaterialTheme.colorScheme
    Panel("GLOBAL", LocalAppColors.current.muted) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MiniKnob("Swing", dm.globalSwing, "${(dm.globalSwing * 100).roundToInt()}%", cs.primary, { dm.beginEdit() },
                { dm.setGlobal(it, dm.humanize) }) { dm.endEdit("Global swing") }
            MiniKnob("Humanize", dm.humanize, "${(dm.humanize * 100).roundToInt()}%", cs.primary, { dm.beginEdit() },
                { dm.setGlobal(dm.globalSwing, it) }) { dm.endEdit("Humanize") }
        }
    }
}

/** Shapes the picked lane's values for the open tab: random, reset, ramp up, ramp down. */
@Composable
private fun ToolsPanel(dm: DrumMachine, row: Int, tab: SeqTab) {
    val type = dm.types[row]
    fun shape(label: String, f: (Int, Int) -> Float) {
        dm.edit("${type.label} ${tab.label.lowercase()} $label") {
            val hits = (0 until dm.lanes[row].length).filter { dm.isOn(row, it) }
            hits.forEachIndexed { k, s -> dm.setStepSet(row, s, withFader(dm.stepSets[row][s], tab, f(k, hits.size))) }
        }
    }
    Panel("STEP TOOLS · ${tab.label.uppercase()}", LocalAppColors.current.muted) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val r = remember { kotlin.random.Random(System.nanoTime()) }
            SmallButton("🎲", Modifier.weight(1f)) { shape("random") { _, _ -> r.nextFloat() } }
            SmallButton("✕", Modifier.weight(1f)) {
                shape("reset") { _, _ -> faderValue(StepSet(), tab).first }
            }
            SmallButton("◢", Modifier.weight(1f)) { shape("ramp up") { k, n -> if (n < 2) 1f else .25f + .75f * k / (n - 1) } }
            SmallButton("◣", Modifier.weight(1f)) { shape("ramp down") { k, n -> if (n < 2) 1f else 1f - .75f * k / (n - 1) } }
        }
    }
}

package com.frequncer.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.Canvas
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Line icons on a 24 x 24 grid, drawn with a 2 px stroke. */
object Icons {
    private val cache = HashMap<String, ImageVector>()

    fun of(path: String): ImageVector = cache.getOrPut(path) {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
    }

    const val HOME = "M4 11l8-7 8 7M6 10v10h12V10M10 20v-6h4v6"
    const val WAVE = "M3 12h2l2-6 3 12 3-9 2 6 2-3h4"
    const val CUT = "M3 17a3 3 0 1 0 6 0a3 3 0 1 0 -6 0M15 17a3 3 0 1 0 6 0a3 3 0 1 0 -6 0M8 15L19 4M16 15L5 4"
    const val LAYERS = "M12 3l9 5-9 5-9-5zM3 13l9 5 9-5"
    const val FOLDER = "M3 7h7l2 2h9v10H3z"
    const val EDIT = "M4 20h4L19 9l-4-4L4 16zM13 7l4 4"
    const val FX = "M12 3v4M12 17v4M3 12h4M17 12h4M6 6l2.5 2.5M15.5 15.5L18 18M6 18l2.5-2.5M15.5 8.5L18 6"
    const val DRUM = "M4 8a8 3 0 1 0 16 0a8 3 0 1 0 -16 0M4 8v8c0 1.7 3.6 3 8 3s8-1.3 8-3V8"
    const val GRID = "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z"
    const val STAR = "M12 3l2.8 5.8 6.2.9-4.5 4.4 1 6.2L12 17.4 6.5 20.3l1-6.2L3 9.7l6.2-.9z"
    const val EXPORT = "M12 20V8M7 13l5-5 5 5M5 4h14"
    const val UNDO = "M9 14L4 9l5-5M4 9h11a5 5 0 0 1 0 10h-3"
    const val REDO = "M15 14l5-5-5-5M20 9H9a5 5 0 0 0 0 10h3"
    const val BULB = "M9 18h6M10 21h4M12 3a6 6 0 0 0-3.5 10.9c.6.5 1 1.2 1 2.1h5c0-.9.4-1.6 1-2.1A6 6 0 0 0 12 3z"
    const val DICE = "M7 4h10a3 3 0 0 1 3 3v10a3 3 0 0 1-3 3H7a3 3 0 0 1-3-3V7a3 3 0 0 1 3-3zM9 9h.01M15 15h.01M15 9h.01M9 15h.01"
    const val PLAY = "M7 5l12 7-12 7z"
    const val PAUSE = "M8 5v14M16 5v14"
    const val STOP = "M6 6h12v12H6z"
    const val REC = "M7 12a5 5 0 1 0 10 0a5 5 0 1 0 -10 0"
    const val METRO = "M9 3h6l4 18H5zM12 17L17 7M8 15h8"
    const val LOOP = "M17 2l3 3-3 3M4 11V9a4 4 0 0 1 4-4h12M7 22l-3-3 3-3M20 13v2a4 4 0 0 1-4 4H4"
    const val SAVE = "M5 3h11l3 3v15H5zM8 3v5h7V3M8 21v-7h8v7"
    const val TRIM = "M6 3v13a2 2 0 0 0 2 2h13M3 6h13a2 2 0 0 1 2 2v13"
}

/** The side rail's pages, top to bottom. */
enum class Page(val label: String, val icon: String) {
    HOME("Home", Icons.HOME),
    SOUND("Sound", Icons.WAVE),
    CHOP("Chop", Icons.CUT),
    STEMS("Stems", Icons.LAYERS),
    SOUNDS("Sounds", Icons.FOLDER),
    EDIT("Edit", Icons.EDIT),
    FX("FX", Icons.FX),
    KIT("Kit", Icons.DRUM),
    DRUMS("Drums", Icons.GRID),
    PARTS("Parts", Icons.STAR),
    EXPORT("Export", Icons.EXPORT),
}

@Composable
fun SideRail(
    page: Page,
    onPage: (Page) -> Unit,
    undoLabel: String?,
    redoLabel: String?,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onBulbTap: () -> Unit,
    onBulbHold: () -> Unit,
) {
    val app = LocalAppColors.current
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.width(62.dp).fillMaxHeight().background(app.rail).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Page.entries.forEach { p ->
                val on = p == page
                val tint = if (on) cs.primary else app.muted
                Column(
                    Modifier
                        .width(56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (on) app.railOn else Color.Transparent)
                        .clickable(role = Role.Tab) { onPage(p) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.of(p.icon), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                    Text(p.label, color = tint, fontSize = 10.sp, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        // Light bulb: tap for light or dark, hold to choose one of the colour schemes.
        Box(
            Modifier
                .size(width = 52.dp, height = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(app.surface2)
                .semantics {
                    contentDescription = "Theme: tap for light or dark, hold to choose a colour scheme"
                    role = Role.Button
                }
                .pointerInput(Unit) { detectTapGestures(onTap = { onBulbTap() }, onLongPress = { onBulbHold() }) },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.of(Icons.BULB), contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
                Text("Theme", color = cs.onSurface, fontSize = 9.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.height(4.dp))
        RailButton(Icons.UNDO, if (undoLabel != null) "Undo: $undoLabel" else "Undo", undoLabel != null, onUndo)
        Spacer(Modifier.height(4.dp))
        RailButton(Icons.REDO, if (redoLabel != null) "Redo: $redoLabel" else "Redo", redoLabel != null, onRedo)
    }
}

@Composable
private fun RailButton(icon: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    val app = LocalAppColors.current
    val tint = if (enabled) MaterialTheme.colorScheme.onSurface else app.muted.copy(alpha = .4f)
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(app.surface2)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label) { onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.of(icon), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp)) }
}

/** Choose one of the 20 schemes; each row shows its accent and its two backgrounds. */
@Composable
fun SchemePicker(current: Int, dark: Boolean, onPick: (Int) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("Colour scheme") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SCHEMES.forEachIndexed { i, s ->
                    val (darkCs, _) = appColors(s, true)
                    val (lightCs, _) = appColors(s, false)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (i == current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                            .clickable { onPick(i) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.size(22.dp).clip(CircleShape).background(darkCs.background))
                        Box(Modifier.size(22.dp).clip(CircleShape).background(lightCs.background))
                        Box(Modifier.size(22.dp).clip(CircleShape).background(if (dark) darkCs.primary else lightCs.primary))
                        Text("${i + 1}. ${s.name}", modifier = Modifier.weight(1f))
                    }
                }
            }
        },
    )
}

/** One button of the bottom bar: icon over a short label; [on] lights it in the accent colour. */
@Composable
private fun BarButton(icon: String, label: String, on: Boolean, enabled: Boolean, onClick: () -> Unit, tint: Color? = null) {
    val app = LocalAppColors.current
    val cs = MaterialTheme.colorScheme
    val colour = when {
        !enabled -> app.muted.copy(alpha = .4f)
        tint != null -> tint
        on -> cs.primary
        else -> cs.onSurface
    }
    Column(
        Modifier
            .width(56.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (on) app.railOn else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label) { onClick() }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.of(icon), contentDescription = null, tint = colour, modifier = Modifier.size(20.dp))
        Text(label, color = colour, fontSize = 10.sp, maxLines = 1)
    }
}

/**
 * Bottom bar on every page: play / pause, stop, record, metronome and loop. While Loop is on,
 * a second row offers Save loop (to My sounds) and Trim (cut the sound to the loop).
 */
@Composable
fun TransportBar(
    playing: Boolean,
    recording: Boolean,
    metronomeOn: Boolean,
    metronomeBpm: Float,
    loopOn: Boolean,
    hasSound: Boolean,
    onPlayPause: () -> Unit,
    onStop: () -> Unit,
    onRecord: () -> Unit,
    onMetronome: () -> Unit,
    onLoop: () -> Unit,
    onSaveLoop: () -> Unit,
    onTrim: () -> Unit,
) {
    val app = LocalAppColors.current
    Column(Modifier.fillMaxWidth().background(app.rail).padding(horizontal = 4.dp, vertical = 4.dp)) {
        if (loopOn && hasSound) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Loop:", color = app.muted, fontSize = 12.sp)
                TextButton(onClick = onSaveLoop) {
                    Icon(Icons.of(Icons.SAVE), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save loop")
                }
                TextButton(onClick = onTrim) {
                    Icon(Icons.of(Icons.TRIM), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Trim")
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            BarButton(if (playing) Icons.PAUSE else Icons.PLAY, if (playing) "Pause" else "Play", playing, !recording, onPlayPause)
            BarButton(Icons.STOP, "Stop", false, true, onStop)
            BarButton(Icons.REC, if (recording) "Stop rec" else "Rec", recording, true, onRecord, tint = Color(0xFFE5534B))
            BarButton(Icons.METRO, if (metronomeOn) "%.0f".format(metronomeBpm) else "Click", metronomeOn, true, onMetronome)
            BarButton(Icons.LOOP, "Loop", loopOn, hasSound, onLoop)
        }
    }
}

/** Live wave while recording: the newest [Recorder.PEAK_BLOCK] peaks scroll in from the right. */
@Composable
fun RecordingWave(recorder: Recorder, countIn: Int) {
    var count by remember { mutableIntStateOf(0) }
    LaunchedEffect(recorder) {
        while (true) {
            withFrameNanos { }
            count = recorder.peakCount
        }
    }
    val red = Color(0xFFE5534B)
    val app = LocalAppColors.current
    Column(Modifier.fillMaxWidth().background(app.rail).padding(horizontal = 12.dp, vertical = 6.dp)) {
        val secs = count.toFloat() * Recorder.PEAK_BLOCK / Recorder.SAMPLE_RATE
        Text(
            if (countIn > 0) "Count-in: $countIn" else "● Recording %d:%04.1f".format((secs / 60).toInt(), secs % 60),
            color = red, fontSize = 13.sp,
        )
        Canvas(Modifier.fillMaxWidth().height(70.dp)) {
            val bars = (size.width / 3f).toInt().coerceAtLeast(1)
            val first = (count - bars).coerceAtLeast(0)
            val mid = size.height / 2
            for (i in first until count) {
                val x = (i - first) * 3f
                val a = (recorder.peaks[i].coerceAtMost(1f)) * mid
                drawLine(red, androidx.compose.ui.geometry.Offset(x, mid - a), androidx.compose.ui.geometry.Offset(x, mid + a), 2f)
            }
            drawLine(app.line, androidx.compose.ui.geometry.Offset(0f, mid), androidx.compose.ui.geometry.Offset(size.width, mid), 1f)
        }
    }
}

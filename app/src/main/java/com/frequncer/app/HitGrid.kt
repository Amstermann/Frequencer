package com.frequncer.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** One hit found in the drums stem: sample range and the drum it was grouped with (-1 = none). */
class HitMark(val start: Int, val end: Int, val drum: Int)

fun parseHitMarks(packed: IntArray): List<HitMark> =
    (0 until packed.size / 3).map { HitMark(packed[3 * it], packed[3 * it + 1], packed[3 * it + 2]) }

private val otherColor = 0xFF8A8F98

/**
 * Every hit of the drums stem as a square, coloured by drum. Tap a square to hear it and
 * select it; then add it to my sounds under any drum type.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HitGrid(hits: List<HitMark>, source: Sound, library: SoundLibrary, onStatus: (String) -> Unit) {
    // Filter: -2 = all, -1 = other, 0..4 = a drum. Starts on kicks so the grid isn't huge.
    var filter by remember(hits) { mutableIntStateOf(if (hits.any { it.drum == 0 }) 0 else -2) }
    var selected by remember(hits) { mutableIntStateOf(-1) }
    var selectedSound by remember(hits) { mutableStateOf<FloatArray?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("All hits in the drums stem (${hits.size})", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = filter == -2, onClick = { filter = -2 }, label = { Text("All") })
            DrumType.entries.forEachIndexed { i, t ->
                val n = hits.count { it.drum == i }
                if (n > 0) FilterChip(selected = filter == i, onClick = { filter = i }, label = { Text("${t.label} $n") })
            }
            val other = hits.count { it.drum !in DrumType.entries.indices }
            if (other > 0) FilterChip(selected = filter == -1, onClick = { filter = -1 }, label = { Text("Other $other") })
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            hits.forEachIndexed { index, h ->
                val show = filter == -2 || h.drum == filter || (filter == -1 && h.drum !in DrumType.entries.indices)
                if (!show) return@forEachIndexed
                val color = DrumType.entries.getOrNull(h.drum)?.color ?: otherColor
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(color).copy(alpha = if (index == selected) 1f else 0.55f))
                        .then(if (index == selected) Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)) else Modifier)
                        .clickable {
                            val s = NativeAudio.cleanHit(source.samples, source.sampleRate, h.start, h.end, h.drum)
                            selected = index
                            selectedSound = s
                            preview(s, source.sampleRate)
                        },
                    contentAlignment = Alignment.Center,
                ) { Text("${index + 1}", fontSize = 11.sp, color = Color.White) }
            }
        }
        val sel = hits.getOrNull(selected)
        val sound = selectedSound
        if (sel != null && sound != null) {
            Text("Add hit ${selected + 1} to my sounds as:", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DrumType.entries.forEachIndexed { i, t ->
                    val save = {
                        val f: File = library.save(t, sound, source.sampleRate)
                        onStatus("Saved \"${f.nameWithoutExtension}\" in my sounds / ${t.label}")
                    }
                    // The drum it was grouped with is the filled button.
                    if (i == sel.drum) Button(onClick = save) { Text(t.label) }
                    else OutlinedButton(onClick = save) { Text(t.label) }
                }
            }
        }
    }
}

/** My sounds: one section per drum folder. Tap to hear and select; use it in the kit, or delete it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MySoundsScreen(library: SoundLibrary, dm: DrumMachine, onStatus: (String) -> Unit) {
    var version by remember { mutableIntStateOf(0) }  // bump to re-read the folders
    var selected by remember { mutableStateOf<File?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Hits you add from the Sound screen are saved here, one folder per drum. " +
                "The drum machine's Random kit picks from these folders.",
            style = MaterialTheme.typography.bodySmall,
        )
        DrumType.entries.forEachIndexed { i, t ->
            val files = remember(version) { library.sounds(t) }
            Text("${t.label} (${files.size})", color = Color(t.color), style = MaterialTheme.typography.titleSmall)
            if (files.isEmpty()) {
                Text("No sounds yet", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    files.forEach { f ->
                        val isSel = f == selected
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(t.color).copy(alpha = if (isSel) 1f else 0.55f))
                                .then(if (isSel) Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)) else Modifier)
                                .clickable {
                                    selected = f
                                    confirmDelete = false
                                    runCatching { library.load(f) }.onSuccess { preview(it.samples, it.sampleRate) }
                                        .onFailure { onStatus("Could not play ${f.name}: ${it.message}") }
                                },
                            contentAlignment = Alignment.Center,
                        ) { Text(f.nameWithoutExtension.substringAfterLast(' '), fontSize = 11.sp, color = Color.White) }
                    }
                }
            }
            val sel = selected
            if (sel != null && sel.parentFile == library.folder(t)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        runCatching { library.load(sel) }.onSuccess {
                            dm.setSound(i, it)
                            onStatus("${sel.nameWithoutExtension} is the ${t.label} in the drum machine")
                        }.onFailure { onStatus("Could not load ${sel.name}: ${it.message}") }
                    }) { Text("Use in kit") }
                    OutlinedButton(onClick = {
                        if (!confirmDelete) {
                            confirmDelete = true
                        } else {
                            library.delete(sel)
                            onStatus("Deleted ${sel.nameWithoutExtension}")
                            selected = null
                            confirmDelete = false
                            version++
                        }
                    }) { Text(if (confirmDelete) "Tap again to delete" else "Delete") }
                }
            }
        }
    }
}

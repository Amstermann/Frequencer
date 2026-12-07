package com.frequncer.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/**
 * One hit found in the drums stem: sample range, the drum the analysis grouped it with
 * ([found], -1 = none, used to clean it up) and the category it is in now ([drum], an index
 * into [DrumType.entries], which the user can change).
 */
data class HitMark(
    val start: Int,
    val end: Int,
    val found: Int,
    val drum: Int,
    // Where it is saved in my sounds (null = not saved).
    val file: File? = null,
) {
    val category: DrumType get() = DrumType.entries.getOrElse(drum) { DrumType.OTHER }
}

fun parseHitMarks(packed: IntArray): List<HitMark> =
    (0 until packed.size / 3).map {
        val found = packed[3 * it + 2]
        val drum = if (found in 0 until DrumType.OTHER.ordinal) found else DrumType.OTHER.ordinal
        HitMark(packed[3 * it], packed[3 * it + 1], found, drum)
    }

/**
 * The 6 categories as coloured buttons; the current one is filled. Used to put a hit or a
 * chop into any category.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryButtons(current: DrumType?, onPick: (DrumType) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DrumType.SHOWN.forEach { t ->
            val c = Color(t.color)
            if (t == current) {
                Button(
                    onClick = { onPick(t) },
                    colors = ButtonDefaults.buttonColors(containerColor = c, contentColor = Color.Black),
                ) { Text(t.label) }
            } else {
                OutlinedButton(
                    onClick = { onPick(t) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = c),
                    border = BorderStroke(1.dp, c),
                ) { Text(t.label) }
            }
        }
    }
}

/**
 * Every hit of the drums stem as a square, coloured by its category. Tap a square to hear it
 * and select it; then put it in any of the 6 categories ([onCategory], undoable) and add it
 * to my sounds in that category's folder.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun HitGrid(
    hits: List<HitMark>,
    source: Sound,
    library: SoundLibrary,
    onCategory: (index: Int, DrumType) -> Unit,
    onSave: (index: Int) -> Unit,
    onStatus: (String) -> Unit,
) {
    // Filter: null = all. Starts on kicks so the grid isn't huge.
    var filter by remember(source) {
        mutableStateOf(if (hits.any { it.category == DrumType.KICK }) DrumType.KICK else null)
    }
    var selected by remember(source) { mutableIntStateOf(-1) }
    var selectedSound by remember(source) { mutableStateOf<FloatArray?>(null) }
    var menuFor by remember(source) { mutableIntStateOf(-1) }

    // Each hit's number within its category, in time order.
    val numberInCategory = remember(hits) {
        val seen = IntArray(DrumType.entries.size)
        IntArray(hits.size) { ++seen[hits[it].category.ordinal] }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("All hits in the drums stem (${hits.size})", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("All") })
            DrumType.SHOWN.forEach { t ->
                val n = hits.count { it.category == t }
                FilterChip(
                    selected = filter == t,
                    onClick = { filter = t },
                    label = { Text("${t.label} $n", color = Color(t.color)) },
                )
            }
        }
        val sel = hits.getOrNull(selected)
        val sound = selectedSound
        if (sel != null && sound != null) {
            Text("${sel.category.label} ${numberInCategory.getOrElse(selected) { 0 }}: put it in (or hold a square)", style = MaterialTheme.typography.bodySmall)
            CategoryButtons(sel.category) { onCategory(selected, it) }
            if (sel.file != null) {
                Text(
                    "Saved in my sounds as ${sel.file.nameWithoutExtension} (moves with its category)",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray,
                )
            } else {
                Button(onClick = { onSave(selected) }) { Text("Add to my sounds as ${sel.category.label}") }
            }
        }
        Text("Tap a square to hear it, hold it to change its category", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            hits.forEachIndexed { index, h ->
                // The selected hit stays visible after moving it to another category.
                if (filter != null && h.category != filter && index != selected) return@forEachIndexed
                fun select() {
                    val s = NativeAudio.cleanHit(source.samples, source.sampleRate, h.start, h.end, h.found)
                    selected = index
                    selectedSound = s
                    preview(s, source.sampleRate)
                }
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(h.category.color).copy(alpha = if (index == selected) 1f else 0.55f))
                        .then(if (index == selected) Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)) else Modifier)
                        .combinedClickable(
                            onClick = { select() },
                            onLongClick = {
                                select()
                                menuFor = index
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    // Named after its category: "Snare 4" = the 4th hit in Snare.
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(h.category.label, fontSize = 10.sp, color = Color.White, maxLines = 1)
                        Text("${numberInCategory[index]}", fontSize = 11.sp, color = Color.White)
                    }
                    // Hold a square: its 6 categories pop up right there.
                    DropdownMenu(expanded = menuFor == index, onDismissRequest = { menuFor = -1 }) {
                        DrumType.SHOWN.forEach { t ->
                            DropdownMenuItem(
                                text = { Text(t.label, color = Color(t.color)) },
                                onClick = {
                                    onCategory(index, t)
                                    menuFor = -1
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Sounds page: User (your own sounds) or Drums (the kits that come with the app). */
@Composable
fun MySoundsScreen(
    library: SoundLibrary,
    dm: DrumMachine,
    onOpen: (File) -> Unit = {},
    onPick: (File, KitSound) -> Unit = { _, _ -> },
    onStatus: (String) -> Unit,
) {
    var section by remember { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("User", "Drums").forEachIndexed { i, name ->
                FilterChip(selected = section == i, onClick = { section = i },
                    label = { Text(name, fontWeight = FontWeight.Bold) }, modifier = Modifier.weight(1f))
            }
        }
        if (section == 0) UserSounds(library, dm, onOpen, onPick, onStatus)
        else BuiltinDrums(library, dm, onOpen, onPick, onStatus)
    }
}

/**
 * The drums that come with the app: pick a kit, then 6 of each drum in columns. Tap to hear and
 * select (Edit opens it), double-tap to edit; use it in the kit, copy it to your sounds, or delete it.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun BuiltinDrums(
    library: SoundLibrary,
    dm: DrumMachine,
    onOpen: (File) -> Unit,
    onPick: (File, KitSound) -> Unit,
    onStatus: (String) -> Unit,
) {
    var kit by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<File?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val version = library.builtinVersion
    val progress = library.builtinProgress
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            BuiltinKits.KITS.forEachIndexed { i, name ->
                FilterChip(selected = kit == i, onClick = { kit = i; selected = null }, label = { Text(name) })
            }
        }
        if (progress >= 0f) Text("Making the drum kits... ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
        Text("Tap to hear. Double-tap to edit.", style = MaterialTheme.typography.bodySmall)
        val kitName = BuiltinKits.KITS[kit]
        val folders = remember(version, kit, progress >= 0f) { DrumType.SHOWN.associateWith { library.builtin(kitName, it) } }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            DrumType.SHOWN.forEach { t ->
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(t.color)))
                    Text(t.label, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    folders[t].orEmpty().forEach { f ->
                        val isSel = f == selected
                        Box(
                            Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(6.dp))
                                .background(Color(t.color).copy(alpha = if (isSel) 1f else 0.5f))
                                .then(if (isSel) Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)) else Modifier)
                                .combinedClickable(
                                    onClick = {
                                        selected = f
                                        confirmDelete = false
                                        runCatching { library.load(f) }.onSuccess { preview(it.samples, it.sampleRate); onPick(f, it) }
                                            .onFailure { onStatus("Could not play ${f.name}: ${it.message}") }
                                    },
                                    onDoubleClick = { onOpen(f) },
                                ),
                            contentAlignment = Alignment.Center,
                        ) { Text(f.nameWithoutExtension.substringAfterLast(' '), fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
        val sel = selected
        val selType = DrumType.SHOWN.firstOrNull { sel != null && sel.parentFile?.name == it.folder }
        if (sel != null && selType != null && sel.exists()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(sel.nameWithoutExtension, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        runCatching { library.load(sel) }.onSuccess { preview(it.samples, it.sampleRate) }
                    }, modifier = Modifier.weight(1f)) { Text("Play") }
                    Button(onClick = { onOpen(sel) }, modifier = Modifier.weight(1f)) { Text("Edit") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        runCatching { library.load(sel) }.onSuccess {
                            dm.edit("${selType.label} sound") { dm.setSound(selType.ordinal, it) }
                            onStatus("${sel.nameWithoutExtension} is the ${selType.label} in the drum machine")
                        }.onFailure { onStatus("Could not load ${sel.name}: ${it.message}") }
                    }, modifier = Modifier.weight(1f)) { Text("Use in kit") }
                    OutlinedButton(onClick = {
                        runCatching { library.copyToMine(sel, selType) }
                            .onSuccess { onStatus("Copied to your sounds as ${it.nameWithoutExtension}") }
                            .onFailure { onStatus("Could not copy: ${it.message}") }
                    }, modifier = Modifier.weight(1f)) { Text("To my sounds") }
                }
                OutlinedButton(onClick = {
                    if (!confirmDelete) {
                        confirmDelete = true
                    } else {
                        library.deleteBuiltin(sel)
                        onStatus("Deleted ${sel.nameWithoutExtension}")
                        selected = null
                        confirmDelete = false
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(if (confirmDelete) "Tap again to delete for good" else "Delete") }
            }
        }
    }
}

/** My sounds: one section per drum folder. Tap to hear and select; use it in the kit, or delete it. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun UserSounds(
    library: SoundLibrary,
    dm: DrumMachine,
    onOpen: (File) -> Unit = {},
    onPick: (File, KitSound) -> Unit = { _, _ -> },
    onStatus: (String) -> Unit,
) {
    var version by remember { mutableIntStateOf(0) }  // bump to re-read the folders
    var selected by remember { mutableStateOf<File?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Hits you add from the Sound screen are saved here, one folder per drum. " +
                "The drum machine's Random kit picks from these folders.",
            style = MaterialTheme.typography.bodySmall,
        )
        // Sample pack: every sound here in one zip, a folder per category.
        val scope = rememberCoroutineScope()
        var packing by remember { mutableStateOf(false) }
        Button(onClick = {
            packing = true
            onStatus("Making the sample pack...")
            scope.launch {
                val msg = try {
                    val name = "Frequncer pack " + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
                    "Sample pack saved to " + withContext(Dispatchers.IO) { library.exportPack(name) }
                } catch (e: Throwable) {
                    "Sample pack failed: ${e.message}"
                }
                onStatus(msg)
                packing = false
            }
        }, enabled = !packing) { Text(if (packing) "Packing..." else "Export sample pack (zip)") }
        // F4 / M6: six columns, one per drum. Tap a sound to hear it, double-tap to edit it.
        Text("Tap to hear. Double-tap to edit.", style = MaterialTheme.typography.bodySmall)
        val folders = remember(version) { DrumType.SHOWN.associateWith { library.sounds(it) } }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            DrumType.SHOWN.forEach { t ->
                val files = folders[t].orEmpty()
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(t.color)))
                    Text(t.label, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    files.forEach { f ->
                        val isSel = f == selected
                        val stars = remember(version, f) { library.stars(f) }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(30.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(t.color).copy(alpha = if (isSel) 1f else 0.5f))
                                .then(if (isSel) Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)) else Modifier)
                                .combinedClickable(
                                    onClick = {
                                        selected = f
                                        confirmDelete = false
                                        runCatching { library.load(f) }.onSuccess { preview(it.samples, it.sampleRate); onPick(f, it) }
                                            .onFailure { onStatus("Could not play ${f.name}: ${it.message}") }
                                    },
                                    onDoubleClick = { onOpen(f) },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(f.nameWithoutExtension.substringAfterLast(' '), fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                                if (stars > 0) Text("★".repeat(stars), fontSize = 6.sp, color = Color(0xFFFFC94A))
                            }
                        }
                    }
                    Text("${files.size}", fontSize = 10.sp, color = LocalAppColors.current.muted)
                }
            }
        }

        // The selected sound: stars, play, edit, use in kit, move, delete.
        val sel = selected
        val selType = DrumType.SHOWN.firstOrNull { sel != null && sel.parentFile == library.folder(it) }
        if (sel != null && selType != null && sel.exists()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(sel.nameWithoutExtension, fontWeight = FontWeight.Bold)
                    Text(selType.label, color = Color(selType.color), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                val stars = remember(version, sel) { library.stars(sel) }
                Row {
                    (1..5).forEach { n ->
                        Text(
                            if (n <= stars) "★" else "☆", fontSize = 26.sp,
                            color = if (n <= stars) Color(0xFFFFC94A) else LocalAppColors.current.muted,
                            modifier = Modifier.clickable {
                                library.setStars(sel, if (n == stars) 0 else n)  // tap the same star again to clear
                                version++
                            }.padding(horizontal = 3.dp),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        runCatching { library.load(sel) }.onSuccess { preview(it.samples, it.sampleRate) }
                    }, modifier = Modifier.weight(1f)) { Text("Play") }
                    Button(onClick = { onOpen(sel) }, modifier = Modifier.weight(1f)) { Text("Edit") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        runCatching { library.load(sel) }.onSuccess {
                            dm.edit("${selType.label} sound") { dm.setSound(selType.ordinal, it) }
                            onStatus("${sel.nameWithoutExtension} is the ${selType.label} in the drum machine")
                        }.onFailure { onStatus("Could not load ${sel.name}: ${it.message}") }
                    }, modifier = Modifier.weight(1f)) { Text("Use in kit") }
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
                    }, modifier = Modifier.weight(1f)) { Text(if (confirmDelete) "Tap again to delete" else "Delete") }
                }
                Text("Move to:", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    DrumType.SHOWN.filter { it != selType }.forEach { t ->
                        FilterChip(selected = false, onClick = {
                            val moved = library.move(sel, t)
                            selected = moved
                            version++
                            onStatus("Moved to ${t.label} as ${moved.nameWithoutExtension}")
                        }, label = { Text(t.label, color = Color(t.color)) })
                    }
                }
            }
        }
    }
}

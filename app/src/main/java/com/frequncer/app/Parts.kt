package com.frequncer.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A song part saved in the parts list: its audio is a WAV file in the app's storage. */
data class SavedPart(
    val id: String,
    val song: String,
    val label: PartLabel,
    val start: Float,
    val end: Float,
    val bpm: Float,
    val key: String,
    val stars: Int,
    val file: File,
) {
    val seconds: Float get() = end - start
}

/**
 * The song parts database: every found part (intro, verse, chorus...) of every analysed
 * song, with its audio, tempo, key and a 0..5 star rating. Kept in filesDir/parts.
 */
class PartsLibrary(context: Context) {
    private val dir = File(context.filesDir, "parts")
    private val index = File(dir, "index.json")

    fun all(): List<SavedPart> = runCatching {
        if (!index.exists()) return emptyList()
        val a = JSONArray(index.readText())
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val f = File(dir, o.getString("file"))
            if (!f.exists()) return@mapNotNull null
            SavedPart(
                o.getString("id"),
                o.getString("song"),
                PartLabel.entries.getOrElse(o.optInt("label", PartLabel.PART.ordinal)) { PartLabel.PART },
                o.optDouble("start").toFloat(),
                o.optDouble("end").toFloat(),
                o.optDouble("bpm", 0.0).toFloat(),
                o.optString("key", ""),
                o.optInt("stars", 0),
                f,
            )
        }
    }.getOrDefault(emptyList())

    private fun write(parts: List<SavedPart>) {
        dir.mkdirs()
        val a = JSONArray()
        parts.forEach {
            a.put(
                JSONObject()
                    .put("id", it.id)
                    .put("song", it.song)
                    .put("label", it.label.ordinal)
                    .put("start", it.start.toDouble())
                    .put("end", it.end.toDouble())
                    .put("bpm", it.bpm.toDouble())
                    .put("key", it.key)
                    .put("stars", it.stars)
                    .put("file", it.file.name),
            )
        }
        val tmp = File(dir, "index.json.tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(index)
    }

    /**
     * Saves the found parts of [sound] (the ones not saved before for this song). Returns how
     * many were added.
     */
    fun addAll(sound: Sound, parts: List<FoundPart>, bpm: Float, key: String): Int {
        dir.mkdirs()
        val existing = all()
        val added = mutableListOf<SavedPart>()
        for (p in parts) {
            val dup = existing.any { it.song == sound.name && kotlin.math.abs(it.start - p.start) < 0.5f && kotlin.math.abs(it.end - p.end) < 0.5f }
            if (dup) continue
            val a = (p.start * sound.sampleRate).toInt().coerceIn(0, sound.samples.size)
            val b = (p.end * sound.sampleRate).toInt().coerceIn(a, sound.samples.size)
            if (b - a < sound.sampleRate / 2) continue
            val id = "p" + System.currentTimeMillis().toString(36) + added.size
            val file = File(dir, "$id.wav")
            file.writeBytes(NativeAudio.encodeWav(sound.samples.copyOfRange(a, b), sound.sampleRate))
            added += SavedPart(id, sound.name, p.label, p.start, p.end, bpm, key, 0, file)
        }
        if (added.isNotEmpty()) write(existing + added)
        return added.size
    }

    fun update(part: SavedPart) = write(all().map { if (it.id == part.id) part else it })

    fun delete(part: SavedPart) {
        write(all().filter { it.id != part.id })
        part.file.delete()
    }
}

/**
 * The song parts list: filter by part type and stars, rate with 1..5 stars, play a part,
 * rename it, open it in the Sound screen, or delete it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PartsScreen(lib: PartsLibrary, onOpen: (SavedPart) -> Unit, onStatus: (String) -> Unit) {
    var version by remember { mutableIntStateOf(0) }
    val parts = remember(version) { lib.all() }
    var labelFilter by remember { mutableStateOf<PartLabel?>(null) }
    var minStars by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Song parts found with \"Find song parts\" on the Sound screen. Tap the stars to rate them.",
            style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = labelFilter == null, onClick = { labelFilter = null }, label = { Text("All ${parts.size}") })
            PartLabel.entries.forEach { l ->
                val n = parts.count { it.label == l }
                if (n > 0) FilterChip(
                    selected = labelFilter == l,
                    onClick = { labelFilter = l },
                    label = { Text("${l.label} $n", color = Color(l.color)) },
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0, 1, 2, 3, 4, 5).forEach { s ->
                FilterChip(
                    selected = minStars == s,
                    onClick = { minStars = s },
                    label = { Text(if (s == 0) "Any rating" else "★".repeat(s) + if (s < 5) "+" else "") },
                )
            }
        }
        val shown = parts.filter { (labelFilter == null || it.label == labelFilter) && it.stars >= minStars }
            .sortedWith(compareByDescending<SavedPart> { it.stars }.thenBy { it.song }.thenBy { it.start })
        if (shown.isEmpty()) Text("No parts yet", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        shown.forEach { p ->
            val isSel = p.id == selected
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(p.label.color).copy(alpha = if (isSel) 0.35f else 0.18f))
                    .clickable {
                        selected = p.id
                        confirmDelete = false
                        runCatching { AudioDecoder.decodeFile(p.file) }
                            .onSuccess { preview(it.samples, it.sampleRate) }
                            .onFailure { onStatus("Could not play: ${it.message}") }
                    }
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(p.label.label, color = Color(p.label.color), style = MaterialTheme.typography.titleSmall)
                    Text(
                        "%s  %d:%04.1f  (%.1f s)".format(p.song, (p.start / 60).toInt(), p.start % 60, p.seconds),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
                Text(
                    listOfNotNull(if (p.bpm > 0) "%.1f BPM".format(p.bpm) else null, p.key.ifEmpty { null }).joinToString("  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.LightGray,
                )
                Row {
                    for (s in 1..5) {
                        Text(
                            if (s <= p.stars) "★" else "☆",
                            fontSize = 26.sp,
                            color = if (s <= p.stars) Color(0xFFFFC94A) else Color.Gray,
                            modifier = Modifier
                                .clickable {
                                    // Tapping the current rating again clears it.
                                    lib.update(p.copy(stars = if (p.stars == s) 0 else s))
                                    version++
                                }
                                .padding(end = 6.dp),
                        )
                    }
                }
                if (isSel) {
                    Text("Rename to:", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PartLabel.entries.forEach { l ->
                            FilterChip(
                                selected = p.label == l,
                                onClick = {
                                    lib.update(p.copy(label = l))
                                    version++
                                },
                                label = { Text(l.label, color = Color(l.color)) },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onOpen(p) }) { Text("Open in Sound") }
                        OutlinedButton(onClick = {
                            if (!confirmDelete) confirmDelete = true
                            else {
                                lib.delete(p)
                                selected = null
                                confirmDelete = false
                                version++
                                onStatus("Part deleted")
                            }
                        }) { Text(if (confirmDelete) "Tap again to delete" else "Delete") }
                    }
                }
            }
        }
    }
}

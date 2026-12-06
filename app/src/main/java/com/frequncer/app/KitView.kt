package com.frequncer.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * F5 / K7 + K8: six big pads (tap to play, dice to swap in another sound from that drum's
 * folder in my sounds), the kit mixer under them, then Random kit and Save kit.
 */
@Composable
fun KitPads(dm: DrumMachine, library: SoundLibrary, onPick: (Int) -> Unit = {}, onStatus: (String) -> Unit) {
    val types = DrumType.SHOWN
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        types.chunked(3).forEach { rowTypes ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowTypes.forEach { t ->
                    val i = t.ordinal
                    val sound = dm.kit.getOrNull(i)
                    Box(
                        Modifier.weight(1f).height(84.dp).clip(RoundedCornerShape(14.dp))
                            .background(Color(t.color).copy(alpha = if (sound != null) 1f else .35f))
                            .clickable { dm.hit(i); if (sound != null) onPick(i) },
                    ) {
                        Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                            Text(t.label, color = Color(0xFF16181C), fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                            Text(sound?.name ?: "empty", color = Color(0xFF16181C), fontSize = 10.sp, maxLines = 1)
                        }
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(6.dp).size(30.dp).clip(RoundedCornerShape(9.dp))
                                .background(Color(0x40000000))
                                .clickable {
                                    val files = library.sounds(t)
                                    if (files.isEmpty()) {
                                        onStatus("No ${t.label} sounds in My sounds yet")
                                    } else {
                                        val f = (files - setOfNotNull(sound?.file)).ifEmpty { files }.random()
                                        runCatching { library.load(f) }.onSuccess {
                                            dm.edit("Swap ${t.label}") { dm.setSound(i, it) }
                                            dm.hit(i)
                                            onPick(i)  // the new sound is the one Edit opens
                                        }.onFailure { onStatus("Could not load ${f.name}: ${it.message}") }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.of(Icons.DICE), contentDescription = "Swap ${t.label}", tint = Color(0xFF16181C), modifier = Modifier.size(16.dp)) }
                    }
                }
            }
        }
        StemMixer(types.map { it.label }, types.map { dm.channels[it.ordinal] }, types.map { Color(it.color) }, listOf(TuneKnob, LengthKnob)) { k, ch ->
            dm.setChannel(types[k].ordinal, ch)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val empty = dm.edit("Random kit") { dm.randomKit() }
                onStatus(if (empty.isEmpty()) "Random kit loaded" else "Random kit loaded (no saved ${empty.joinToString { it.label }} yet)")
            }, modifier = Modifier.weight(1f)) { Text("Random kit") }
            Button(onClick = {
                onStatus(runCatching { "Saved as ${dm.saveKit().name}" }.getOrElse { "Could not save the kit: ${it.message}" })
            }, enabled = dm.kit.any { it != null }, modifier = Modifier.weight(1f)) { Text("Save kit") }
        }
    }
}

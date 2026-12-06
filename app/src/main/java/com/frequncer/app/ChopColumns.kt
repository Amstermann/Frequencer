package com.frequncer.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/**
 * F2 / C9: the chopped hits fall into six coloured columns, one per category. Each hit is a
 * small tile with its own wave; tap one to hear it and pick its category.
 */
@Composable
fun ChopColumns(samples: FloatArray, chops: List<Chop>, selected: Int, onTap: (Int) -> Unit) {
    val app = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DrumType.SHOWN.forEach { cat ->
            val ofCat = chops.withIndex().filter { it.value.category == cat }
            val colour = Color(cat.color)
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(colour))
                Text(cat.label, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                ofCat.forEach { (index, chop) ->
                    val on = index == selected
                    Canvas(
                        Modifier.fillMaxWidth().height(22.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (on) colour.copy(alpha = .3f) else app.rail)
                            .then(if (on) Modifier.border(2.dp, colour, RoundedCornerShape(5.dp)) else Modifier)
                            .clickable { onTap(index) },
                    ) {
                        // Peak per 2 px between the hit's start and end.
                        val a = (chop.start * samples.size).toInt().coerceIn(0, samples.size)
                        val b = (chop.end * samples.size).toInt().coerceIn(a, samples.size)
                        val cols = (size.width / 2f).toInt().coerceAtLeast(1)
                        val per = ((b - a) / cols).coerceAtLeast(1)
                        val mid = size.height / 2
                        for (c in 0 until cols) {
                            var peak = 0f
                            var i = a + c * per
                            val stop = minOf(b, i + per)
                            while (i < stop) {
                                val v = abs(samples[i])
                                if (v > peak) peak = v
                                i++
                            }
                            val h = peak.coerceAtMost(1f) * mid
                            drawLine(colour, Offset(c * 2f, mid - h), Offset(c * 2f, mid + h), 1.5f)
                        }
                    }
                }
                Text("${ofCat.size}", fontSize = 10.sp, color = app.muted)
            }
        }
    }
}

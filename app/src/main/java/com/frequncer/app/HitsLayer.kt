package com.frequncer.app

import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * The Home Hits knob. All the way left is a basic pattern taken from the mood (kick on the
 * downbeats, snare on the backbeat, hats on the beats). Turning right adds hits back one by one,
 * always on top of that basic pattern: first the mood's own hits (the middle is the mood as it
 * is), then a measured amount more: 8th hats, kicks, percussion, ghost snares, a tom fill, a crash.
 * Each position holds every hit of the positions to its left.
 */
object HitsLayer {
    fun apply(full: Map<DrumType, Set<Int>>, hits: Float, r: Random): Map<DrumType, MutableSet<Int>> {
        fun f(t: DrumType) = full[t].orEmpty()
        val basic = DrumType.entries.associateWith { mutableSetOf<Int>() }
        if (f(DrumType.KICK).isNotEmpty()) basic.getValue(DrumType.KICK).apply { add(0); addAll(f(DrumType.KICK).filter { it == 8 }) }
        val snare = f(DrumType.SNARE)
        val backbeat = snare.filter { it == 4 || it == 12 }.ifEmpty { snare.filter { it == 8 } }.ifEmpty { snare.sorted().take(1) }
        basic.getValue(DrumType.SNARE).addAll(backbeat)
        basic.getValue(DrumType.HIHAT).addAll(f(DrumType.HIHAT).filter { it % 4 == 0 })

        // The mood's own hits, then the busy extras, each in a fixed order for this seed.
        fun ordered(c: List<Triple<DrumType, Int, Float>>) = c.map { it to it.third + r.nextFloat() * .8f }.sortedBy { it.second }.map { it.first }
        val moodHits = ordered(DrumType.entries.flatMap { t ->
            f(t).filter { it !in basic.getValue(t) }.map { st -> Triple(t, st, priority(t, st)) }
        })
        val extras = mutableListOf<Triple<DrumType, Int, Float>>()
        fun extra(t: DrumType, steps: List<Int>, p: Float) {
            for (st in steps) if (st !in f(t)) extras += Triple(t, st, p)
        }
        // Kept musical: 8th hats, a couple of kicks and percussion hits, a ghost snare or two,
        // 16th hats only into the backbeat, a short tom fill at the bar end and a crash.
        extra(DrumType.HIHAT, (0 until 16 step 2).toList(), 0f)
        extra(DrumType.KICK, listOf(10, 14), 1f)
        extra(DrumType.OTHER, listOf(6, 14), 1.4f)
        extra(DrumType.SNARE, listOf(7, 15), 2f)
        extra(DrumType.HIHAT, listOf(3, 11), 2.2f)
        extra(DrumType.TOM, listOf(14, 15), 2.8f)
        extra(DrumType.CRASH, listOf(0), 3.2f)
        // At most about half as many hits again as the mood has (at least 5).
        val moodCount = DrumType.entries.sumOf { f(it).size }
        val busy = ordered(extras).take(max(5, (moodCount * .5f).roundToInt()))

        val h = hits.coerceIn(0f, 1f)
        val add = if (h <= .5f) moodHits.take((h / .5f * moodHits.size).roundToInt())
        else moodHits + busy.take(((h - .5f) / .5f * busy.size).roundToInt())
        for ((t, st) in add) basic.getValue(t) += st
        return basic
    }

    /** Which of the mood's hits come back first: hats on the 8ths, kicks, snares, the rest. */
    private fun priority(t: DrumType, st: Int): Float = when (t) {
        DrumType.HIHAT -> if (st % 2 == 0) 0f else 1.5f
        DrumType.KICK -> .5f
        DrumType.SNARE -> 1f
        DrumType.OTHER -> 1.2f
        DrumType.TOM -> 2f
        DrumType.CRASH -> 2.5f
    }
}

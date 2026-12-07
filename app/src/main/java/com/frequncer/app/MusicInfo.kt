package com.frequncer.app

import kotlin.math.roundToInt

/**
 * Tempo and beat grid of a sound. Packed as NativeAudio.detectTempo gives it:
 * [bpm (0 = none), confidence, first downbeat index, beat times s...], optionally followed
 * by -1 and the bar start times found by the AI beat finder.
 */
class Tempo(val raw: FloatArray) {
    val bpm: Float get() = raw.getOrElse(0) { 0f }
    val confidence: Float get() = raw.getOrElse(1) { 0f }
    val found: Boolean get() = bpm > 0f
    private val firstDownbeat: Int get() = raw.getOrElse(2) { 0f }.toInt()
    private val marker: Int get() = (3 until raw.size).firstOrNull { raw[it] < 0f } ?: raw.size
    /** Beat times in seconds. */
    val beats: List<Float> get() = if (raw.size > 3) raw.asList().subList(3, marker) else emptyList()
    /** True when the AI beat finder made it (it also finds the bar starts itself). */
    val fromAi: Boolean get() = marker < raw.size
    /** Bar start times: as found by the AI, else every 4th beat from the first downbeat. */
    val bars: List<Float>
        get() = if (fromAi) raw.asList().subList(marker + 1, raw.size)
        else beats.drop(firstDownbeat).filterIndexed { i, _ -> i % 4 == 0 }
    val label: String
        get() = if (found) "%.1f BPM%s".format(bpm, if (fromAi) " (AI)" else "") else "no steady beat"

    /** Seconds per bar (4/4). */
    val barSeconds: Float get() = if (found) 240f / bpm else 0f

    companion object {
        /** From beat and bar start times (the AI beat finder). */
        fun fromBeats(beats: List<Float>, bars: List<Float>): Tempo {
            val gaps = beats.zipWithNext { a, b -> b - a }.sorted()
            val bpm = if (gaps.size >= 2) 60f / gaps[gaps.size / 2] else 0f
            val first = bars.firstOrNull()?.let { d -> beats.indexOfFirst { it >= d - 0.001f } }?.coerceAtLeast(0) ?: 0
            val raw = FloatArray(3 + beats.size + 1 + bars.size)
            raw[0] = bpm
            raw[1] = 1f
            raw[2] = first.toFloat()
            beats.forEachIndexed { i, b -> raw[3 + i] = b }
            raw[3 + beats.size] = -1f
            bars.forEachIndexed { i, b -> raw[4 + beats.size + i] = b }
            return Tempo(raw)
        }
    }
}

private val KEY_NAMES = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")

/** Key of a sound (from NativeAudio.detectKey). */
class MusicKey(raw: FloatArray) {
    val tonic = raw.getOrElse(0) { -1f }.roundToInt()
    val minor = raw.getOrElse(1) { 0f } > 0.5f
    val confidence = raw.getOrElse(2) { 0f }
    /** Short form for file names: "Am", "F#", or "" when there is no clear key. */
    val short: String
        get() = if (tonic < 0) "" else KEY_NAMES[tonic % 12] + if (minor) "m" else ""
    val label: String
        get() = if (tonic < 0) "no clear key" else "${KEY_NAMES[tonic % 12]} ${if (minor) "minor" else "major"}" +
            if (confidence < 0.4f) " (unsure)" else ""
}

/** Song part names, same order as PartLabel in MusicInfo.h. */
enum class PartLabel(val label: String, val color: Long) {
    INTRO("Intro", 0xFF56C2D6),
    VERSE("Verse", 0xFF5BBF6A),
    CHORUS("Chorus", 0xFFE5534B),
    BRIDGE("Bridge", 0xFFB07CE8),
    OUTRO("Outro", 0xFFF0A13C),
    PART("Part", 0xFF8A8F98),
}

/** A found song part: times in seconds of the analysed sound. */
data class FoundPart(val start: Float, val end: Float, val label: PartLabel, val group: Int)

fun parseParts(packed: FloatArray): List<FoundPart> =
    (0 until packed.size / 4).map { i ->
        FoundPart(
            packed[4 * i],
            packed[4 * i + 1],
            PartLabel.entries.getOrElse(packed[4 * i + 2].toInt()) { PartLabel.PART },
            packed[4 * i + 3].toInt(),
        )
    }

/** The drum groove of a drum track (from NativeAudio.detectGroove). */
class Groove(raw: Array<Any>, val bpm: Float, val source: String) {
    val midi = raw[0] as ByteArray
    val midiQuantized = raw[1] as ByteArray
    /** [offset ms, velocity 0..1, count] for each of the 16 sixteenths. */
    val template = raw[2] as FloatArray
    /** Step masks for the 6 drum machine rows. */
    val pattern = (raw[3] as IntArray).toList()
    val hitsPerDrum = (raw[4] as IntArray).toList()
    /** Loudness 0..1 of each drum row on each step (6 x 16, 0 = never played there). */
    val velocities = raw[5] as FloatArray
    /** Timing of each of the 16 steps in ms (late > 0). */
    val offsetsMs = FloatArray(16) { template[3 * it] }

    /** The groove template as JSON, for other apps or later use. */
    fun templateJson(): String {
        val steps = org.json.JSONArray()
        for (s in 0 until 16) {
            steps.put(
                org.json.JSONObject()
                    .put("step", s + 1)
                    .put("offsetMs", template[3 * s].toDouble())
                    .put("velocity", template[3 * s + 1].toDouble())
                    .put("hits", template[3 * s + 2].toInt()),
            )
        }
        val rows = org.json.JSONObject()
        DrumType.entries.forEachIndexed { i, t -> rows.put(t.label, pattern.getOrElse(i) { 0 }) }
        return org.json.JSONObject()
            .put("source", source)
            .put("bpm", bpm.toDouble())
            .put("steps", steps)
            .put("pattern", rows)
            .toString(2)
    }

    /** "Kick 32, Snare 30, ..." for the drums that were found. */
    val summary: String
        get() = DrumType.entries.mapIndexedNotNull { i, t ->
            hitsPerDrum.getOrElse(i) { 0 }.takeIf { it > 0 }?.let { "${t.label} $it" }
        }.joinToString(", ")

    /** How much the off-beats swing: average lateness of steps 3, 7, 11, 15 in ms. */
    val swingMs: Float
        get() {
            val off = listOf(2, 6, 10, 14).filter { template[3 * it + 2] > 0 }
            return if (off.isEmpty()) 0f else off.map { template[3 * it] }.average().toFloat()
        }
}

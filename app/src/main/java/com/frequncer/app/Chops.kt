package com.frequncer.app

import androidx.compose.ui.graphics.Color
import kotlin.math.log2
import kotlin.math.roundToInt

/** Must match SoundType in Analyzer.h (same order). */
enum class SoundType(val label: String, val color: Color) {
    KICK("Kick", Color(0xFFE53935)),
    SNARE("Snare", Color(0xFFFF9800)),
    HIHAT("Hi-hat", Color(0xFFFFEB3B)),
    SUB_BASS("Sub bass", Color(0xFF3F51B5)),
    BASS("Bass", Color(0xFF2196F3)),
    KEYS("Keys", Color(0xFF4CAF50)),
    PAD("Pad", Color(0xFF9C27B0)),
    DRONE("Drone", Color(0xFF795548)),
    PERC("Perc", Color(0xFF9E9E9E)),
    CRASH("Crash", Color(0xFFFFF59D)),
    TOM("Tom", Color(0xFFFF7043));

    /** Which of the 6 user categories this type starts in. */
    val category: DrumType
        get() = when (this) {
            KICK -> DrumType.KICK
            SNARE -> DrumType.SNARE
            HIHAT -> DrumType.HIHAT
            CRASH -> DrumType.CRASH
            TOM -> DrumType.TOM
            else -> DrumType.OTHER
        }
}

/**
 * One found sound. start/end are fractions (0..1) of the whole loaded sound. [userCategory]
 * is the category the user put it in (null = the one its type suggests).
 */
data class Chop(
    val start: Float,
    val end: Float,
    val type: SoundType,
    val pitchHz: Float,
    val userCategory: DrumType? = null,
    // Where it is saved in my sounds (null = not saved).
    val file: java.io.File? = null,
) {
    val note: String? get() = noteName(pitchHz)
    val category: DrumType get() = userCategory ?: type.category
}

fun parseChops(packed: FloatArray): List<Chop> =
    (0 until packed.size / 4).map { i ->
        Chop(
            start = packed[i * 4],
            end = packed[i * 4 + 1],
            type = SoundType.entries.getOrElse(packed[i * 4 + 2].toInt()) { SoundType.PERC },
            pitchHz = packed[i * 4 + 3],
        )
    }

private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/** 440 Hz -> "A4"; null when unpitched. */
fun noteName(hz: Float): String? {
    if (hz <= 0f) return null
    val midi = (69 + 12 * log2(hz / 440f)).roundToInt()
    return NOTE_NAMES[((midi % 12) + 12) % 12] + (midi / 12 - 1)
}

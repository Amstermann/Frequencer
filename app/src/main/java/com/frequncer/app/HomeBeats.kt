package com.frequncer.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Home page: one-tap beats. A mood picks the pattern and tempo, the reels pick the kit
 * flavour, the groove and an effect, Energy makes it busier or emptier, Tempo sets the speed.
 * The beat goes into the drum machine (its kit, pattern, tempo and feel) and plays.
 */
class HomeBeats(private val dm: DrumMachine, private val library: SoundLibrary) {
    class Mood(val name: String, val colour: Long, val bpm: Int, val rows: Map<DrumType, List<Int>>)

    val moods = listOf(
        Mood("Chill", 0xFF56C2D6, 85, mapOf(DrumType.KICK to listOf(0, 10), DrumType.SNARE to listOf(4, 12),
            DrumType.HIHAT to listOf(0, 2, 4, 6, 8, 10, 12, 14), DrumType.OTHER to listOf(7))),
        Mood("Hype", 0xFFE5534B, 140, mapOf(DrumType.KICK to listOf(0, 7, 10), DrumType.SNARE to listOf(4, 12),
            DrumType.HIHAT to (0 until 16).toList(), DrumType.CRASH to listOf(0), DrumType.TOM to listOf(14))),
        Mood("Dark", 0xFFB07CE8, 100, mapOf(DrumType.KICK to listOf(0, 3, 8, 11), DrumType.SNARE to listOf(12),
            DrumType.HIHAT to listOf(2, 6, 10, 14), DrumType.TOM to listOf(14), DrumType.OTHER to listOf(6))),
        Mood("Lo-fi", 0xFFF0A13C, 80, mapOf(DrumType.KICK to listOf(0, 9, 11), DrumType.SNARE to listOf(4, 12),
            DrumType.HIHAT to listOf(0, 2, 4, 6, 8, 10, 12, 14))),
        Mood("Boom bap", 0xFFE6D84A, 90, mapOf(DrumType.KICK to listOf(0, 7, 9), DrumType.SNARE to listOf(4, 12),
            DrumType.HIHAT to listOf(0, 2, 4, 6, 8, 10, 12, 14), DrumType.OTHER to listOf(15))),
        Mood("House", 0xFF5BBF6A, 124, mapOf(DrumType.KICK to listOf(0, 4, 8, 12), DrumType.SNARE to listOf(4, 12),
            DrumType.HIHAT to listOf(2, 6, 10, 14), DrumType.OTHER to listOf(3, 11), DrumType.CRASH to listOf(0))),
        Mood("Trap", 0xFFE05AA0, 140, mapOf(DrumType.KICK to listOf(0, 6, 10), DrumType.SNARE to listOf(8),
            DrumType.HIHAT to (0 until 16).toList(), DrumType.OTHER to listOf(8))),
        Mood("Drum & bass", 0xFF4A7BF0, 172, mapOf(DrumType.KICK to listOf(0, 10), DrumType.SNARE to listOf(4, 12),
            DrumType.HIHAT to listOf(0, 2, 4, 6, 8, 10, 12, 14), DrumType.TOM to listOf(15))),
        Mood("Reggaeton", 0xFF3CC8A0, 95, mapOf(DrumType.KICK to listOf(0, 4, 8, 12), DrumType.SNARE to listOf(3, 6, 11, 14),
            DrumType.HIHAT to listOf(0, 2, 4, 6, 8, 10, 12, 14))),
        Mood("EBM", 0xFFB0413E, 125, mapOf(DrumType.KICK to listOf(0, 4, 8, 12), DrumType.SNARE to listOf(4, 12),
            DrumType.HIHAT to (0 until 16).toList(), DrumType.TOM to listOf(14), DrumType.OTHER to listOf(6))),
        Mood("Synthpop", 0xFFC78BF0, 118, mapOf(DrumType.KICK to listOf(0, 8, 10), DrumType.SNARE to listOf(4, 12),
            DrumType.HIHAT to listOf(0, 2, 4, 6, 8, 10, 12, 14), DrumType.OTHER to listOf(12))),
        Mood("Trance", 0xFF5ED3F0, 138, mapOf(DrumType.KICK to listOf(0, 4, 8, 12), DrumType.SNARE to listOf(4, 12),
            DrumType.HIHAT to listOf(2, 6, 10, 14), DrumType.OTHER to listOf(4, 12), DrumType.CRASH to listOf(0))),
    )
    val kits = KIT_NAMES
    val grooves = listOf("Straight", "Swing", "Shuffle", "Half-time", "Laid back", "Push", "Drunk", "Bounce")
    val fxs = listOf("Clean", "Tape", "Room", "Crush", "Muffled", "Echo", "Flanger", "Radio")

    var mood by mutableIntStateOf(3)
    var energy by mutableFloatStateOf(.6f)
    var tempo by mutableFloatStateOf((80 - 70) / 110f)   // dial 0..1 = 70..180 BPM
    var mySounds by mutableStateOf(true)
    /** Built-in drums: true = only the chosen kit's sounds, false = any sound from all kits. */
    var kitOnly by mutableStateOf(true)
    var kit by mutableIntStateOf(0)
    var groove by mutableIntStateOf(1)
    var fx by mutableIntStateOf(1)
    /** Locked reels keep their value when you Spin. */
    var kitLocked by mutableStateOf(false)
    var grooveLocked by mutableStateOf(false)
    var fxLocked by mutableStateOf(false)
    /** Hits knob: 0 = a basic pattern, 0.5 = the mood as it is, 1 = busy (see [HitsLayer]). */
    var hits by mutableFloatStateOf(.5f)
    var made by mutableStateOf(false)
        private set
    /** The Energy and Hits the current beat was made with. */
    var madeEnergy = -1f
        private set
    var madeHits = -1f
        private set
    private var seed = 1

    /** Tempo in half BPM steps. */
    val bpm: Float get() = Math.round((70 + tempo * 110) * 2) / 2f
    /** Always one decimal ("120.0", "120.5") so the label keeps its length. */
    val bpmLabel: String get() = "%.1f".format(bpm)
    /** Home arrows: false = Nudge (DJ-style, hold to push the beat), true = Tempo (0.5 BPM a tap). */
    var arrowsTempo by mutableStateOf(false)

    fun stepBpm(d: Float) {
        tempo = ((bpm + d).coerceIn(70f, 180f) - 70f) / 110f
    }

    private val taps = ArrayList<Long>()
    /** Taps so far in this run of taps (0 after a pause), for the button label. */
    var tapCount by mutableStateOf(0)
        private set

    /**
     * Tap tempo: [now] in ms. The average of the last 8 taps sets the tempo (half BPM steps,
     * 70..180). A pause over 2 s starts a new run of taps.
     */
    fun tap(now: Long) {
        if (taps.isNotEmpty() && now - taps.last() > 2000) taps.clear()
        taps.add(now)
        while (taps.size > 8) taps.removeAt(0)
        tapCount = taps.size
        if (taps.size >= 2 && taps.last() > taps.first()) {
            val b = 60000f * (taps.size - 1) / (taps.last() - taps.first())
            tempo = ((Math.round(b * 2) / 2f).coerceIn(70f, 180f) - 70f) / 110f
        }
    }

    fun pickMood(i: Int) {
        mood = i
        tempo = ((moods[i].bpm - 70) / 110f).coerceIn(0f, 1f)
    }

    /** Spin: new values on the reels that are not locked (then call make). */
    fun spin() {
        val r = Random(System.nanoTime())
        if (!kitLocked) kit = r.nextInt(kits.size)
        if (!grooveLocked) groove = r.nextInt(grooves.size)
        if (!fxLocked) fx = r.nextInt(fxs.size)
        seed = r.nextInt()
    }

    /** Again: the same settings, a new variation. */
    fun again(): String {
        seed++
        return make()
    }

    /** Puts the beat in the drum machine and plays it. Returns a line for the status. */
    fun make(): String {
        val r = Random(seed)
        val m = moods[mood]
        // Pattern, with Energy: low thins the hats and drops extras, high adds hats, ghost kicks, a fill.
        val steps = DrumType.entries.associateWith { (m.rows[it] ?: emptyList()).toMutableSet() }
        val hats = steps.getValue(DrumType.HIHAT)
        if (energy < .33f) {
            hats.removeAll { it % 4 != 0 }
            steps.getValue(DrumType.OTHER).clear()
            steps.getValue(DrumType.TOM).clear()
        } else if (energy > .66f) {
            if (hats.isNotEmpty()) for (s in 0 until 16) if (r.nextFloat() < (energy - .5f)) hats += s
            repeat(1 + (energy * 2).toInt()) { steps.getValue(DrumType.KICK) += listOf(3, 6, 11, 14).random(r) }
            if (energy > .85f) steps.getValue(DrumType.TOM).addAll(listOf(13, 15))
            steps.getValue(DrumType.CRASH) += 0
        }
        if (grooves[groove] == "Half-time") {
            steps.getValue(DrumType.SNARE).apply { clear(); add(8) }
        }
        val shaped = HitsLayer.apply(steps, hits, r)
        val masks = DrumType.entries.map { t -> shaped.getValue(t).fold(0) { acc, s -> acc or (1 shl s) } }

        // Kit: my sounds when asked and there are some; else the built-in drums, of this kit
        // only or picked at random from all kits; else drum sounds made here. Built-in drums
        // already have their kit's character, so only the FX reel goes on them.
        val sounds = DrumType.entries.map { t ->
            val mine = if (mySounds) library.sounds(t) else emptyList()
            val own = if (mine.isNotEmpty()) runCatching { library.load(mine.random(r)) }.getOrNull() else null
            if (own != null) return@map own to true
            val built = if (kitOnly) library.builtin(kits[kit], t) else kits.flatMap { library.builtin(it, t) }
            val b = if (built.isNotEmpty()) runCatching { library.load(built.random(r)) }.getOrNull() else null
            if (b != null) b to false else KitSound("${kits[kit]} ${t.label}", synth(t, kit, r), RATE) to true
        }.map { (s, kitToo) -> KitSound(s.name, flavour(s.samples, s.sampleRate, kitToo), s.sampleRate, s.file) }

        // Groove: timing per 16th (ms, late +, early -) and loudness per drum and step.
        val g = grooves[groove]
        val swingMs = when (g) { "Swing" -> 22f; "Shuffle" -> 40f; "Bounce" -> 30f; else -> 0f }
        val offsets = FloatArray(16) { st ->
            when (g) {
                "Laid back" -> (if (st % 2 == 1) 12f else 0f) + (if (st == 4 || st == 12) 18f else 0f)
                "Push" -> if (st % 2 == 1) -14f else if (st % 4 == 2) -6f else 0f
                "Drunk" -> r.nextFloat() * 28f
                else -> if (st % 2 == 1) swingMs else 0f
            }
        }
        val velocities = FloatArray(96) { 1f }
        if (g == "Bounce") {
            // Hats louder on the off 16ths, softer on the beat.
            val hat = DrumType.HIHAT.ordinal
            for (st in 0 until 16) velocities[hat * 16 + st] = if (st % 2 == 1) 1f else .6f
        }
        val feelOn = offsets.any { it != 0f } || velocities.any { it != 1f }

        dm.edit("Home beat: ${m.name}") {
            // Drums locked on the Drums page keep their sound.
            DrumType.entries.forEachIndexed { i, _ -> if (i !in dm.soundLocks || dm.kit[i] == null) dm.setSound(i, sounds[i]) }
            dm.setPattern(masks)
            dm.changeBpm(bpm.toFloat())
            dm.setFeel(if (feelOn) GrooveFeel("$g (Home)", offsets, velocities) else null)
        }
        for (s in 0 until 16) dm.setHatVelocity(s, if (s % 4 == 0) 1f else if (s % 2 == 0) .75f else .55f + r.nextFloat() * .2f)
        if (!dm.playing) dm.togglePlay()
        made = true
        madeEnergy = energy
        madeHits = hits
        return "${m.name} at $bpmLabel BPM: ${kits[kit]} kit, ${grooves[groove]}, ${fxs[fx]}"
    }

    /** The kit reel's flavour and the FX reel on one drum sound. */
    private fun flavour(x: FloatArray, rate: Int, kitToo: Boolean = true): FloatArray {
        var y = if (kitToo) kitFlavour(x, rate, kits[kit]) else x
        y = when (fxs[fx]) {
            "Tape" -> Dsp.drive(Fx.apply("Timbre", y, rate, .4f), .1f)
            "Room" -> Fx.apply("Reverb", y.copyOf(y.size + rate / 3), rate, .3f)
            "Crush" -> Fx.apply("Crush", y, rate, .4f)
            "Muffled" -> Dsp.biquad(y, rate, 1200f, lowPass = true)
            "Echo" -> Fx.apply("Delay", y.copyOf(y.size + rate * 2 / 3), rate, .35f)
            "Flanger" -> Fx.apply("Flanger", y, rate, .5f)
            "Radio" -> Dsp.drive(Dsp.biquad(Dsp.biquad(y, rate, 500f, lowPass = false), rate, 3000f, lowPass = true), .3f)
            else -> y
        }
        for (i in y.indices) y[i] = y[i].coerceIn(-1f, 1f)
        return y
    }

    companion object {
        const val RATE = 44100
        val KIT_NAMES = listOf("Dusty", "Punchy", "Soft", "Crunchy", "808", "Vinyl", "Metal", "Airy")

        /** The kit reel's character on one drum sound. */
        fun kitFlavour(x: FloatArray, rate: Int, kit: String): FloatArray = when (kit) {
            "Dusty" -> Fx.apply("Crush", Dsp.biquad(x, rate, 6000f, lowPass = true), rate, .15f)
            "Punchy" -> Dsp.drive(x, .25f)
            "Soft" -> Dsp.biquad(x, rate, 9000f, lowPass = true).also { for (i in it.indices) it[i] *= .7f }
            "808" -> Dsp.drive(Dsp.resample(x, .82f), .15f)   // lower and longer
            "Vinyl" -> Dsp.biquad(x, rate, 7000f, lowPass = true).also { v ->
                // A little crackle: rare soft clicks.
                val c = Random(v.size)
                for (i in v.indices) if (c.nextFloat() < .0015f) v[i] += (c.nextFloat() - .5f) * .25f
            }
            "Metal" -> Fx.apply("Comb filter", x, rate, .45f)
            "Airy" -> Fx.apply("Timbre", Dsp.biquad(x, rate, 150f, lowPass = false), rate, .75f).also { for (i in it.indices) it[i] *= .8f }
            else -> Fx.apply("Crush", x, rate, .45f)   // Crunchy
        }


        /** Drum sounds made from sine sweeps and noise, so Home works with an empty My sounds. */
        fun synth(t: DrumType, kit: Int, r: Random): FloatArray {
            fun len(s: Float) = (RATE * s).toInt()
            fun noise() = r.nextFloat() * 2 - 1
            val tune = 1f + (r.nextFloat() - .5f) * .1f
            return when (t) {
                DrumType.KICK -> {
                    var ph = 0.0
                    FloatArray(len(.45f)) {
                        val s = it.toFloat() / RATE
                        ph += 2 * PI * (48 * tune + 130 * exp(-s * 30)) / RATE
                        (sin(ph) * exp(-s * 6.0) * .95 + (if (kit == 1 && it < 60) noise() * .3 else 0.0)).toFloat()
                    }
                }
                DrumType.SNARE -> {
                    val n = FloatArray(len(.3f)) { noise() }
                    val hp = Dsp.biquad(n, RATE, 1500f, lowPass = false)
                    FloatArray(n.size) {
                        val s = it.toFloat() / RATE
                        (sin(2 * PI * 185 * tune * s) * exp(-s * 20.0) * .5 + hp[it] * exp(-s * 13.0) * .75).toFloat()
                    }
                }
                DrumType.HIHAT -> {
                    val hp = Dsp.biquad(FloatArray(len(.12f)) { noise() }, RATE, 7500f, lowPass = false)
                    FloatArray(hp.size) { (hp[it] * exp(-it.toFloat() / RATE * 40.0) * .8).toFloat() }
                }
                DrumType.CRASH -> {
                    val hp = Dsp.biquad(FloatArray(len(1.4f)) { noise() }, RATE, 4500f, lowPass = false)
                    FloatArray(hp.size) { (hp[it] * exp(-it.toFloat() / RATE * 3.0) * .55).toFloat() }
                }
                DrumType.TOM -> {
                    var ph = 0.0
                    FloatArray(len(.4f)) {
                        val s = it.toFloat() / RATE
                        ph += 2 * PI * (95 * tune + 45 * exp(-s * 12)) / RATE
                        (sin(ph) * exp(-s * 8.0) * .85).toFloat()
                    }
                }
                DrumType.OTHER -> {
                    // Clap: three quick bursts, then a tail.
                    val n = Dsp.biquad(Dsp.biquad(FloatArray(len(.35f)) { noise() }, RATE, 900f, lowPass = false), RATE, 3200f, lowPass = true)
                    FloatArray(n.size) {
                        val s = it.toFloat() / RATE
                        val burst = s < .03f && (s * 1000).toInt() % 10 < 4
                        (n[it] * (if (burst) 1.0 else exp(-(s - .03).coerceAtLeast(0.0) * 14.0)) * 1.3).toFloat()
                    }
                }
            }.also { Dsp.normalize(it); for (i in it.indices) it[i] *= .9f }
        }
    }
}

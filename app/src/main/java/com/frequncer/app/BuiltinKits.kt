package com.frequncer.app

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * The drums that come with the app: for each of the 8 Home kits (Dusty, Punchy, ... Airy),
 * 6 kicks, 6 snares, 6 hats, 6 toms, 6 crashes and 6 others. Each of the 6 is a different
 * drum (tuning, length, tone), and the kit's character goes on top (the same as on Home).
 * Made once on the phone and kept as WAV files (see [SoundLibrary.makeBuiltins]).
 */
object BuiltinKits {
    const val RATE = HomeBeats.RATE
    const val PER_TYPE = 6
    /** Bump when the sounds change, so phones make them again. */
    const val VERSION = 1
    val KITS = HomeBeats.KIT_NAMES

    fun sound(kit: Int, t: DrumType, v: Int): FloatArray {
        val r = Random(kit * 1000 + t.ordinal * 10 + v)
        val x = raw(t, v, KITS[kit], r)
        val y = HomeBeats.kitFlavour(x, RATE, KITS[kit])
        for (i in y.indices) y[i] = y[i].coerceIn(-1f, 1f)
        Dsp.normalize(y)
        for (i in y.indices) y[i] *= .9f
        return y
    }

    /** Drum [v] (0..5) of type [t]: from low/short to high/long, or six kinds for Other. */
    fun raw(t: DrumType, v: Int, kit: String, r: Random): FloatArray {
        val f = v / 5f
        fun len(s: Float) = (RATE * s).toInt()
        fun noise() = r.nextFloat() * 2 - 1
        fun env(i: Int, rate: Double) = exp(-i.toDouble() / RATE * rate)
        return when (t) {
            DrumType.KICK -> {
                val base = 42 + 18 * f
                val sweep = 90 + 110 * r.nextFloat()
                val decay = (if (kit == "808") 2.5 else 4.0) + 5.0 * (1 - f)
                val click = if (kit == "Punchy" || v % 2 == 1) .35 else .12
                var ph = 0.0
                FloatArray(len(if (kit == "808") .9f else .5f)) {
                    val s = it.toDouble() / RATE
                    ph += 2 * PI * (base + sweep * exp(-s * (25 + 20 * f))) / RATE
                    (sin(ph) * exp(-s * decay) + (if (it < 90) noise() * click * (1 - it / 90.0) else 0.0)).toFloat()
                }
            }
            DrumType.SNARE -> {
                val tone = 160 + 90 * f
                val hp = Dsp.biquad(FloatArray(len(.35f)) { noise() }, RATE, 900f + 1600f * r.nextFloat(), lowPass = false)
                val noiseDecay = 9.0 + 10.0 * (1 - f)
                val mix = .35 + .3 * r.nextFloat()
                FloatArray(hp.size) {
                    (sin(2 * PI * tone * it / RATE) * env(it, 22.0) * mix + hp[it] * env(it, noiseDecay) * (1 - mix + .2)).toFloat()
                }
            }
            DrumType.HIHAT -> {
                // Closed (short) to open (long), brighter or darker.
                val hp = Dsp.biquad(FloatArray(len(.08f + .35f * f)) { noise() }, RATE, 6000f + 4000f * r.nextFloat(), lowPass = false)
                val decay = 70.0 - 58.0 * f
                FloatArray(hp.size) { (hp[it] * env(it, decay)).toFloat() }
            }
            DrumType.TOM -> {
                // Floor tom up to high tom.
                val base = 70 + 130 * f
                var ph = 0.0
                FloatArray(len(.55f - .2f * f)) {
                    val s = it.toDouble() / RATE
                    ph += 2 * PI * (base + base * .45 * exp(-s * 14)) / RATE
                    (sin(ph) * exp(-s * (6.0 + 6.0 * f)) + (if (it < 60) noise() * .15 else 0.0)).toFloat()
                }
            }
            DrumType.CRASH -> {
                val n = len(1.0f + 1.2f * f)
                val hp = Dsp.biquad(FloatArray(n) { noise() }, RATE, 3000f + 3500f * r.nextFloat(), lowPass = false)
                val decay = 4.5 - 2.5 * f
                // A little ring on some of them (more like a ride).
                val ring = if (v % 3 == 2) .15 else 0.0
                FloatArray(n) { (hp[it] * env(it, decay) + ring * sin(2 * PI * 3200 * it / RATE) * env(it, 3.0)).toFloat() }
            }
            DrumType.OTHER -> when (v) {
                0 -> {   // clap
                    val n = Dsp.biquad(Dsp.biquad(FloatArray(len(.35f)) { noise() }, RATE, 900f, lowPass = false), RATE, 3200f, lowPass = true)
                    FloatArray(n.size) {
                        val s = it.toFloat() / RATE
                        val burst = s < .03f && (s * 1000).toInt() % 10 < 4
                        (n[it] * (if (burst) 1.0 else exp(-(s - .03).coerceAtLeast(0.0) * 14.0))).toFloat()
                    }
                }
                1 -> FloatArray(len(.08f)) { (sin(2 * PI * 820 * it / RATE) * env(it, 60.0) + noise() * env(it, 300.0) * .5).toFloat() }  // rim
                2 -> FloatArray(len(.3f)) {   // cowbell
                    val sq = { hz: Double -> if (sin(2 * PI * hz * it / RATE) >= 0) 1.0 else -1.0 }
                    ((sq(540.0) + sq(800.0)) * .4 * env(it, 9.0)).toFloat()
                }
                3 -> Dsp.biquad(FloatArray(len(.15f)) { noise() }, RATE, 5000f, lowPass = false).let { n ->   // shaker
                    FloatArray(n.size) { val s = it.toDouble() / n.size; (n[it] * sin(PI * s) * sin(PI * s)).toFloat() }
                }
                4 -> FloatArray(len(.12f)) { (sin(2 * PI * 1250 * it / RATE) * env(it, 38.0)).toFloat() }   // wood block
                else -> {   // snap
                    val n = Dsp.biquad(FloatArray(len(.12f)) { noise() }, RATE, 2000f, lowPass = false)
                    FloatArray(n.size) { (n[it] * env(it, 45.0)).toFloat() }
                }
            }
        }
    }
}

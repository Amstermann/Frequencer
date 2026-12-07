package com.frequncer.app

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * The drums that come with the app: for each of the 8 Home kits (Dusty, Punchy, ... Airy),
 * 12 kicks, 12 snares, 12 hats, 12 toms, 12 crashes and 12 others. 1-6 are classic drums from
 * low/short to high/long; 7-12 are made other ways (FM, machine metal, layered, swept, crushed).
 * The kit's character goes on top (the same as on Home).
 * Made once on the phone and kept as WAV files (see [SoundLibrary.makeBuiltins]).
 */
object BuiltinKits {
    const val RATE = HomeBeats.RATE
    const val PER_TYPE = 12
    /** Bump when the sounds change, so phones make them again. */
    const val VERSION = 2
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
        if (v >= 6) return more(t, v - 6, r)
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

    /** Drums 7-12: each made a different way from 1-6 and from each other. */
    private fun more(t: DrumType, v: Int, r: Random): FloatArray {
        fun len(s: Float) = (RATE * s).toInt()
        fun noise() = r.nextFloat() * 2 - 1
        fun env(i: Int, rate: Double) = exp(-i.toDouble() / RATE * rate)
        fun sq(hz: Double, i: Int) = if (sin(2 * PI * hz * i / RATE) >= 0) 1.0 else -1.0
        // The classic six square waves of a drum machine hat or cymbal.
        fun metal(i: Int) = listOf(205.3, 304.4, 369.6, 522.7, 540.0, 800.0).sumOf { sq(it, i) } / 6
        fun shaped(x: FloatArray, rate: Double) = FloatArray(x.size) { (x[it] * env(it, rate)).toFloat() }
        fun hp(n: Int, hz: Float) = Dsp.biquad(FloatArray(n) { noise() }, RATE, hz, lowPass = false)
        fun crush(x: FloatArray, bits: Int, hold: Int): FloatArray {
            val q = (1 shl (bits - 1)).toFloat()
            var last = 0f
            return FloatArray(x.size) { i -> if (i % hold == 0) last = Math.round(x[i] * q) / q; last }
        }
        fun sweep(seconds: Float, body: (s: Double, ph: Double) -> Double, hz: (Double) -> Double): FloatArray {
            var ph = 0.0
            return FloatArray(len(seconds)) {
                val s = it.toDouble() / RATE
                ph += 2 * PI * hz(s) / RATE
                body(s, ph).toFloat()
            }
        }
        return when (t) {
            DrumType.KICK -> when (v) {
                0 -> sweep(.5f, { s, ph -> sin(ph + 2.5 * exp(-s * 30) * sin(ph * 2)) * exp(-s * 7) }) { s -> 50 + 80 * exp(-s * 40) }   // FM
                1 -> sweep(1.2f, { s, ph -> kotlin.math.tanh(3 * sin(ph) * exp(-s * 2.2)) }) { s -> 38 + 60 * exp(-s * 20) }   // long distorted boom
                2 -> sweep(.25f, { s, ph -> sin(ph) * exp(-s * 16) + (if (s < .001) .6 * sin(2 * PI * 3000 * s) else 0.0) }) { s -> 60 + 300 * exp(-s * 70) }   // hard techno
                3 -> {   // with a rumble tail
                    val n = Dsp.biquad(FloatArray(len(.6f)) { noise() }, RATE, 400f, lowPass = true)
                    val k = sweep(.6f, { s, ph -> sin(ph) * exp(-s * 8) }) { s -> 48 + 90 * exp(-s * 35) }
                    FloatArray(k.size) { (k[it] + n[it] * 1.5 * env(it, 4.0)).toFloat() }
                }
                4 -> sweep(.4f, { s, ph -> sin(ph) * exp(-s * 9) }) { s -> 40 + 600 * exp(-s * 18) }   // zap
                else -> Dsp.biquad(sweep(.5f, { s, ph -> sin(ph) * (1 - exp(-s * 400)) * exp(-s * 9) }) { s -> 55 + 25 * exp(-s * 15) }, RATE, 300f, lowPass = true)   // soft thump
            }
            DrumType.SNARE -> when (v) {
                0 -> FloatArray(len(.2f)) { (sin(2 * PI * 330 * it / RATE) * env(it, 30.0) * .6 + noise() * env(it, 25.0) * .6 + (if (it < 30) .8 * noise() else 0.0)).toFloat() }   // rimshot
                1 -> Dsp.biquad(FloatArray(len(.45f)) { noise() }, RATE, 5000f, lowPass = true).let { n -> FloatArray(n.size) { (n[it] * (1 - env(it, 60.0)) * env(it, 7.0) * 1.3).toFloat() } }   // brush
                2 -> hp(len(1.0f), 700f).let { n -> FloatArray(n.size) { (sin(2 * PI * 200 * it / RATE) * env(it, 18.0) * .5 + n[it] * (env(it, 14.0) * .7 + env(it, 3.5) * .25)).toFloat() } }   // big room
                3 -> shaped(hp(len(.12f), 3000f), 35.0)   // tight electronic
                4 -> sweep(.3f, { s, ph -> sin(ph) * exp(-s * 20) * .7 + noise() * exp(-s * 16) * .5 }) { s -> 180 + 260 * exp(-s * 40) }   // pitched, falling
                else -> hp(len(.4f), 1100f).let { n ->   // clap + snare
                    FloatArray(n.size) {
                        val s = it.toFloat() / RATE
                        val burst = s < .025f && (s * 1000).toInt() % 8 < 3
                        (n[it] * (if (burst) 1.0 else env(it, 12.0)) * .8 + sin(2 * PI * 190 * it / RATE) * env(it, 25.0) * .4).toFloat()
                    }
                }
            }
            DrumType.HIHAT -> when (v) {
                0 -> shaped(Dsp.biquad(FloatArray(len(.09f)) { metal(it).toFloat() }, RATE, 7000f, lowPass = false), 55.0)   // machine closed
                1 -> shaped(Dsp.biquad(FloatArray(len(.6f)) { metal(it).toFloat() }, RATE, 7000f, lowPass = false), 6.0)    // machine open
                2 -> shaped(Dsp.biquad(hp(len(.15f), 4000f), RATE, 7000f, lowPass = true), 30.0)   // dark
                3 -> shaped(hp(len(.9f), 9000f), 3.5)   // sizzle
                4 -> shaped(hp(len(.05f), 8000f), 90.0)   // pedal
                else -> crush(shaped(hp(len(.12f), 6000f), 35.0), 5, 3)   // lo-fi
            }
            DrumType.TOM -> when (v) {
                0 -> sweep(.5f, { s, ph -> sin(ph) * exp(-s * 7) }) { s -> 90 + 220 * exp(-s * 9) }   // electronic sweep
                1 -> FloatArray(len(.3f)) { (sin(2 * PI * 330 * it / RATE) * env(it, 14.0) + sin(2 * PI * 520 * it / RATE) * env(it, 30.0) * .4).toFloat() }   // conga
                2 -> FloatArray(len(.2f)) { (sin(2 * PI * 480 * it / RATE) * env(it, 22.0) + noise() * env(it, 200.0) * .3).toFloat() }   // bongo
                3 -> {   // noisy floor tom
                    val n = Dsp.biquad(FloatArray(len(.6f)) { noise() }, RATE, 900f, lowPass = true)
                    val k = sweep(.6f, { s, ph -> sin(ph) * exp(-s * 5) }) { s -> 65 + 30 * exp(-s * 10) }
                    FloatArray(k.size) { (k[it] + n[it] * env(it, 10.0) * .8).toFloat() }
                }
                4 -> sweep(.45f, { s, ph -> sin(ph + 1.8 * exp(-s * 12) * sin(ph * 1.5)) * exp(-s * 8) }) { 140.0 }   // FM
                else -> FloatArray(len(.5f)) { (sin(2 * PI * 420 * it / RATE) * env(it, 9.0) + sin(2 * PI * 1130 * it / RATE) * env(it, 12.0) * .3 + noise() * env(it, 80.0) * .3).toFloat() }   // timbale
            }
            DrumType.CRASH -> when (v) {
                0 -> shaped(Dsp.biquad(FloatArray(len(1.6f)) { metal(it).toFloat() }, RATE, 4000f, lowPass = false), 2.5)   // machine cymbal
                1 -> shaped(Dsp.biquad(FloatArray(len(1.3f)) { kotlin.math.tanh(noise() * 3.0 + metal(it)).toFloat() }, RATE, 2500f, lowPass = false), 3.0)   // china
                2 -> shaped(hp(len(.6f), 6000f), 7.0)   // splash
                3 -> hp(len(1.4f), 4500f).let { n -> FloatArray(n.size) { (n[it] * exp(-(n.size - it).toDouble() / RATE * 3.5)).toFloat() } }   // reverse
                4 -> hp(len(1.8f), 7000f).let { n -> FloatArray(n.size) { (n[it] * env(it, 2.0) * .5 + (sin(2 * PI * 2900 * it / RATE) + sin(2 * PI * 4350 * it / RATE)) * env(it, 2.5) * .25).toFloat() } }   // ride + bell
                else -> Dsp.biquad(hp(len(2.0f), 2000f), RATE, 6000f, lowPass = true).let { n -> FloatArray(n.size) { (n[it] * (1 - env(it, 40.0)) * env(it, 1.6)).toFloat() } }   // dark wash
            }
            DrumType.OTHER -> when (v) {
                0 -> FloatArray(len(.06f)) { (sin(2 * PI * 2500 * it / RATE) * env(it, 70.0)).toFloat() }   // claves
                1 -> hp(len(.3f), 7000f).let { n -> FloatArray(n.size) { val s = it.toFloat() / RATE; (n[it] * (if ((s * 1000).toInt() % 25 < 6) 1.0 else .35) * env(it, 9.0)).toFloat() } }   // tambourine
                2 -> FloatArray(len(1.2f)) { (sin(2 * PI * 4100 * it / RATE) * env(it, 3.0) + sin(2 * PI * 6300 * it / RATE) * env(it, 5.0) * .3).toFloat() }   // triangle
                3 -> sweep(.25f, { s, ph -> sin(ph) * exp(-s * 12) }) { s -> 200 + 3000 * exp(-s * 25) }   // laser
                4 -> FloatArray(len(.3f)) { val s = it.toDouble() / RATE; (noise() * sin(2 * PI * (300 + 1500 * sin(PI * s / .3)) * s) * env(it, 6.0)).toFloat() }   // scratch-like
                else -> FloatArray(len(.35f)) { (sin(2 * PI * 900 * it / RATE) * env(it, 14.0) + sin(2 * PI * 1350 * it / RATE) * env(it, 18.0) * .6).toFloat() }   // agogo
            }
        }
    }
}

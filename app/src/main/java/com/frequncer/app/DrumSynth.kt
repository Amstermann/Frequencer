package com.frequncer.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * One drum sound made from scratch: a tone (oscillator with its own pitch modulation and
 * attack/decay) and a filtered noise (with its own envelope), mixed, then EQ, distortion
 * and level. Every control is 0..1 (or a choice), so the page can draw it as a slider or knob.
 */
data class SynthPatch(
    val name: String = "Kick",
    // Oscillator
    val wave: Int = 0,            // 0 sine, 1 triangle, 2 saw
    val oscFreq: Float = .22f,    // 20 Hz .. 20 kHz (log)
    val modMode: Int = 0,         // 0 decay, 1 sine, 2 noise
    val modAmount: Float = .72f,  // -96 .. +96 semitones (0.5 = none)
    val modRate: Float = .3f,     // decay time 1 ms..2 s, or LFO 0.1 Hz..2 kHz (log)
    val oscAttack: Float = 0f,    // 0 .. 2 s
    val oscDecay: Float = .65f,   // 5 ms .. 4 s
    // Noise
    val filterMode: Int = 0,      // 0 low-pass, 1 band-pass, 2 high-pass
    val filterFreq: Float = .7f,  // 20 Hz .. 20 kHz (log)
    val filterQ: Float = .1f,     // 0.5 .. 20
    val noiseEnv: Int = 0,        // 0 exponential, 1 linear, 2 clap (bursts)
    val noiseAttack: Float = 0f,
    val noiseDecay: Float = .2f,
    // Mix and tone
    val mix: Float = .1f,         // 0 tone only .. 1 noise only
    val eqFreq: Float = .5f,      // 20 Hz .. 20 kHz (log)
    val eqGain: Float = .5f,      // -24 .. +24 dB (0.5 = flat)
    val distort: Float = .1f,
    val level: Float = .8f,
) {
    val oscHz: Float get() = logRange(oscFreq)
    val filterHz: Float get() = logRange(filterFreq)
    val eqHz: Float get() = logRange(eqFreq)
    val semitones: Float get() = (modAmount - .5f) * 192f
    val q: Float get() = .5f * 40f.pow(filterQ)
    val eqDb: Float get() = (eqGain - .5f) * 48f
    /** Pitch decay time (s) or LFO rate (Hz), depending on [modMode]. */
    val modSeconds: Float get() = .001f * 2000f.pow(modRate)
    val modHz: Float get() = .1f * 20000f.pow(modRate)

    companion object {
        fun logRange(x: Float) = 20f * 1000f.pow(x.coerceIn(0f, 1f))
        fun attackSeconds(x: Float) = 2f * x * x * x
        fun decaySeconds(x: Float) = .005f * 800f.pow(x.coerceIn(0f, 1f))
    }
}

object DrumSynth {
    const val RATE = 44100

    /** Starting sounds to shape from. */
    val PRESETS = listOf(
        SynthPatch("Kick"),
        SynthPatch("Snare", wave = 1, oscFreq = .39f, modAmount = .58f, modRate = .25f, oscDecay = .47f,
            filterMode = 2, filterFreq = .62f, filterQ = .15f, noiseDecay = .585f, mix = .62f, eqFreq = .55f, eqGain = .6f, distort = .15f),
        SynthPatch("Hat", wave = 2, oscFreq = .85f, modAmount = .5f, oscDecay = .34f,
            filterMode = 2, filterFreq = .86f, filterQ = .3f, noiseDecay = .37f, mix = .9f, distort = 0f),
        SynthPatch("Open hat", wave = 2, oscFreq = .85f, modAmount = .5f, oscDecay = .5f,
            filterMode = 2, filterFreq = .84f, filterQ = .3f, noiseDecay = .69f, mix = .9f, distort = 0f),
        SynthPatch("Tom", wave = 0, oscFreq = .3f, modAmount = .62f, modRate = .45f, oscDecay = .635f,
            filterMode = 0, filterFreq = .5f, noiseDecay = .15f, mix = .15f, distort = .05f),
        SynthPatch("Clap", wave = 1, oscFreq = .5f, modAmount = .5f, oscDecay = .05f,
            filterMode = 1, filterFreq = .6f, filterQ = .2f, noiseEnv = 2, noiseDecay = .61f, mix = .97f, distort = .1f),
        SynthPatch("Cowbell", wave = 2, oscFreq = .52f, modMode = 1, modAmount = .53f, modRate = .7f, oscDecay = .585f,
            filterMode = 1, filterFreq = .6f, filterQ = .6f, noiseDecay = .05f, mix = .05f, eqFreq = .6f, eqGain = .65f, distort = .2f),
        SynthPatch("Zap", wave = 0, oscFreq = .3f, modAmount = .95f, modRate = .35f, oscDecay = .585f, mix = 0f, distort = .3f),
        SynthPatch("808", wave = 0, oscFreq = .14f, modAmount = .6f, modRate = .3f, oscDecay = .82f, mix = 0f, distort = .25f),
    )

    /** A random sound that still sounds like a drum: short envelopes, sensible ranges. */
    fun random(r: Random = Random(System.nanoTime())): SynthPatch = SynthPatch(
        name = "Random",
        wave = r.nextInt(3),
        oscFreq = .1f + r.nextFloat() * .6f,
        modMode = if (r.nextFloat() < .7f) 0 else 1 + r.nextInt(2),
        modAmount = .5f + (r.nextFloat() - .3f) * .5f,
        modRate = r.nextFloat() * .7f,
        oscAttack = if (r.nextFloat() < .8f) 0f else r.nextFloat() * .2f,
        oscDecay = .3f + r.nextFloat() * .5f,
        filterMode = r.nextInt(3),
        filterFreq = .3f + r.nextFloat() * .65f,
        filterQ = r.nextFloat() * .7f,
        noiseEnv = r.nextInt(3),
        noiseAttack = if (r.nextFloat() < .8f) 0f else r.nextFloat() * .2f,
        noiseDecay = .3f + r.nextFloat() * .45f,
        mix = r.nextFloat(),
        eqFreq = r.nextFloat(),
        eqGain = .3f + r.nextFloat() * .4f,
        distort = r.nextFloat() * .5f,
        level = .8f,
    )

    /** Base sound per instrument for a locked Random; Other picks one of these. */
    private val CRASH = SynthPatch("Crash", wave = 2, oscFreq = .8f, modMode = 1, modAmount = .52f, modRate = .75f, oscDecay = .6f,
        filterMode = 2, filterFreq = .8f, filterQ = .2f, noiseDecay = .85f, mix = .92f, eqFreq = .85f, eqGain = .6f, distort = .1f)
    private fun base(t: DrumType, r: Random): SynthPatch = when (t) {
        DrumType.KICK -> if (r.nextFloat() < .7f) PRESETS[0] else PRESETS[8]
        DrumType.SNARE -> PRESETS[1]
        DrumType.HIHAT -> if (r.nextFloat() < .6f) PRESETS[2] else PRESETS[3]
        DrumType.TOM -> PRESETS[4]
        DrumType.CRASH -> CRASH
        else -> listOf(PRESETS[5], PRESETS[6], PRESETS[7])[r.nextInt(3)]
    }

    /**
     * A random sound like the instrument [type]: its base sound with every control moved a
     * little, so a Kick stays a kick and a Hat stays a hat. Choices (wave, filter type) stay.
     */
    fun random(type: DrumType, r: Random = Random(System.nanoTime())): SynthPatch {
        val b = base(type, r)
        fun j(v: Float, a: Float) = (v + (r.nextFloat() * 2f - 1f) * a).coerceIn(0f, 1f)
        return b.copy(
            name = "Random",
            oscFreq = j(b.oscFreq, .06f),
            modAmount = j(b.modAmount, .06f),
            modRate = j(b.modRate, .12f),
            oscDecay = j(b.oscDecay, .06f),
            filterFreq = j(b.filterFreq, .07f),
            filterQ = j(b.filterQ, .15f),
            noiseDecay = j(b.noiseDecay, .06f),
            mix = j(b.mix, .1f),
            eqFreq = j(b.eqFreq, .15f),
            eqGain = j(b.eqGain, .12f),
            distort = j(b.distort, .12f),
        )
    }

    /** Envelope 0..1 at [t] s: rise over [a] s, then fall over [d] s (mode 0 exp, 1 linear, 2 clap). */
    private fun envelope(t: Float, a: Float, d: Float, mode: Int): Float {
        if (t < a) return t / a
        val u = t - a
        if (u >= d) return 0f
        return when (mode) {
            1 -> 1f - u / d
            2 -> {
                // Three quick bursts 10 ms apart, then the tail.
                if (u < .03f) exp(-(u % .01f) * 350f) else exp(-(u - .03f) / (d / 5f))
            }
            else -> exp(-u / (d / 5f))
        }
    }

    /** Biquad (RBJ cookbook) as coefficients. */
    private class Biquad(val b0: Float, val b1: Float, val b2: Float, val a1: Float, val a2: Float) {
        private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f
        fun run(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
        companion object {
            fun make(mode: String, hz: Float, q: Float, gainDb: Float = 0f): Biquad {
                val w = 2 * PI * min(hz, RATE * .45f) / RATE
                val alpha = sin(w) / (2 * q)
                val c = cos(w)
                val a = 10.0.pow(gainDb / 40.0)
                val (b, aa) = when (mode) {
                    "lp" -> doubleArrayOf((1 - c) / 2, 1 - c, (1 - c) / 2) to doubleArrayOf(1 + alpha, -2 * c, 1 - alpha)
                    "hp" -> doubleArrayOf((1 + c) / 2, -(1 + c), (1 + c) / 2) to doubleArrayOf(1 + alpha, -2 * c, 1 - alpha)
                    "bp" -> doubleArrayOf(alpha, 0.0, -alpha) to doubleArrayOf(1 + alpha, -2 * c, 1 - alpha)
                    else -> doubleArrayOf(1 + alpha * a, -2 * c, 1 - alpha * a) to doubleArrayOf(1 + alpha / a, -2 * c, 1 - alpha / a)  // peak
                }
                return Biquad((b[0] / aa[0]).toFloat(), (b[1] / aa[0]).toFloat(), (b[2] / aa[0]).toFloat(),
                    (aa[1] / aa[0]).toFloat(), (aa[2] / aa[0]).toFloat())
            }
        }
    }

    fun render(p: SynthPatch, seed: Int = 1): FloatArray {
        val r = Random(seed)
        val oa = SynthPatch.attackSeconds(p.oscAttack)
        val od = SynthPatch.decaySeconds(p.oscDecay)
        val na = SynthPatch.attackSeconds(p.noiseAttack)
        val nd = SynthPatch.decaySeconds(p.noiseDecay)
        val toneOn = p.mix < .999f
        val noiseOn = p.mix > .001f
        val seconds = min(5f, max(if (toneOn) oa + od else 0f, if (noiseOn) na + nd else 0f) + .01f)
        val n = max(1, (seconds * RATE).toInt())
        val out = FloatArray(n)
        val filter = Biquad.make(listOf("lp", "bp", "hp")[p.filterMode.coerceIn(0, 2)], p.filterHz, p.q)
        val eq = Biquad.make("peak", p.eqHz, 1f, p.eqDb)
        var phase = 0.0
        var modNoise = 0f
        var modTarget = 0f
        val modStep = max(1, (RATE / max(.1f, p.modHz)).toInt())
        val toneGain = sqrt(1f - p.mix)
        val noiseGain = sqrt(p.mix)
        for (i in 0 until n) {
            val t = i.toFloat() / RATE
            var s = 0f
            if (toneOn) {
                val m = when (p.modMode) {
                    1 -> sin(2 * PI * p.modHz * t).toFloat()
                    2 -> {
                        if (i % modStep == 0) modTarget = r.nextFloat() * 2 - 1
                        modNoise += (modTarget - modNoise) * .01f
                        modNoise
                    }
                    else -> exp(-t / p.modSeconds)
                }
                val hz = p.oscHz * 2f.pow(p.semitones * m / 12f)
                phase += min(hz.toDouble(), RATE * .45) / RATE
                phase -= kotlin.math.floor(phase)
                val v = when (p.wave) {
                    1 -> (4 * abs(phase - .5) - 1).toFloat()
                    2 -> (2 * phase - 1).toFloat()
                    else -> sin(2 * PI * phase).toFloat()
                }
                s += v * envelope(t, oa, od, 0) * toneGain
            }
            if (noiseOn) {
                s += filter.run(r.nextFloat() * 2 - 1) * envelope(t, na, nd, p.noiseEnv) * noiseGain
            }
            out[i] = eq.run(s)
        }
        // Distortion (soft clip, louder as it goes up), then level.
        val drive = 1f + 24f * p.distort
        val norm = tanh(drive)
        val lvl = p.level * p.level * 1.2f
        for (i in out.indices) {
            val d = if (p.distort > .001f) tanh(out[i] * drive) / norm else out[i]
            out[i] = (d * lvl).coerceIn(-1f, 1f)
        }
        // A short fade at the end so it never clicks.
        val fade = min(n, RATE / 200)
        for (k in 0 until fade) out[n - 1 - k] *= k.toFloat() / fade
        return out
    }
}

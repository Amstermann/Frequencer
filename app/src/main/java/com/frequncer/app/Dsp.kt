package com.frequncer.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Edit page settings. Sliders are 0..1; [gain], [tune], [stretch] and [filter] are "off" at 0.5,
 * [drive] and [start] at 0.
 */
data class EditParams(
    val gain: Float = .5f,
    val tune: Float = .5f,
    val drive: Float = 0f,
    val stretch: Float = .5f,
    val start: Float = 0f,
    val filter: Float = .5f,
    val reverse: Boolean = false,
    val normalize: Boolean = false,
    // ADSR envelope; off at attack 0, decay 0, sustain 1, release 0.
    val attack: Float = 0f,
    val decay: Float = 0f,
    val sustain: Float = 1f,
    val release: Float = 0f,
) {
    val gainDb: Float get() = (gain - .5f) * 48f                 // -24..+24 dB
    val semitones: Int get() = ((tune - .5f) * 24f).toInt()     // -12..+12
    val stretchFactor: Float get() = 2f.pow((stretch - .5f) * 2f)  // 0.5x..2x as long
    val startFraction: Float get() = start * .5f                 // cut up to half off the start
    /** Low-pass cutoff (negative side) or high-pass cutoff (positive), null = off. */
    val filterHz: Float? get() = when {
        filter < .48f -> -(20000f * 2f.pow(-(.5f - filter) / .5f * 7f))
        filter > .52f -> 20f * 2f.pow((filter - .5f) / .5f * 8f)
        else -> null
    }
    val isNeutral: Boolean get() = this == EditParams()
    val attackMs: Float get() = attack * attack * 1000f     // 0..1 s
    val decayMs: Float get() = decay * decay * 1000f        // 0..1 s
    val releaseMs: Float get() = release * release * 2000f  // 0..2 s
    val hasEnvelope: Boolean get() = attack > 0f || decay > 0f || sustain < 1f || release > 0f
    fun envLabel(i: Int): String = when (i) {
        0 -> "%.0f ms".format(attackMs)
        1 -> "%.0f ms".format(decayMs)
        2 -> "${(sustain * 100).toInt()}%"
        else -> "%.0f ms".format(releaseMs)
    }

    fun label(i: Int): String = when (i) {
        0 -> "%+.1f dB".format(gainDb)
        1 -> "%+d st".format(semitones)
        2 -> "${(drive * 100).toInt()}%"
        3 -> "x%.2f".format(stretchFactor)
        4 -> "${(startFraction * 100).toInt()}% cut"
        else -> filterHz?.let { if (it < 0) "Low-pass %.0f Hz".format(-it) else "High-pass %.0f Hz".format(it) } ?: "Off"
    }
}

object Dsp {
    /** The edited sound: start, reverse, tune, stretch, filter, drive, gain, normalize. */
    fun edit(src: FloatArray, rate: Int, p: EditParams): FloatArray {
        var x = src.copyOfRange((src.size * p.startFraction).toInt().coerceIn(0, src.size), src.size)
        if (p.reverse) x.reverse()
        if (p.semitones != 0) x = resample(x, 2f.pow(p.semitones / 12f))
        if (abs(p.stretchFactor - 1f) > .01f) x = stretch(x, p.stretchFactor, rate)
        p.filterHz?.let { hz -> x = if (hz < 0) biquad(x, rate, -hz, lowPass = true) else biquad(x, rate, hz, lowPass = false) }
        if (p.hasEnvelope) envelope(x, rate, p)
        if (p.drive > 0f) x = drive(x, p.drive)
        if (p.gainDb != 0f) {
            val g = 10f.pow(p.gainDb / 20f)
            for (i in x.indices) x[i] *= g
        }
        if (p.normalize) normalize(x)
        for (i in x.indices) x[i] = x[i].coerceIn(-1f, 1f)
        return x
    }

    /**
     * ADSR on a one-shot sound, in place: rises over the attack, falls to the sustain level
     * over the decay, holds, and fades to silence over the last release time of the sound.
     */
    fun envelope(x: FloatArray, rate: Int, p: EditParams) {
        val n = x.size
        val a = (p.attackMs / 1000f * rate).toInt()
        val d = (p.decayMs / 1000f * rate).toInt()
        val r = (p.releaseMs / 1000f * rate).toInt().coerceAtMost(n)
        val s = p.sustain.coerceIn(0f, 1f)
        for (i in 0 until n) {
            var g = when {
                i < a -> i.toFloat() / a
                i < a + d -> 1f - (1f - s) * (i - a).toFloat() / d
                else -> s
            }
            if (r > 0 && i >= n - r) g *= (n - i).toFloat() / r
            x[i] *= g
        }
    }

    /** Plays [x] [ratio] times faster (higher and shorter), linear interpolation. */
    fun resample(x: FloatArray, ratio: Float): FloatArray {
        if (x.isEmpty()) return x
        val n = max(1, (x.size / ratio).toInt())
        return FloatArray(n) { i ->
            val pos = i * ratio
            val a = pos.toInt().coerceAtMost(x.size - 1)
            val b = (a + 1).coerceAtMost(x.size - 1)
            val t = pos - a
            x[a] * (1 - t) + x[b] * t
        }
    }

    /**
     * Makes [x] [factor] times as long at the same pitch: WSOLA, overlap-add of 40 ms Hann
     * windows, each shifted a little to line up with the waveform of the one before it.
     */
    fun stretch(x: FloatArray, factor: Float, rate: Int): FloatArray {
        val win = (rate * 0.04f).toInt().coerceAtLeast(64)
        val hopOut = win / 4
        val hopIn = hopOut / factor
        val n = (x.size * factor).toInt()
        if (x.size < win || n < win) return resample(x, 1f / factor)
        val tol = win / 4
        val xp = x.copyOf(x.size + 2 * win + 2 * tol)   // silence after the end
        val out = FloatArray(n + win)
        val norm = FloatArray(n + win)
        val w = FloatArray(win) { (0.5 - 0.5 * cos(2 * PI * it / win)).toFloat() }
        val corrLen = win / 2
        var o = 0
        var k = 0
        var prev = 0
        while (o < n) {
            val nominal = (k * hopIn).toInt()
            var chosen = nominal
            if (k > 0) {
                val natural = prev + hopOut
                var best = Double.NEGATIVE_INFINITY
                var d = -tol
                while (d <= tol) {
                    val c = nominal + d
                    if (c >= 0 && c + win <= xp.size && natural + corrLen <= xp.size) {
                        var sum = 0.0
                        var j = 0
                        while (j < corrLen) {
                            sum += xp[c + j] * xp[natural + j]
                            j += 2
                        }
                        if (sum > best) { best = sum; chosen = c }
                    }
                    d += 2
                }
            }
            chosen = chosen.coerceIn(0, xp.size - win)
            for (j in 0 until win) {
                out[o + j] += xp[chosen + j] * w[j]
                norm[o + j] += w[j]
            }
            prev = chosen
            o += hopOut
            k++
        }
        for (i in out.indices) if (norm[i] > 1e-3f) out[i] /= norm[i]
        return out.copyOf(n)
    }

    /** 12 dB/octave low- or high-pass (RBJ biquad, Q 0.707). */
    fun biquad(x: FloatArray, rate: Int, hz: Float, lowPass: Boolean): FloatArray {
        val f = hz.coerceIn(20f, rate * 0.45f)
        val w0 = 2 * PI * f / rate
        val alpha = sin(w0) / (2 * 0.7071)
        val c = cos(w0)
        val b0: Double; val b1: Double; val b2: Double
        if (lowPass) { b0 = (1 - c) / 2; b1 = 1 - c; b2 = (1 - c) / 2 } else { b0 = (1 + c) / 2; b1 = -(1 + c); b2 = (1 + c) / 2 }
        val a0 = 1 + alpha; val a1 = -2 * c; val a2 = 1 - alpha
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        return FloatArray(x.size) { i ->
            val x0 = x[i].toDouble()
            val y0 = (b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2) / a0
            x2 = x1; x1 = x0; y2 = y1; y1 = y0
            y0.toFloat()
        }
    }

    /** Soft saturation; [amount] 0..1. */
    fun drive(x: FloatArray, amount: Float): FloatArray {
        val g = 1f + amount * 20f
        val norm = tanh(g)
        return FloatArray(x.size) { tanh(x[it] * g) / norm }
    }

    /** Scales [x] in place so its loudest sample is at -0.3 dB. */
    fun normalize(x: FloatArray) {
        var peak = 0f
        for (v in x) peak = max(peak, abs(v))
        if (peak < 1e-6f) return
        val g = 0.966f / peak
        for (i in x.indices) x[i] *= g
    }
}

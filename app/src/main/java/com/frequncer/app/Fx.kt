package com.frequncer.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** One effect in the chain (or on a pad axis) with its amount, 0..1. */
data class FxSlot(val name: String, val amount: Float = .5f)

/**
 * The 18 effects and noise reduction, rendered onto a whole sound. Each effect has one
 * "amount" (0..1); 0 leaves the sound as it is. [bpm] times the tempo-based ones.
 */
object Fx {
    fun chain(x: FloatArray, rate: Int, bpm: Float, noise: Float, slots: List<FxSlot>): FloatArray {
        var y = if (noise > 0f) denoise(x, noise) else x
        for (s in slots) if (s.amount > 0f) y = apply(s.name, y, rate, s.amount, bpm)
        for (i in y.indices) y[i] = y[i].coerceIn(-1f, 1f)
        return y
    }

    fun apply(name: String, x: FloatArray, rate: Int, a: Float, bpm: Float): FloatArray {
        val beat = (60f / bpm.coerceIn(40f, 240f) * rate).toInt().coerceAtLeast(1)
        return when (name) {
            "Delay" -> delay(x, (rate * .3f).toInt(), .3f + .5f * a, a)
            "Tempo delay" -> delay(x, beat * 3 / 4, .45f, a)
            "Reverb" -> reverb(x, rate, a)
            "Timbre" -> timbre(x, rate, a)
            "Crush" -> crush(x, a)
            "Pitch" -> pitch(x, rate, a)
            "Comb filter" -> comb(x, rate, a)
            "Ring mod" -> ringMod(x, rate, a)
            "Stutter" -> stutter(x, beat, a)
            "Gate" -> gate(x, beat, a)
            "Filter" -> Dsp.biquad(x, rate, 20000f * 2f.pow(-a * 7f), lowPass = true)
            "Cutter" -> cutter(x, beat, a)
            "Reverse" -> reverseChunks(x, beat, a)
            "Doubler" -> doubler(x, rate, a)
            "Talkbox" -> talkbox(x, rate, beat, a)
            "Vibroflanger" -> flanger(x, rate, a)
            "Compressor" -> compressor(x, rate, a)
            "Distortion" -> distortion(x, rate, a)
            else -> x
        }
    }

    private fun mix(dry: FloatArray, wet: FloatArray, a: Float) = FloatArray(dry.size) { dry[it] * (1 - a) + wet[it] * a }

    fun delay(x: FloatArray, d: Int, feedback: Float, wet: Float): FloatArray {
        val n = x.size
        val buf = FloatArray(n)
        for (i in 0 until n) buf[i] = x[i] + if (i >= d) buf[i - d] * feedback else 0f
        return FloatArray(n) { x[it] + wet * (if (it >= d) buf[it - d] else 0f) }
    }

    /** Freeverb-style: 4 damped combs in parallel, 2 all-passes in series. */
    fun reverb(x: FloatArray, rate: Int, a: Float): FloatArray {
        val k = rate / 44100f
        val combs = intArrayOf(1116, 1188, 1277, 1356).map { (it * k).toInt() }
        val room = .72f + .25f * a
        val wet = FloatArray(x.size)
        for (d in combs) {
            val buf = FloatArray(d)
            var idx = 0
            var lp = 0f
            for (i in x.indices) {
                val out = buf[idx]
                lp = out * .7f + lp * .3f
                buf[idx] = x[i] * .25f + lp * room
                wet[i] += out
                idx = (idx + 1) % d
            }
        }
        var y = wet
        for (d in intArrayOf(556, 441).map { (it * k).toInt() }) {
            val buf = FloatArray(d)
            var idx = 0
            val out = FloatArray(y.size)
            for (i in y.indices) {
                val b = buf[idx]
                out[i] = -y[i] + b
                buf[idx] = y[i] + b * .5f
                idx = (idx + 1) % d
            }
            y = out
        }
        return mix(x, y, a * .8f).also { for (i in it.indices) it[i] += x[i] * a * .2f }
    }

    /** Tilt: below 0.5 darker, above brighter. */
    fun timbre(x: FloatArray, rate: Int, a: Float): FloatArray {
        val low = Dsp.biquad(x, rate, 800f, lowPass = true)
        val lowGain = 2f * (1f - a)
        val highGain = 2f * a
        return FloatArray(x.size) { low[it] * lowGain + (x[it] - low[it]) * highGain }
    }

    fun crush(x: FloatArray, a: Float): FloatArray {
        val levels = 2f.pow(16f - 13f * a)
        val hold = 1 + (a * 15).toInt()
        val y = FloatArray(x.size)
        var v = 0f
        for (i in x.indices) {
            if (i % hold == 0) v = (x[i] * levels).toInt() / levels
            y[i] = v
        }
        return y
    }

    /** Shifts the pitch -12..+12 semitones (0.5 = none) and keeps the length. */
    fun pitch(x: FloatArray, rate: Int, a: Float): FloatArray {
        val st = ((a - .5f) * 24f).toInt()
        if (st == 0 || x.isEmpty()) return x
        val ratio = 2f.pow(st / 12f)
        val y = Dsp.stretch(Dsp.resample(x, ratio), ratio, rate)
        return FloatArray(x.size) { if (it < y.size) y[it] else 0f }
    }

    fun comb(x: FloatArray, rate: Int, a: Float): FloatArray {
        val d = (rate * (.001f + .009f * (1f - a))).toInt().coerceAtLeast(1)
        val fb = .5f + .4f * a
        val y = FloatArray(x.size)
        for (i in x.indices) y[i] = x[i] + if (i >= d) y[i - d] * fb else 0f
        return mix(x, FloatArray(y.size) { y[it] * (1 - fb) }, .5f + .5f * a)
    }

    fun ringMod(x: FloatArray, rate: Int, a: Float): FloatArray {
        val hz = 30f * 2f.pow(a * 5f)
        return mix(x, FloatArray(x.size) { (x[it] * sin(2 * PI * hz * it / rate)).toFloat() }, .4f + .6f * a)
    }

    /** In each beat, the first 1/16 repeats for [a] of the beat. */
    fun stutter(x: FloatArray, beat: Int, a: Float): FloatArray {
        val slice = (beat / 4).coerceAtLeast(1)
        val y = x.copyOf()
        var b = 0
        while (b < x.size) {
            val rep = (beat * a).toInt()
            for (i in 0 until rep) if (b + i < y.size) y[b + i] = x[min(x.size - 1, b + i % slice)]
            b += beat
        }
        return y
    }

    /** Trance gate on 1/16 notes: the higher, the shorter each opening. */
    fun gate(x: FloatArray, beat: Int, a: Float): FloatArray {
        val step = (beat / 4).coerceAtLeast(1)
        val open = (step * (1f - .85f * a)).toInt().coerceAtLeast(1)
        val ramp = min(64, open / 4).coerceAtLeast(1)
        return FloatArray(x.size) {
            val p = it % step
            val g = when {
                p < ramp -> p / ramp.toFloat()
                p < open -> 1f
                p < open + ramp -> 1f - (p - open) / ramp.toFloat()
                else -> 0f
            }
            x[it] * g
        }
    }

    /** Cuts 1/8 notes and plays some of them out of order or silent (same result every time). */
    fun cutter(x: FloatArray, beat: Int, a: Float): FloatArray {
        val slice = (beat / 2).coerceAtLeast(1)
        val count = (x.size + slice - 1) / slice
        val rnd = Random(7)
        val y = FloatArray(x.size)
        for (k in 0 until count) {
            val r = rnd.nextFloat()
            val src = when {
                r < a * .35f -> -1                                   // silent
                r < a * .9f -> rnd.nextInt(count)                     // another slice
                else -> k
            }
            if (src < 0) continue
            for (i in 0 until slice) {
                val o = k * slice + i
                val s = src * slice + i
                if (o < y.size && s < x.size) y[o] = x[s]
            }
        }
        return y
    }

    /** Plays the sound in reversed chunks, from 1/16 note (low) to a bar (high). */
    fun reverseChunks(x: FloatArray, beat: Int, a: Float): FloatArray {
        val chunk = (beat / 4f * 2f.pow(a * 4f)).toInt().coerceAtLeast(16)
        val y = FloatArray(x.size)
        var s = 0
        while (s < x.size) {
            val e = min(x.size, s + chunk)
            for (i in s until e) y[i] = x[e - 1 - (i - s)]
            s = e
        }
        return y
    }

    /** Reads [x] at a varying delay (in samples) with linear interpolation. */
    private inline fun modDelay(x: FloatArray, i: Int, d: Float): Float {
        val pos = i - d
        if (pos < 0) return 0f
        val a = pos.toInt()
        val t = pos - a
        return x[a] * (1 - t) + (if (a + 1 < x.size) x[a + 1] else 0f) * t
    }

    fun doubler(x: FloatArray, rate: Int, a: Float): FloatArray {
        val d1 = rate * .015f
        val d2 = rate * .023f
        val depth = rate * .002f
        return FloatArray(x.size) {
            val t = it.toFloat() / rate
            val l = modDelay(x, it, d1 + depth * sin(2 * PI * .8 * t).toFloat())
            val r = modDelay(x, it, d2 + depth * sin(2 * PI * 1.1 * t + 1).toFloat())
            x[it] * (1 - .4f * a) + (l + r) * .5f * a
        }
    }

    /** Vowel filter: two resonant band-passes moving through a-e-i-o-u once a beat. */
    fun talkbox(x: FloatArray, rate: Int, beat: Int, a: Float): FloatArray {
        val f1 = floatArrayOf(730f, 530f, 270f, 570f, 300f)
        val f2 = floatArrayOf(1090f, 1840f, 2290f, 840f, 870f)
        val y = FloatArray(x.size)
        // Two state-variable band-passes, tuned every 64 samples.
        var l1 = 0f; var b1 = 0f; var l2 = 0f; var b2 = 0f
        var c1 = 0f; var c2 = 0f
        val q = .12f
        for (i in x.indices) {
            if (i % 64 == 0) {
                val pos = (i.toFloat() / beat) % 5f
                val v = pos.toInt()
                val t = pos - v
                val w = (v + 1) % 5
                c1 = (2 * sin(PI * (f1[v] * (1 - t) + f1[w] * t) / rate)).toFloat()
                c2 = (2 * sin(PI * (f2[v] * (1 - t) + f2[w] * t) / rate)).toFloat()
            }
            val h1 = x[i] - l1 - q * b1; b1 += c1 * h1; l1 += c1 * b1
            val h2 = x[i] - l2 - q * b2; b2 += c2 * h2; l2 += c2 * b2
            y[i] = (b1 + b2 * .7f) * .5f
        }
        return mix(x, y, a)
    }

    /** Flanger with vibrato: a short swept delay fed back, mixed with the sound. */
    fun flanger(x: FloatArray, rate: Int, a: Float): FloatArray {
        val y = FloatArray(x.size)
        val base = rate * .003f
        val depth = rate * .0025f * (.3f + a)
        for (i in x.indices) {
            val d = base + depth * sin(2 * PI * .35 * i / rate).toFloat()
            val pos = i - d
            val fbk = if (pos >= 0) {
                val p = pos.toInt(); val t = pos - p
                y[p] * (1 - t) + (if (p + 1 < i) y[p + 1] else 0f) * t
            } else 0f
            y[i] = x[i] + fbk * .6f * a
        }
        val wet = FloatArray(x.size) { modDelay(y, it, base + depth * sin(2 * PI * .35 * it / rate).toFloat()) }
        return FloatArray(x.size) { (x[it] + wet[it] * a) / (1 + a * .6f) }
    }

    fun compressor(x: FloatArray, rate: Int, a: Float): FloatArray {
        val thresholdDb = -6f - 30f * a
        val ratio = 2f + 8f * a
        val att = exp(-1.0 / (rate * .005)).toFloat()
        val rel = exp(-1.0 / (rate * .08)).toFloat()
        var env = 0f
        val makeup = 10f.pow(-thresholdDb * (1 - 1 / ratio) / 20f * .6f)
        return FloatArray(x.size) {
            val v = abs(x[it])
            env = if (v > env) att * env + (1 - att) * v else rel * env + (1 - rel) * v
            val db = 20f * ln(max(env, 1e-6f)) / ln(10f)
            val over = db - thresholdDb
            val gainDb = if (over > 0) -over * (1 - 1 / ratio) else 0f
            x[it] * 10f.pow(gainDb / 20f) * makeup
        }
    }

    fun distortion(x: FloatArray, rate: Int, a: Float): FloatArray {
        val g = 1f + 30f * a
        val clipped = FloatArray(x.size) { (x[it] * g).coerceIn(-.6f, .6f) / .6f * .8f }
        return Dsp.biquad(clipped, rate, 6000f, lowPass = true)
    }

    // ---- noise reduction ----

    /** In-place radix-2 FFT of [re], [im] (size a power of 2). */
    private fun fft(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * (if (inverse) 1 else -1)
            val wr = kotlin.math.cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k + len / 2] = re[i + k] - ar; im[i + k + len / 2] = im[i + k] - ai
                    re[i + k] += ar; im[i + k] += ai
                    val ncr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }

    /**
     * Spectral noise reduction: learns the noise in each frequency band from the quietest
     * moments, then turns each band down where it is not much louder than that noise.
     * [amount] 0..1 (more removes more, with more risk of a watery sound).
     */
    fun denoise(x: FloatArray, amount: Float): FloatArray {
        val n = 1024
        val hop = n / 4
        if (x.size < n * 2) return x
        val win = FloatArray(n) { (0.5 - 0.5 * kotlin.math.cos(2 * PI * it / n)).toFloat() }
        val frames = (x.size - n) / hop + 1
        val bins = n / 2 + 1
        val mags = Array(frames) { FloatArray(bins) }
        val re = FloatArray(n); val im = FloatArray(n)
        val energy = FloatArray(frames)
        for (f in 0 until frames) {
            for (i in 0 until n) { re[i] = x[f * hop + i] * win[i]; im[i] = 0f }
            fft(re, im, false)
            for (b in 0 until bins) {
                val m = sqrt(re[b] * re[b] + im[b] * im[b])
                mags[f][b] = m
                energy[f] += m
            }
        }
        // Noise profile: average of the quietest 10% of frames.
        val quiet = (0 until frames).sortedBy { energy[it] }.take(max(1, frames / 10))
        val noise = FloatArray(bins)
        for (f in quiet) for (b in 0 until bins) noise[b] += mags[f][b] / quiet.size
        val over = 1f + 3f * amount
        val floor = 1f - .9f * amount
        val out = FloatArray(x.size)
        val norm = FloatArray(x.size)
        var prevGain = FloatArray(bins) { 1f }
        for (f in 0 until frames) {
            for (i in 0 until n) { re[i] = x[f * hop + i] * win[i]; im[i] = 0f }
            fft(re, im, false)
            val gains = FloatArray(bins) { b ->
                val m = mags[f][b]
                val g = if (m <= 1e-9f) floor else max(floor, (m - noise[b] * over) / m)
                .5f * g + .5f * prevGain[b]   // smooth over time against "musical noise"
            }
            prevGain = gains
            for (b in 0 until bins) {
                re[b] *= gains[b]; im[b] *= gains[b]
                if (b in 1 until n / 2) { re[n - b] = re[b]; im[n - b] = -im[b] }
            }
            fft(re, im, true)
            for (i in 0 until n) {
                out[f * hop + i] += re[i] * win[i]
                norm[f * hop + i] += win[i] * win[i]
            }
        }
        for (i in out.indices) out[i] = if (norm[i] > 1e-3f) out[i] / norm[i] else x[i]
        return out
    }
}

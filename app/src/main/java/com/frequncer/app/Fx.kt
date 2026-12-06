package com.frequncer.app

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** One effect in the chain (or on a pad axis) with its amount, 0..1. */
data class FxSlot(val name: String, val amount: Float = .5f)

/**
 * The 18 effects (run by the audio engine, MasterFx.h, the same code as the live effects)
 * and noise reduction, rendered onto a whole sound. Each effect has one "amount" (0..1);
 * 0 leaves the sound as it is. [bpm] times the tempo-based ones.
 */
object Fx {
    fun chain(x: FloatArray, rate: Int, bpm: Float, noise: Float, slots: List<FxSlot>, loop: Boolean = false): FloatArray {
        val y = if (noise > 0f) denoise(x, noise) else x
        val on = slots.filter { it.amount > 0f && EFFECTS.indexOf(it.name) >= 0 }
        if (on.isEmpty()) return y
        return NativeAudio.fxRender(y, rate, bpm, IntArray(on.size) { EFFECTS.indexOf(on[it].name) },
            FloatArray(on.size) { on[it].amount }, loop)
    }

    fun apply(name: String, x: FloatArray, rate: Int, a: Float, bpm: Float = 120f): FloatArray =
        chain(x, rate, bpm, 0f, listOf(FxSlot(name, a)))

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

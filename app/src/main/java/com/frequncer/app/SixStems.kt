package com.frequncer.app

/**
 * Splits separated stems into the app's 6 categories (Kick, Snare, Hat, Tom, Crash, Other).
 * Each drum hit found in the drums stem goes to its category's stem, filtered to that drum's
 * band and faded in and out at the edges of the hit. Everything else (the other stems, and
 * whatever of the drums is left) is Other, so the six together add up to the separation.
 */
object SixStems {
    /** A hit in the drums stem, in samples. */
    class Hit(val start: Int, val end: Int, val type: DrumType)

    /** Band of each drum: (high-pass Hz or null, low-pass Hz or null). */
    private fun band(t: DrumType): Pair<Float?, Float?> = when (t) {
        DrumType.KICK -> null to 160f
        DrumType.SNARE -> 140f to 9000f
        DrumType.HIHAT -> 6000f to null
        DrumType.CRASH -> 3500f to null
        DrumType.TOM -> 60f to 600f
        DrumType.OTHER -> null to null
    }

    /**
     * [drums] is the drums stem, [rest] the other stems (same rate); returns the 6 stems in
     * [DrumType.SHOWN] order, each as long as the shortest input.
     */
    fun split(drums: FloatArray, rest: List<FloatArray>, rate: Int, hits: List<Hit>): List<FloatArray> {
        val n = (rest.map { it.size } + drums.size).min()
        val fadeIn = (rate * .002f).toInt().coerceAtLeast(1)
        val fadeOut = (rate * .010f).toInt().coerceAtLeast(1)
        val byType = HashMap<DrumType, FloatArray>()
        for (t in DrumType.entries) {
            if (t == DrumType.OTHER) continue
            val mine = hits.filter { it.type == t }
            val out = FloatArray(n)
            if (mine.isNotEmpty()) {
                val gate = FloatArray(n)
                for (h in mine) {
                    val a = h.start.coerceIn(0, n)
                    val b = h.end.coerceIn(a, n)
                    for (i in a until b) {
                        val g = minOf(1f, (i - a + 1).toFloat() / fadeIn, (b - i).toFloat() / fadeOut)
                        if (g > gate[i]) gate[i] = g
                    }
                }
                val (hp, lp) = band(t)
                var x = drums.copyOf(n)
                if (hp != null) x = Dsp.biquad(x, rate, hp, lowPass = false)
                if (lp != null) x = Dsp.biquad(x, rate, lp, lowPass = true)
                for (i in 0 until n) out[i] = x[i] * gate[i]
            }
            byType[t] = out
        }
        val other = FloatArray(n) { drums[it] }
        for (s in byType.values) for (i in 0 until n) other[i] -= s[i]
        for (r in rest) for (i in 0 until n) other[i] += r[i]
        byType[DrumType.OTHER] = other
        return DrumType.SHOWN.map { byType.getValue(it) }
    }

    /** The hits of [chops] (from Analyse on the drums stem of [size] samples). */
    fun hitsOf(chops: List<Chop>, size: Int): List<Hit> =
        chops.map { Hit((it.start * size).toInt(), (it.end * size).toInt(), it.category) }
}

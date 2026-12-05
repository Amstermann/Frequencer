package com.frequncer.app

/** Thin Kotlin wrapper around the C++ audio engine (libfrequncer.so). */
object NativeAudio {
    init {
        System.loadLibrary("frequncer")
    }

    external fun start(): Boolean
    external fun stop()
    external fun setToneOn(on: Boolean)
    external fun setFrequency(hz: Float)

    /** Mono samples in -1..1 at [sampleRate]; the engine converts to its own rate. */
    external fun loadSample(samples: FloatArray, sampleRate: Int)
    external fun playSample()
    external fun stopSample()
    external fun isSamplePlaying(): Boolean

    /** Start and end locators as fractions (0..1) of the loaded sample. */
    external fun setSampleRange(start: Float, end: Float)

    /** Play position as a fraction of the sample, or -1 when not playing. */
    external fun samplePosition(): Float

    /**
     * Finds and sorts the sounds between [startFrac] and [endFrac] (fractions of [samples]).
     * [sensitivity] 0..1 is the chop amount. Returns 4 floats per chop:
     * start fraction, end fraction, [SoundType] ordinal, pitch Hz (0 = unpitched).
     */
    /** Splits a mono sound into [drums, bass, other]. Slow: call off the main thread. */
    external fun separateStems(samples: FloatArray, sampleRate: Int): Array<FloatArray>

    /** Progress (0..1) of the running separateStems call. */
    external fun stemProgress(): Float

    external fun analyze(samples: FloatArray, sampleRate: Int, sensitivity: Float, startFrac: Float, endFrac: Float): FloatArray
}

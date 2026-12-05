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

    /** Where Play starts (fraction), e.g. a tap on the waveform; -1 = start locator. */
    external fun setSampleCue(frac: Float)

    /** One-shot pads (0..4 = kick, snare, hi-hat, crash, tom) that play over everything. */
    external fun loadPad(pad: Int, samples: FloatArray, sampleRate: Int)
    external fun triggerPad(pad: Int)

    /**
     * Rebuilds each drum of a drum track from all its hits. Slow: call off the main thread.
     * Returns 6 arrays: kick, snare, hi-hat, crash, tom (empty = not found), then 10 hit counts:
     * 5 used (combined into each sound), then 5 found (hits that sounded like that drum).
     */
    external fun buildDrumKit(samples: FloatArray, sampleRate: Int, sensitivity: Float): Array<FloatArray>

    /** Splits a mono sound into [drums, bass, other]. Slow: call off the main thread. */
    external fun separateStems(samples: FloatArray, sampleRate: Int): Array<FloatArray>

    /** Progress (0..1) of the running separateStems call. */
    external fun stemProgress(): Float

    /**
     * Finds and sorts the sounds between [startFrac] and [endFrac] (fractions of [samples]).
     * [sensitivity] 0..1 is the chop amount. Returns 4 floats per chop:
     * start fraction, end fraction, [SoundType] ordinal, pitch Hz (0 = unpitched).
     */
    external fun analyze(samples: FloatArray, sampleRate: Int, sensitivity: Float, startFrac: Float, endFrac: Float): FloatArray
}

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
}

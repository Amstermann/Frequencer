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
}

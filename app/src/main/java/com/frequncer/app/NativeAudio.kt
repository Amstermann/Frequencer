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

    /** Click on every beat (first beat of each 4 louder); calling it again starts a new bar. */
    external fun setMetronome(on: Boolean, bpm: Float)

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
    /** Pad balance, -1 left .. 1 right. */
    external fun setPadPan(pad: Int, pan: Float)

    // ---- Live effects on everything played (MasterFx.h); [types] index EFFECTS ----
    external fun fxSetChain(types: IntArray)
    external fun fxSetAmount(slot: Int, amount: Float)
    external fun fxSetBpm(bpm: Float)
    external fun fxSetOn(on: Boolean)
    /** Whether a source (0 drums, 1 pads, 2 sound, 3 previews) plays through the effects. */
    external fun fxSetSend(source: Int, on: Boolean)
    /** The same effects on a whole sound; [loop] wraps the tails round to the start. */
    external fun fxRender(samples: FloatArray, rate: Int, bpm: Float, types: IntArray, amounts: FloatArray, loop: Boolean): FloatArray

    /** A stereo sample (two channels of the same length) in place of the loaded one. */
    external fun loadSampleStereo(left: FloatArray, right: FloatArray, sampleRate: Int)

    /**
     * Rebuilds each drum of a drum track from all its hits. Slow: call off the main thread.
     * Returns 7 items: FloatArray sounds for kick, snare, hi-hat, crash, tom (empty = not found);
     * a FloatArray of 10 hit counts (5 used in each sound, then 5 found per drum); and an
     * IntArray of every hit in time order, 3 ints each: start, end (sample indices), drum (-1 = none).
     */
    external fun buildDrumKit(samples: FloatArray, sampleRate: Int, sensitivity: Float): Array<Any>

    /**
     * Same result as [buildDrumKit], made only from the user's categories: [marks] has 3 ints
     * per hit (start, end, drum 0..4; anything else is left out).
     */
    external fun buildDrumKitFrom(samples: FloatArray, sampleRate: Int, marks: IntArray): Array<Any>

    /** One hit cut from [samples] (sample indices) and cleaned up like a kit drum (drum -1 = unknown). */
    external fun cleanHit(samples: FloatArray, sampleRate: Int, start: Int, end: Int, drum: Int): FloatArray

    /** Drum machine: rows 0..4 = kick, snare, hi-hat, crash, tom; 16 steps of 16th notes. */
    external fun seqSetStep(row: Int, step: Int, on: Boolean)
    external fun seqSetBpm(bpm: Float)
    /** Loudness (0..1) of one row's step, set by the user (velocity lane). */
    external fun seqSetVelocity(row: Int, step: Int, v: Float)
    external fun seqPlay()
    external fun seqStop()
    /** Moves the drum beat [ms] later (negative: earlier), to line it up with other music. */
    external fun seqNudge(ms: Float)
    /** DJ-style nudge: the beat plays [f] times as fast while held (1 = normal). */
    external fun seqSetBend(f: Float)
    /** Click loudness, 0..2 (1 = normal). */
    external fun setMetronomeVolume(v: Float)
    /** Step being heard now, or -1 when stopped. */
    /**
     * Groove feel for the drum machine: [offsetsMs] = timing of each of the 16 steps (late > 0),
     * [velocities] = loudness 0..1 for 6 rows x 16 steps (0 = full).
     */
    external fun seqSetFeel(on: Boolean, offsetsMs: FloatArray, velocities: FloatArray)

    external fun seqCurrentStep(): Int
    /** Full sequencer lane: steps per quarter (1, 2, 3, 4, 6, 8), length 1..16, direction 0 forward 1 backward 2 pendulum 3 random, swing 0..1. */
    external fun seqSetLane(row: Int, perQuarter: Int, length: Int, direction: Int, swing: Float)
    /** Swing (0..1) for every lane and humanize (0..1: random timing up to 20 ms and loudness). */
    external fun seqSetGlobal(swing: Float, humanize: Float)
    /** One step: chance 0..1, roll 1..4, nudge ms (-60..60), pitch semitones (-24..24), decay 0..1. */
    external fun seqSetStepParams(row: Int, step: Int, chance: Float, roll: Int, nudgeMs: Float, semitones: Float, decay: Float)
    /** Step of this lane being heard now, or -1. */
    external fun seqLaneStep(row: Int): Int

    /** Mono 16-bit WAV file bytes. */
    external fun encodeWav(samples: FloatArray, sampleRate: Int): ByteArray

    /** MIDI file of the pattern ([rows] = one 16-bit step mask per drum), repeated [bars] times. */
    external fun drumMidi(rows: IntArray, bars: Int, bpm: Float): ByteArray

    /** The pattern played with [sounds] (each at its rate in [rates]) as a seamless loop at [outRate]. */
    external fun renderDrumLoop(sounds: Array<FloatArray>, rates: IntArray, rows: IntArray, bars: Int, bpm: Float, outRate: Int, velocities: FloatArray?): FloatArray

    /** Splits a mono sound into [drums, bass, other]. Slow: call off the main thread. */
    external fun separateStems(samples: FloatArray, sampleRate: Int): Array<FloatArray>

    /** Stops a running separateStems call; it then returns empty arrays. */
    external fun cancelStems()

    /** Progress (0..1) of the running buildDrumKit call. */
    external fun drumKitProgress(): Float

    /** Progress (0..1) of the running analyze call. */
    external fun analyzeProgress(): Float

    /** Progress (0..1) of the running separateStems call. */
    external fun stemProgress(): Float

    /**
     * Finds and sorts the sounds between [startFrac] and [endFrac] (fractions of [samples]).
     * [sensitivity] 0..1 is the chop amount. Returns 4 floats per chop:
     * start fraction, end fraction, [SoundType] ordinal, pitch Hz (0 = unpitched).
     */
    external fun analyze(samples: FloatArray, sampleRate: Int, sensitivity: Float, startFrac: Float, endFrac: Float): FloatArray

    // ---- Tempo, key, groove, song parts (MusicInfo.cpp) ----

    /** Loop playback between the locators. */
    external fun setSampleLoop(on: Boolean)

    /** [bpm (0 = none), confidence, first downbeat index, beat times in seconds...]. Slow-ish. */
    external fun detectTempo(samples: FloatArray, sampleRate: Int): FloatArray

    /** [tonic 0..11 (-1 = none), minor 0/1, confidence]. */
    external fun detectKey(samples: FloatArray, sampleRate: Int): FloatArray

    /** Progress (0..1) of the running detectGroove call. */
    external fun grooveProgress(): Float

    /**
     * The drum groove of a drum track, on the beat grid [tempo] (from detectTempo):
     * [groove MIDI bytes, quantized MIDI bytes, template FloatArray(48), pattern IntArray(6),
     * hits per drum IntArray(6)].
     */
    external fun detectGroove(samples: FloatArray, sampleRate: Int, sensitivity: Float, tempo: FloatArray): Array<Any>

    /** 4 floats per part: start s, end s, [PartLabel] ordinal, group. */
    external fun detectSongParts(samples: FloatArray, sampleRate: Int, tempo: FloatArray): FloatArray

    /** Sample index of the attack nearest to [pos] within [maxDistance] samples, else [pos]. */
    external fun nearestAttack(samples: FloatArray, sampleRate: Int, pos: Int, maxDistance: Int): Int
}

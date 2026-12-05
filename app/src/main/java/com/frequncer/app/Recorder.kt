package com.frequncer.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread

/** Records mono float audio from the mic until stop() is called (max MAX_SECONDS). */
class Recorder {
    companion object {
        const val SAMPLE_RATE = 48_000
        private const val MAX_SECONDS = 120
    }

    @Volatile private var running = false
    private var worker: Thread? = null
    private var result = FloatList()

    /** Caller must hold RECORD_AUDIO permission. Returns false if the mic can't be opened. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        val minBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT,
        )
        if (minBytes <= 0) return false
        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, minBytes * 4,
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }
        result = FloatList(SAMPLE_RATE * 10)
        running = true
        record.startRecording()
        worker = thread(name = "FrequncerRecorder") {
            val chunk = FloatArray(minBytes / 4)
            try {
                while (running && result.size < SAMPLE_RATE * MAX_SECONDS) {
                    val n = record.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
                    if (n < 0) break
                    result.add(chunk, n)
                }
            } finally {
                record.stop()
                record.release()
                running = false
            }
        }
        return true
    }

    val isRecording: Boolean get() = running

    /** Stops and returns what was recorded. */
    fun stop(): FloatArray {
        running = false
        worker?.join()
        worker = null
        return result.toArray()
    }
}

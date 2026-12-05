package com.frequncer.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import kotlin.math.min

/**
 * AI stem separation with HT-Demucs (MIT licence), run on the phone with ONNX Runtime.
 * Splits a sound into drums, bass, other and vocals. The model (166 MB) is downloaded
 * once on first use and kept in the app's private storage.
 */
object AiStems {
    // ONNX export of HT-Demucs by adowu on Hugging Face (MIT), fp16 weights version.
    private const val MODEL_URL =
        "https://huggingface.co/adowu/htdemucs-onnx/resolve/main/htdemucs_fp16weights.onnx"
    private const val MODEL_FILE = "htdemucs_fp16weights.onnx"
    private const val MIN_MODEL_BYTES = 100_000_000L  // sanity check on the download

    const val SAMPLE_RATE = 44_100
    private const val SEGMENT = 343_980  // 7.8 s, fixed by the model
    private const val OVERLAP = SEGMENT / 4
    val STEM_NAMES = listOf("Drums", "Bass", "Other", "Vocals")

    /** Thrown by [separate] and [downloadModel] when [cancel] was called. */
    class StoppedException : Exception("Stopped")

    @Volatile
    private var stopRequested = false

    /** Stops a running download or separation (it throws [StoppedException]). */
    fun cancel() {
        stopRequested = true
    }

    // For the live percentage: chunks done of the total, and how long one chunk takes.
    @Volatile private var chunksTotal = 0
    @Volatile private var chunksDone = 0
    @Volatile private var chunkStartedAt = 0L
    @Volatile private var msPerChunk = 20_000.0  // first guess; measured after each chunk

    /**
     * Progress of the running separation (0..1), moving smoothly between chunks: it estimates
     * how far the current chunk is from how long the previous ones took.
     */
    fun liveProgress(): Float {
        val total = chunksTotal
        if (total <= 0) return 0f
        val inChunk = ((System.currentTimeMillis() - chunkStartedAt) / msPerChunk).toFloat().coerceIn(0f, 0.95f)
        return ((chunksDone + inChunk) / total).coerceIn(0f, 1f)
    }

    fun modelFile(context: Context) = File(context.filesDir, MODEL_FILE)

    fun isModelReady(context: Context) = modelFile(context).let { it.exists() && it.length() > MIN_MODEL_BYTES }

    /** Downloads the model. onProgress gets 0..1. Throws on failure. */
    fun downloadModel(context: Context, onProgress: (Float) -> Unit) {
        stopRequested = false
        val target = modelFile(context)
        val part = File(context.filesDir, "$MODEL_FILE.part")
        val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("Download failed: HTTP ${conn.responseCode}")
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(1 shl 16)
                    var done = 0L
                    while (true) {
                        if (stopRequested) throw StoppedException()
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
            if (part.length() < MIN_MODEL_BYTES) throw IllegalStateException("Download incomplete")
            if (!part.renameTo(target)) throw IllegalStateException("Could not save the model")
        } finally {
            conn.disconnect()
            part.delete()
        }
    }

    /**
     * Separates a mono sound into 4 mono stems at [SAMPLE_RATE] (drums, bass, other, vocals).
     * Slow (roughly real time or slower on a phone): call off the main thread.
     */
    fun separate(context: Context, sound: Sound, onProgress: (Float) -> Unit): List<FloatArray> {
        stopRequested = false
        val mono = resample(sound.samples, sound.sampleRate, SAMPLE_RATE)
        val n = mono.size
        val stride = SEGMENT - OVERLAP
        val chunks = maxOf(1, (n + stride - 1) / stride)

        // Each chunk is faded in/out over the overlap and the sum is divided by the
        // summed fade weights, so chunk joins are seamless. (The weights are worked out at
        // the end instead of kept in a full-length array: long sounds need the memory.)
        val window = FloatArray(SEGMENT) { i ->
            min(1f, min((i + 1).toFloat() / OVERLAP, (SEGMENT - i).toFloat() / OVERLAP))
        }
        val out = Array(4) { FloatArray(n) }
        val input = FloatArray(2 * SEGMENT)

        chunksTotal = chunks
        chunksDone = 0
        chunkStartedAt = System.currentTimeMillis()
        val env = OrtEnvironment.getEnvironment()
        // Lean settings to keep native memory down on phones: basic graph optimisation only,
        // no memory arena or pre-planned memory patterns, 2 threads.
        val options = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            setMemoryPatternOptimization(false)
            setCPUArenaAllocator(false)
            setIntraOpNumThreads(2)
        }
        env.createSession(modelFile(context).absolutePath, options).use { session ->
            for (c in 0 until chunks) {
                if (stopRequested) throw StoppedException()
                chunkStartedAt = System.currentTimeMillis()
                val start = c * stride
                val len = min(SEGMENT, n - start)
                if (len <= 0) break
                // Stereo input: the mono sound on both channels, zero-padded at the end.
                input.fill(0f)
                mono.copyInto(input, 0, start, start + len)
                mono.copyInto(input, SEGMENT, start, start + len)

                OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 2, SEGMENT.toLong())).use { tensor ->
                    session.run(mapOf("mix" to tensor)).use { result ->
                        // Output shape (1, 4 stems, 2 channels, SEGMENT).
                        val fb = (result[0] as OnnxTensor).floatBuffer
                        for (s in 0 until 4) {
                            val left = s * 2 * SEGMENT
                            val right = left + SEGMENT
                            val dst = out[s]
                            for (i in 0 until len) {
                                dst[start + i] += 0.5f * (fb.get(left + i) + fb.get(right + i)) * window[i]
                            }
                        }
                    }
                }
                val took = System.currentTimeMillis() - chunkStartedAt
                // Measured time per chunk, smoothed.
                msPerChunk = if (c == 0) took.toDouble() else 0.5 * msPerChunk + 0.5 * took
                chunksDone = c + 1
                onProgress((c + 1).toFloat() / chunks)
            }
        }
        for (i in 0 until n) {
            // Chunks covering sample i: at most a few around i / stride.
            var w = 0f
            var c = maxOf(0, (i - SEGMENT) / stride)
            while (c * stride <= i && c < chunks) {
                val off = i - c * stride
                if (off < SEGMENT && c * stride + off < n) w += window[off]
                c++
            }
            val inv = 1f / maxOf(w, 1e-8f)
            for (s in 0 until 4) out[s][i] *= inv
        }
        return out.toList()
    }

    internal fun resample(x: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to || x.isEmpty()) return x
        val step = from.toDouble() / to
        val n = (x.size / step).toInt()
        return FloatArray(n) { i ->
            val pos = i * step
            val i0 = pos.toInt()
            val i1 = min(i0 + 1, x.size - 1)
            val f = (pos - i0).toFloat()
            x[i0] + (x[i1] - x[i0]) * f
        }
    }
}

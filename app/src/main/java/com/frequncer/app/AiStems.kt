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

    fun modelFile(context: Context) = File(context.filesDir, MODEL_FILE)

    fun isModelReady(context: Context) = modelFile(context).let { it.exists() && it.length() > MIN_MODEL_BYTES }

    /** Downloads the model. onProgress gets 0..1. Throws on failure. */
    fun downloadModel(context: Context, onProgress: (Float) -> Unit) {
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
        val mono = resample(sound.samples, sound.sampleRate, SAMPLE_RATE)
        val n = mono.size
        val stride = SEGMENT - OVERLAP
        val chunks = maxOf(1, (n + stride - 1) / stride)

        // Each chunk is faded in/out over the overlap and the sum is divided by the
        // summed fade weights, so chunk joins are seamless.
        val window = FloatArray(SEGMENT) { i ->
            min(1f, min((i + 1).toFloat() / OVERLAP, (SEGMENT - i).toFloat() / OVERLAP))
        }
        val out = Array(4) { FloatArray(n) }
        val weight = FloatArray(n)
        val input = FloatArray(2 * SEGMENT)

        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
        }
        env.createSession(modelFile(context).absolutePath, options).use { session ->
            for (c in 0 until chunks) {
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
                for (i in 0 until len) weight[start + i] += window[i]
                onProgress((c + 1).toFloat() / chunks)
            }
        }
        for (s in 0 until 4) for (i in 0 until n) out[s][i] /= maxOf(weight[i], 1e-8f)
        return out.toList()
    }

    private fun resample(x: FloatArray, from: Int, to: Int): FloatArray {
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

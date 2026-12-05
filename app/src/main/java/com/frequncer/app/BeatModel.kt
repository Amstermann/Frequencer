package com.frequncer.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * AI beat and downbeat finder: "Beat This!" (CPJKU, MIT licence), a transformer trained on
 * many styles of music, run on the phone with ONNX Runtime. It finds every beat and every
 * bar start, also with tempo changes and quiet passages where the quick finder guesses.
 * The model (83 MB) and its spectrogram front end are downloaded once.
 */
object BeatModel {
    // ONNX exports of the CPJKU/beat_this "final0" checkpoint and its mel spectrogram.
    private const val BASE = "https://huggingface.co/ashudesai/songbird-models/resolve/main/"
    private val FILES = listOf(
        Triple("final0.onnx", "beat_this_final0.onnx", 50_000_000L),
        Triple("mel_spectrogram.onnx", "beat_this_mel.onnx", 100_000L),
    )

    const val SAMPLE_RATE = 22_050
    private const val FPS = 50.0          // spectrogram frames per second (hop 441)
    private const val CHUNK = 1500        // frames per model call (30 s), as the authors run it
    private const val BORDER = 6          // frames dropped at chunk joins

    @Volatile private var stopRequested = false
    @Volatile private var progress = 0f

    fun cancel() {
        stopRequested = true
    }

    /** Progress (0..1) of the running [findBeats]. */
    fun progress() = progress

    private fun file(context: Context, name: String) = File(context.filesDir, name)

    fun isReady(context: Context) = FILES.all { (_, local, min) -> file(context, local).let { it.exists() && it.length() > min } }

    /** Downloads the model files. onProgress gets 0..1. Throws on failure. */
    fun download(context: Context, onProgress: (Float) -> Unit) {
        stopRequested = false
        FILES.forEachIndexed { i, (remote, local, minBytes) ->
            val target = file(context, local)
            if (target.exists() && target.length() > minBytes) return@forEachIndexed
            val part = File(context.filesDir, "$local.part")
            val conn = URL(BASE + remote).openConnection() as HttpURLConnection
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
                            if (stopRequested) throw AiStems.StoppedException()
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            // The big model is the first file: it is nearly all of the download.
                            if (total > 0 && i == 0) onProgress(0.99f * done / total)
                        }
                    }
                }
                if (part.length() < minBytes) throw IllegalStateException("Download incomplete")
                if (!part.renameTo(target)) throw IllegalStateException("Could not save the model")
            } finally {
                conn.disconnect()
                part.delete()
            }
        }
        onProgress(1f)
    }

    private fun options() = OrtSession.SessionOptions().apply {
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
        setMemoryPatternOptimization(false)
        setCPUArenaAllocator(false)
        setIntraOpNumThreads(2)
    }

    /**
     * Finds the beats and bar starts of [sound]. Returns the same packed form as
     * NativeAudio.detectTempo, plus the bar starts (see [Tempo]). Slow-ish (a few seconds
     * per minute of music): call off the main thread.
     */
    fun findBeats(context: Context, sound: Sound): Tempo {
        stopRequested = false
        progress = 0f
        val audio = AiStems.resample(sound.samples, sound.sampleRate, SAMPLE_RATE)
        val env = OrtEnvironment.getEnvironment()

        // 1. Log-mel spectrogram (frames x 128) with the model's own front end.
        val mel: Array<FloatArray> = env.createSession(file(context, FILES[1].second).absolutePath, options()).use { s ->
            val name = s.inputNames.first()
            val rank = (s.inputInfo[name]!!.info as TensorInfo).shape.size
            val shape = when (rank) {
                1 -> longArrayOf(audio.size.toLong())
                2 -> longArrayOf(1, audio.size.toLong())
                else -> longArrayOf(1, 1, audio.size.toLong())
            }
            OnnxTensor.createTensor(env, FloatBuffer.wrap(audio), shape).use { t ->
                s.run(mapOf(name to t)).use { r ->
                    val out = r[0] as OnnxTensor
                    val dims = out.info.shape
                    val fb = out.floatBuffer
                    // Either (..., time, 128) or (..., 128, time).
                    val last = dims.last().toInt()
                    val prev = dims[dims.size - 2].toInt()
                    if (last == 128) {
                        Array(prev) { f -> FloatArray(128) { b -> fb.get(f * 128 + b) } }
                    } else {
                        Array(last) { f -> FloatArray(prev) { b -> fb.get(b * last + f) } }
                    }
                }
            }
        }
        if (stopRequested) throw AiStems.StoppedException()
        progress = 0.1f
        val frames = mel.size
        val beatLogit = FloatArray(frames) { -10f }
        val downLogit = FloatArray(frames) { -10f }
        val filled = BooleanArray(frames)

        // 2. Beat and downbeat activations, 30 s at a time; chunk joins drop a few border frames.
        env.createSession(file(context, FILES[0].second).absolutePath, options()).use { s ->
            val name = s.inputNames.first()
            val outNames = s.outputNames.toList()
            val beatIdx = outNames.indexOfFirst { it.contains("beat") && !it.contains("down") }.takeIf { it >= 0 } ?: 0
            val downIdx = outNames.indexOfFirst { it.contains("down") }.takeIf { it >= 0 } ?: 1
            val step = CHUNK - 2 * BORDER
            var start = 0
            while (start < frames) {
                if (stopRequested) throw AiStems.StoppedException()
                val len = min(CHUNK, frames - start)
                val input = FloatArray(len * 128)
                for (f in 0 until len) mel[start + f].copyInto(input, f * 128)
                OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, len.toLong(), 128)).use { t ->
                    s.run(mapOf(name to t)).use { r ->
                        val b = (r[beatIdx] as OnnxTensor).floatBuffer
                        val d = (r[downIdx] as OnnxTensor).floatBuffer
                        // Keep the first chunk's values where chunks overlap (the authors' "keep_first").
                        val from = if (start == 0) 0 else BORDER
                        for (f in from until len) {
                            val at = start + f
                            if (at < frames && !filled[at]) {
                                filled[at] = true
                                beatLogit[at] = b.get(f)
                                downLogit[at] = d.get(f)
                            }
                        }
                    }
                }
                progress = 0.1f + 0.9f * min(1f, (start + len).toFloat() / frames)
                if (start + len >= frames) break
                start += step
            }
        }

        // 3. Peaks above 0 that are the highest within +-3 frames; downbeats snap to beats.
        val beats = peaks(beatLogit).map { (it / FPS).toFloat() }
        val downs = peaks(downLogit).map { (it / FPS).toFloat() }
            .map { d -> beats.minByOrNull { kotlin.math.abs(it - d) } ?: d }.distinct()
        progress = 1f
        return Tempo.fromBeats(beats, downs)
    }

    private fun peaks(logits: FloatArray): List<Double> {
        val out = mutableListOf<Double>()
        var i = 0
        while (i < logits.size) {
            val v = logits[i]
            if (v > 0f) {
                var isMax = true
                for (j in max(0, i - 3)..min(logits.size - 1, i + 3)) if (logits[j] > v) isMax = false
                if (isMax) {
                    // Two equal neighbours: one peak between them.
                    if (i + 1 < logits.size && logits[i + 1] == v) {
                        out += i + 0.5
                        i += 2
                        continue
                    }
                    out += i.toDouble()
                }
            }
            i++
        }
        return out
    }
}

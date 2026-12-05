package com.frequncer.app

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/** A decoded sound: mono float samples in -1..1. */
class Sound(val name: String, val samples: FloatArray, val sampleRate: Int) {
    val seconds: Float get() = samples.size.toFloat() / sampleRate
}

/**
 * Decodes any audio file Android supports (WAV, MP3, AAC/M4A, FLAC, OGG...) to mono floats.
 * Runs on the calling thread, so call it off the main thread.
 */
object AudioDecoder {
    /** Longest sound we load, to keep memory use sane (5 min at 48 kHz is ~58 MB). */
    private const val MAX_SECONDS = 300

    fun decode(context: Context, uri: Uri, name: String): Sound {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            return decode(extractor, name)
        } finally {
            extractor.release()
        }
    }

    fun decodeFile(file: java.io.File): Sound {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            return decode(extractor, file.nameWithoutExtension)
        } finally {
            extractor.release()
        }
    }

    fun decodeAsset(context: Context, path: String): Sound {
        val extractor = MediaExtractor()
        try {
            context.assets.openFd(path).use { fd: AssetFileDescriptor ->
                extractor.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            return decode(extractor, path.substringAfterLast('/'))
        } finally {
            extractor.release()
        }
    }

    private fun decode(extractor: MediaExtractor, name: String): Sound {
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: throw IllegalArgumentException("No audio found in $name")
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val mime = format.getString(MediaFormat.KEY_MIME)!!

        val codec = MediaCodec.createDecoderByType(mime)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            return drain(extractor, codec, format, name)
        } finally {
            codec.stop()
            codec.release()
        }
    }

    private fun drain(extractor: MediaExtractor, codec: MediaCodec, input: MediaFormat, name: String): Sound {
        var sampleRate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var pcmFloat = false
        val out = FloatList()
        val info = MediaCodec.BufferInfo()
        var inputDone = false

        while (true) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(10_000)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)!!
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            val outIndex = codec.dequeueOutputBuffer(info, 10_000)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    pcmFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                }
                outIndex >= 0 -> {
                    val buffer = codec.getOutputBuffer(outIndex)!!.order(ByteOrder.nativeOrder())
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    if (pcmFloat) {
                        val fb = buffer.asFloatBuffer()
                        while (fb.remaining() >= channels) {
                            var sum = 0f
                            repeat(channels) { sum += fb.get() }
                            out.add(sum / channels)
                        }
                    } else {
                        val sb = buffer.asShortBuffer()
                        while (sb.remaining() >= channels) {
                            var sum = 0f
                            repeat(channels) { sum += sb.get() / 32768f }
                            out.add(sum / channels)
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    val tooLong = out.size >= MAX_SECONDS * sampleRate
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || tooLong) break
                }
            }
        }
        if (out.size == 0) throw IllegalArgumentException("$name decoded to silence")
        return Sound(name, out.toArray(), sampleRate)
    }
}

/** Growable float array without boxing. */
class FloatList(initialCapacity: Int = 48_000) {
    private var data = FloatArray(initialCapacity)
    var size = 0
        private set

    fun add(value: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = value
    }

    fun add(values: FloatArray, count: Int) {
        while (size + count > data.size) data = data.copyOf(data.size * 2)
        values.copyInto(data, size, 0, count)
        size += count
    }

    fun toArray(): FloatArray = data.copyOf(size)
}

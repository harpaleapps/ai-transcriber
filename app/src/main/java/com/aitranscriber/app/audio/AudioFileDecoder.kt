package com.aitranscriber.app.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads any audio (or the sound of a video) the phone can play, as blocks of 16 kHz mono samples. */
class AudioFileDecoder(file: File) : Closeable {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var format: MediaFormat
    private var resampler: Resampler? = null
    private var resamplerRate = 0
    private var inputDone = false
    private var outputDone = false

    /** Length in seconds as the file states it, or null. */
    val duration: Double?

    init {
        var opened: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            } ?: throw IOException("This file has no audio")
            extractor.selectTrack(track)
            format = extractor.getTrackFormat(track)
            duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) / 1e6 else null
            opened = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            opened.configure(format, null, null, 0)
            opened.start()
            codec = opened
        } catch (e: Exception) {
            opened?.release()
            extractor.release()
            throw if (e is IOException) e else IOException("This audio format is not supported", e)
        }
    }

    /** The next block (possibly empty), or null at the end. */
    fun read(): FloatArray? {
        while (!outputDone) {
            if (!inputDone) feed()
            val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
            if (index < 0) continue
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            val mono = if (info.size > 0) mono(codec.getOutputBuffer(index)!!) else FloatArray(0)
            codec.releaseOutputBuffer(index, false)
            if (mono.isNotEmpty()) return resample(mono)
        }
        return resampler?.flush().also { resampler = null }
    }

    private fun feed() {
        val index = codec.dequeueInputBuffer(TIMEOUT_US)
        if (index < 0) return
        val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
        if (size < 0) {
            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputDone = true
        } else {
            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
            extractor.advance()
        }
    }

    private fun resample(mono: FloatArray): FloatArray {
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        if (resampler == null || rate != resamplerRate) {
            resampler = Resampler(rate)
            resamplerRate = rate
        }
        return resampler!!.process(mono)
    }

    private fun mono(buffer: ByteBuffer): FloatArray {
        buffer.position(info.offset).limit(info.offset + info.size)
        val data = buffer.slice().order(ByteOrder.nativeOrder())
        val encoding =
            if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            else AudioFormat.ENCODING_PCM_16BIT
        val width = when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
            else -> throw IOException("This audio format is not supported")
        }
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        return FloatArray(data.remaining() / (width * channels)) { frame ->
            var sum = 0f
            for (channel in 0 until channels) {
                val at = (frame * channels + channel) * width
                sum += when (encoding) {
                    AudioFormat.ENCODING_PCM_8BIT -> ((data.get(at).toInt() and 0xff) - 128) / 128f
                    AudioFormat.ENCODING_PCM_16BIT -> data.getShort(at) / 32768f
                    AudioFormat.ENCODING_PCM_24BIT_PACKED ->
                        ((data.get(at + 2).toInt() shl 16) or (data.getShort(at).toInt() and 0xffff)) / 8388608f
                    AudioFormat.ENCODING_PCM_32BIT -> data.getInt(at) / 2147483648f
                    else -> data.getFloat(at)
                }
            }
            sum / channels
        }
    }

    override fun close() {
        codec.release()
        extractor.release()
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
    }
}

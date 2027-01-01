package com.aitranscriber.app.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads any audio (or the sound of a video) the phone can play, as blocks of 16 kHz mono samples. */
class AudioFileDecoder(file: File) : Closeable {
    /** Android's own MP3 decoder takes many frames at a time; one by one, most of the time goes into the calls. */
    private val batches: Boolean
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
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val mp3 = if (mime == MediaFormat.MIMETYPE_AUDIO_MPEG && Build.VERSION.SDK_INT >= 29) mp3Decoder() else null
            batches = mp3 != null
            opened = mp3 ?: MediaCodec.createDecoderByType(mime)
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
            // keep the codec supplied, but never wait for a free input while it has output to give
            while (!inputDone && feed()) Unit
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

    /** Hands the codec one more piece of the file, if it has room for it right now. */
    private fun feed(): Boolean {
        val index = codec.dequeueInputBuffer(0)
        if (index < 0) return false
        val buffer = codec.getInputBuffer(index)!!
        val time = extractor.sampleTime
        var size = extractor.readSampleData(buffer, 0)
        if (size < 0) {
            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputDone = true
        } else {
            extractor.advance()
            while (batches && Build.VERSION.SDK_INT >= 29 && extractor.sampleSize in 1..(buffer.capacity() - size).toLong()) {
                size += extractor.readSampleData(buffer, size)
                extractor.advance()
            }
            codec.queueInputBuffer(index, 0, size, time, 0)
        }
        return true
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
        if (encoding == AudioFormat.ENCODING_PCM_16BIT) return mono16(data, channels)
        return FloatArray(data.remaining() / (width * channels)) { frame ->
            var sum = 0f
            for (channel in 0 until channels) {
                val at = (frame * channels + channel) * width
                sum += when (encoding) {
                    AudioFormat.ENCODING_PCM_8BIT -> ((data.get(at).toInt() and 0xff) - 128) / 128f
                    AudioFormat.ENCODING_PCM_24BIT_PACKED ->
                        ((data.get(at + 2).toInt() shl 16) or (data.getShort(at).toInt() and 0xffff)) / 8388608f
                    AudioFormat.ENCODING_PCM_32BIT -> data.getInt(at) / 2147483648f
                    else -> data.getFloat(at)
                }
            }
            sum / channels
        }
    }

    /** What nearly every file decodes to, so it is worth copying the samples out in one go. */
    private fun mono16(data: ByteBuffer, channels: Int): FloatArray {
        val all = ShortArray(data.remaining() / 2)
        data.asShortBuffer().get(all)
        val scale = 1f / (32768f * channels)
        var at = 0
        return FloatArray(all.size / channels) {
            var sum = 0
            for (channel in 0 until channels) sum += all[at++]
            sum * scale
        }
    }

    override fun close() {
        codec.release()
        extractor.release()
    }

    private companion object {
        fun mp3Decoder(): MediaCodec? = try {
            MediaCodec.createByCodecName("c2.android.mp3.decoder")
        } catch (_: Exception) {
            null // not on this phone
        }

        const val TIMEOUT_US = 10_000L
    }
}

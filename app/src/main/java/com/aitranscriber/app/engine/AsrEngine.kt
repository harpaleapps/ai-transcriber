package com.aitranscriber.app.engine

import android.content.Context
import com.aitranscriber.app.audio.AudioFileDecoder
import com.aitranscriber.app.audio.SAMPLE_RATE
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Speech recognition. One recognition runs at a time, on one dedicated thread (which the native side keeps on the
 * phone's fastest cores). One model stays loaded, about 120 MB, until another language needs a different one.
 */
class AsrEngine(private val context: Context) {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "asr-engine") }.asCoroutineDispatcher()
    private val turn = Mutex()
    private var modelFile: String? = null
    private var models = 0L

    /**
     * Recognizes [audio] as it arrives, until the channel closes, favouring [words]. [onEvents] also gets the seconds
     * heard so far.
     */
    suspend fun live(
        language: Language,
        words: List<String>,
        audio: ReceiveChannel<FloatArray>,
        onReady: () -> Unit,
        onEvents: (List<LiveEvent>, Double) -> Unit,
    ) = exclusive(language) { models ->
        val session = NativeAsr.liveNew(models, language.code, words.joinToString("\n"))
        try {
            onReady()
            var samples = 0L
            for (chunk in audio) {
                samples += chunk.size
                onEvents(parseEvents(NativeAsr.livePush(session, chunk, chunk.size)), samples.toDouble() / SAMPLE_RATE)
            }
            onEvents(parseEvents(NativeAsr.liveFinish(session)), samples.toDouble() / SAMPLE_RATE)
        } finally {
            NativeAsr.liveFree(session)
        }
    }

    /**
     * Recognizes a recording from [from] seconds on, favouring [words]. Audio is decoded and dropped as it goes, so
     * memory use does not depend on the length. Word times count from the start of the recording. Returns the
     * recording's length in seconds.
     */
    suspend fun file(
        language: Language,
        words: List<String>,
        decoder: AudioFileDecoder,
        from: Double,
        onWords: (List<Word>) -> Unit,
        onPosition: (Double) -> Unit,
    ): Double = exclusive(language) { models ->
        val file = NativeAsr.fileNew(models, language.code, words.joinToString("\n"))
        suspend fun drain() {
            while (true) {
                coroutineContext.ensureActive()
                val recognized = parseWords(NativeAsr.fileNext(file) ?: break)
                onWords(recognized.map { it.copy(start = it.start + from, end = it.end + from) })
                onPosition(from + NativeAsr.filePosition(file))
            }
        }
        try {
            var length = 0L
            // decoding goes on, on another thread, while the engine is at work
            blocks(decoder).buffer(BLOCKS_AHEAD).flowOn(Dispatchers.IO).collect { block ->
                val dropped = ((from * SAMPLE_RATE).toLong() - length).coerceIn(0, block.size.toLong()).toInt()
                length += block.size
                if (dropped == block.size) return@collect
                val rest = if (dropped == 0) block else block.copyOfRange(dropped, block.size)
                NativeAsr.filePush(file, rest, rest.size)
                drain()
            }
            NativeAsr.fileFinish(file)
            drain()
            length.toDouble() / SAMPLE_RATE
        } finally {
            NativeAsr.fileFree(file)
        }
    }

    /** The decoder's output gathered into blocks of about a second: it comes in pieces of a few hundred samples. */
    private fun blocks(decoder: AudioFileDecoder): Flow<FloatArray> = flow {
        val block = FloatArray(SAMPLE_RATE)
        var filled = 0
        while (true) {
            val piece = decoder.read() ?: break
            var at = 0
            while (at < piece.size) {
                val n = minOf(piece.size - at, block.size - filled)
                piece.copyInto(block, filled, at, at + n)
                at += n
                filled += n
                if (filled == block.size) {
                    emit(block.copyOf())
                    filled = 0
                }
            }
        }
        if (filled > 0) emit(block.copyOf(filled))
    }

    private suspend fun <T> exclusive(language: Language, body: suspend (Long) -> T): T = turn.withLock {
        withContext(thread) { body(load(language.modelFile)) }
    }

    private fun load(name: String): Long {
        if (modelFile == name) return models
        NativeAsr.free(models)
        models = 0
        modelFile = null
        models = NativeAsr.load(map(name), map("silero_vad.onnx"), map("tinypar.tpar"))
        modelFile = name
        return models
    }

    /** The model file mapped from the APK itself; the engine copies what it needs while loading. */
    private fun map(name: String): ByteBuffer = context.assets.openFd("models/$name").use { fd ->
        fd.createInputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length) }
    }

    private companion object {
        /** Seconds of audio decoded ahead of the engine, 2 MB at most. */
        const val BLOCKS_AHEAD = 30
    }
}

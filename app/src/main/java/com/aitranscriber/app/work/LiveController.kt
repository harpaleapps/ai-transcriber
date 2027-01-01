package com.aitranscriber.app.work

import android.content.Context
import com.aitranscriber.app.audio.microphone
import com.aitranscriber.app.data.Segment
import com.aitranscriber.app.data.TranscriptLog
import com.aitranscriber.app.data.toSegments
import com.aitranscriber.app.engine.AsrEngine
import com.aitranscriber.app.engine.Language
import com.aitranscriber.app.engine.LiveEvent
import com.aitranscriber.app.engine.Word
import com.aitranscriber.app.engine.joined
import java.io.File
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LivePhase { IDLE, LOADING, LISTENING, FINISHING }

/** [open] and [tail]: the words after the saved text that can still change, the newest in [tail]. */
data class LiveState(val phase: LivePhase = LivePhase.IDLE, val open: String = "", val tail: String = "")

/** Speech to text from the microphone. Final text is saved as it comes; a new session continues below the old text. */
class LiveController(
    context: Context,
    private val engine: AsrEngine,
    private val scope: CoroutineScope,
    private val onError: (String) -> Unit,
    private val words: (Language) -> List<String> = { emptyList() },
    private val source: (running: () -> Boolean) -> Flow<FloatArray> = ::microphone,
) {
    private val log by lazy { TranscriptLog(File(context.filesDir, "live.jsonl")) }
    private val mutableState = MutableStateFlow(LiveState())
    private val mutableLevel = MutableStateFlow(0f)
    @Volatile private var running = false
    private val lock = Any()
    private var session: Session? = null

    /** What is known about the words of the session under way. Guarded by [lock]. */
    private class Session(var before: Int) {
        var lastEnd = 0.0
        var paragraphLength = 0

        /** Seconds of audio the engine has heard. */
        var heard = 0.0

        /** What was said up to here (s) was cleared by the user and must not come back. */
        var clearedTo = -1.0

        // by the middle of the word: its times shift a little each time it is recognized again
        fun kept(words: List<Word>) = words.filter { (it.start + it.end) / 2 > clearedTo }
    }

    val state: StateFlow<LiveState> = mutableState

    /** Loudness of the microphone, 0 to 1. */
    val level: StateFlow<Float> = mutableLevel

    suspend fun transcript(): TranscriptLog = withContext(Dispatchers.IO) { log }

    @Synchronized
    fun start(language: Language) {
        if (mutableState.value.phase != LivePhase.IDLE) return
        running = true
        mutableState.value = LiveState(LivePhase.LOADING)
        scope.launch {
            try {
                listen(language)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e.message ?: "Live transcription stopped")
            } finally {
                running = false
                mutableLevel.value = 0f
                mutableState.value = LiveState()
            }
        }
    }

    /** Ends the session once everything said so far is written. */
    @Synchronized
    fun stop() {
        running = false
        mutableState.update { if (it.phase == LivePhase.IDLE) it else it.copy(phase = LivePhase.FINISHING) }
    }

    /** Deletes the text, also in the middle of a session, which then goes on with the words that follow. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            log.clear()
            session?.run {
                before = 0
                clearedTo = heard
            }
            mutableState.update { it.copy(open = "", tail = "") }
        }
    }

    /** See [TranscriptLog.edit]. Refused while listening, when the text is still being laid out. */
    suspend fun edit(index: Int, old: String, new: String): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) { session == null && log.edit(index, old, new) }
    }

    private suspend fun listen(language: Language) = coroutineScope {
        // recording starts at once; the buffer holds what is said while the model loads or the engine is behind
        val audio = source { running }.onEach { mutableLevel.value = loudness(it) }.buffer(Channel.UNLIMITED).produceIn(this)
        val log = transcript()
        synchronized(lock) { session = Session(before = log.size) }
        try {
            engine.live(
                language, words(language), audio,
                onReady = { mutableState.update { if (it.phase == LivePhase.LOADING) it.copy(phase = LivePhase.LISTENING) else it } },
                onEvents = { events, heard ->
                    synchronized(lock) {
                        session?.let {
                            it.heard = heard
                            events.forEach { event -> it.take(event, log) }
                        }
                    }
                },
            )
        } finally {
            synchronized(lock) { session = null }
        }
    }

    private fun Session.take(event: LiveEvent, log: TranscriptLog) = when (event) {
        is LiveEvent.Commit -> {
            log.append(laidOut(kept(event.words), isFirst = log.size == before))
            mutableState.update { it.copy(open = "", tail = "") }
        }
        is LiveEvent.Replace -> log.replaceFrom(
            before, kept(event.words).toSegments().mapIndexed { i, s -> if (i == 0) s.copy(newParagraph = true) else s },
        )
        is LiveEvent.Partial -> {
            val open = kept(event.open).joined()
            val tail = kept(event.tail).joined()
            mutableState.update { it.copy(open = open, tail = tail) }
        }
    }

    private fun Session.laidOut(words: List<Word>, isFirst: Boolean): List<Segment> = words.toSegments().mapIndexed { i, segment ->
        val breaks = segment.newParagraph || (i == 0 && isFirst) ||
            segment.start - lastEnd > PARAGRAPH_PAUSE || paragraphLength > PARAGRAPH_LENGTH
        paragraphLength = if (breaks) segment.text.length else paragraphLength + segment.text.length
        lastEnd = segment.end
        segment.copy(newParagraph = breaks)
    }

    private fun loudness(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0f
        for (s in samples) sum += s * s
        return (sqrt(sum / samples.size) * 8).coerceAtMost(1f)
    }

    private companion object {
        /** Until the session ends and the text gets its real paragraphs: a break at a long pause (s) or length. */
        const val PARAGRAPH_PAUSE = 2.5
        const val PARAGRAPH_LENGTH = 500
    }
}

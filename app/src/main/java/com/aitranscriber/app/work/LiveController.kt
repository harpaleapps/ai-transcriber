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
    private val source: (running: () -> Boolean) -> Flow<FloatArray> = ::microphone,
) {
    private val log by lazy { TranscriptLog(File(context.filesDir, "live.jsonl")) }
    private val mutableState = MutableStateFlow(LiveState())
    private val mutableLevel = MutableStateFlow(0f)
    @Volatile private var running = false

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

    private suspend fun listen(language: Language) = coroutineScope {
        // recording starts at once; the buffer holds what is said while the model loads or the engine is behind
        val audio = source { running }.onEach { mutableLevel.value = loudness(it) }.buffer(Channel.UNLIMITED).produceIn(this)
        val log = transcript()
        val before = log.size
        var lastEnd = 0.0
        var paragraphLength = 0

        fun laidOut(words: List<Word>): List<Segment> = words.toSegments().mapIndexed { i, segment ->
            val breaks = segment.newParagraph || (i == 0 && log.size == before) ||
                segment.start - lastEnd > PARAGRAPH_PAUSE || paragraphLength > PARAGRAPH_LENGTH
            paragraphLength = if (breaks) segment.text.length else paragraphLength + segment.text.length
            lastEnd = segment.end
            segment.copy(newParagraph = breaks)
        }

        engine.live(
            language, audio,
            onReady = { mutableState.update { if (it.phase == LivePhase.LOADING) it.copy(phase = LivePhase.LISTENING) else it } },
            onEvents = { events ->
                for (event in events) when (event) {
                    is LiveEvent.Commit -> {
                        log.append(laidOut(event.words))
                        mutableState.update { it.copy(open = "", tail = "") }
                    }
                    is LiveEvent.Replace -> log.replaceFrom(
                        before, event.words.toSegments().mapIndexed { i, s -> if (i == 0) s.copy(newParagraph = true) else s },
                    )
                    is LiveEvent.Partial -> mutableState.update { it.copy(open = event.open.joined(), tail = event.tail.joined()) }
                }
            },
        )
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

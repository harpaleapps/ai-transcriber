package com.aitranscriber.app.work

import com.aitranscriber.app.audio.AudioFileDecoder
import com.aitranscriber.app.data.Recording
import com.aitranscriber.app.data.RecordingStore
import com.aitranscriber.app.data.Status
import com.aitranscriber.app.data.toSegments
import com.aitranscriber.app.engine.AsrEngine
import com.aitranscriber.app.engine.Language
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** [fraction] is null while the model loads, or when the length is unknown. */
data class Progress(val id: String, val fraction: Float?)

/**
 * Transcribes queued recordings, oldest first. Text is saved piece by piece, and a recording that was interrupted (by
 * live speech, which goes first, or by the app being killed) goes on after the last saved piece.
 */
class TranscriptionQueue(
    private val store: RecordingStore,
    private val engine: AsrEngine,
    scope: CoroutineScope,
    paused: Flow<Boolean>,
    private val words: (Language) -> List<String> = { emptyList() },
) {
    private val state = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = state

    init {
        scope.launch {
            // a change of the next recording (deleted, another language) or a pause cancels the one under way
            combine(store.recordings, paused) { list, isPaused ->
                list.lastOrNull { it.status == Status.QUEUED }?.let { it.id to it.attempt }.takeUnless { isPaused }
            }.distinctUntilChanged().collectLatest { next -> next?.let { store.get(it.first) }?.let { transcribe(it) } }
        }
    }

    fun restart(id: String, language: Language) = store.update(id) {
        it.copy(language = language, status = Status.QUEUED, error = null, attempt = it.attempt + 1)
    }

    private suspend fun transcribe(recording: Recording) {
        state.value = Progress(recording.id, null)
        try {
            store.deleteOlderTranscripts(recording)
            val log = store.transcript(recording)
            val from = log.end
            var position = from
            var resuming = from > 0
            val length = AudioFileDecoder(store.audioFile(recording)).use { decoder ->
                val total = (recording.seconds ?: decoder.duration)?.takeIf { it > 0 }
                fun report() {
                    state.value = Progress(recording.id, total?.let { (position / it).toFloat().coerceIn(0f, 1f) })
                }
                if (resuming) report()
                engine.file(
                    recording.language, words(recording.language), decoder, from,
                    onWords = { words ->
                        val segments = words.toSegments()
                        log.append(if (resuming) segments.mapIndexed { i, s -> if (i == 0) s.copy(newParagraph = true) else s } else segments)
                        if (segments.isNotEmpty()) resuming = false
                    },
                    onPosition = {
                        position = it
                        report()
                    },
                )
            }
            store.update(recording.id) { it.copy(status = Status.DONE, seconds = it.seconds ?: length) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            store.update(recording.id) { it.copy(status = Status.FAILED, error = e.message ?: "Transcription failed") }
        } finally {
            state.value = null
        }
    }
}

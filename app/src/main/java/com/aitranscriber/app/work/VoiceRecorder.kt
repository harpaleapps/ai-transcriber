package com.aitranscriber.app.work

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import com.aitranscriber.app.data.Recording
import com.aitranscriber.app.data.RecordingStore
import com.aitranscriber.app.data.Status
import com.aitranscriber.app.engine.Language
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [since]: the start, on the [SystemClock.elapsedRealtime] clock. */
data class ActiveRecording(val recording: Recording, val since: Long)

/**
 * Records the microphone to a file, about 30 MB per hour. Main thread only.
 *
 * The format is plain AAC frames (ADTS), not M4A: an M4A file is unreadable until it is closed properly, while this
 * one can be played up to wherever a crash or an empty battery cut it off.
 */
class VoiceRecorder(private val context: Context, private val store: RecordingStore, private val onError: (String) -> Unit) {
    private val state = MutableStateFlow<ActiveRecording?>(null)
    private var recorder: MediaRecorder? = null

    val active: StateFlow<ActiveRecording?> = state

    fun start(language: Language) {
        if (recorder != null) return
        val now = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())
        val recording = store.newRecording("Recording, $now", language, "aac")
        @Suppress("DEPRECATION")
        val new = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
        try {
            new.setAudioSource(MediaRecorder.AudioSource.MIC)
            new.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
            new.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            new.setAudioChannels(1)
            new.setAudioSamplingRate(44_100)
            new.setAudioEncodingBitRate(64_000)
            new.setOutputFile(store.audioFile(recording).path)
            new.setOnErrorListener { _, _, _ ->
                onError("Recording stopped early. What was recorded is saved.")
                stop()
            }
            new.prepare()
            new.start()
        } catch (_: Exception) {
            new.release()
            store.delete(recording.id)
            onError("The microphone is not available")
            return
        }
        recorder = new
        state.value = ActiveRecording(recording, SystemClock.elapsedRealtime())
    }

    /** Saves the recording and lines it up for transcription. */
    fun stop() {
        val current = recorder ?: return
        val (recording, since) = state.value ?: return
        recorder = null
        try {
            current.stop()
        } catch (_: RuntimeException) {
            // thrown when stopped before any sound was written, or after an error; the file decides below
        }
        current.release()
        if (store.audioFile(recording).length() == 0L) {
            store.delete(recording.id)
        } else {
            val seconds = (SystemClock.elapsedRealtime() - since) / 1000.0
            store.update(recording.id) { it.copy(status = Status.QUEUED, seconds = seconds) }
        }
        state.value = null
    }

    /** Loudest sound since the last call, 0 to 1. */
    fun level(): Float = try {
        (recorder?.maxAmplitude ?: 0) / 32768f
    } catch (_: RuntimeException) {
        0f
    }
}

package com.aitranscriber.app

import android.app.Application
import com.aitranscriber.app.data.Dictionary
import com.aitranscriber.app.data.RecordingStore
import com.aitranscriber.app.data.Status
import com.aitranscriber.app.data.corrections
import com.aitranscriber.app.engine.AsrEngine
import com.aitranscriber.app.engine.Language
import com.aitranscriber.app.work.LiveController
import com.aitranscriber.app.work.LivePhase
import com.aitranscriber.app.work.TranscriptionQueue
import com.aitranscriber.app.work.VoiceRecorder
import com.aitranscriber.app.work.Work
import com.aitranscriber.app.work.WorkService
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Owns everything that outlives a screen: recording and transcription go on when the activity is gone. */
class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var store: RecordingStore private set
    lateinit var dictionary: Dictionary private set
    lateinit var live: LiveController private set
    lateinit var recorder: VoiceRecorder private set
    lateinit var queue: TranscriptionQueue private set
    lateinit var work: StateFlow<Work> private set

    private val settings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val mutableLanguage by lazy { MutableStateFlow(Language.of(settings.getString("language", null))) }
    val language: StateFlow<Language> get() = mutableLanguage

    private val mutableMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = mutableMessages

    override fun onCreate() {
        super.onCreate()
        val engine = AsrEngine(this)
        store = RecordingStore(this)
        dictionary = Dictionary(File(filesDir, "dictionary.json"))
        live = LiveController(this, engine, scope, ::say, dictionary::active)
        recorder = VoiceRecorder(this, store, ::say)
        queue = TranscriptionQueue(store, engine, scope, live.state.map { it.phase != LivePhase.IDLE }, dictionary::active)
        work = combine(recorder.active, live.state, store.recordings, queue.progress) { recording, live, recordings, progress ->
            Work(
                recordingSince = recording?.since,
                live = live.phase != LivePhase.IDLE,
                transcribing = recordings.any { it.status == Status.QUEUED },
                percent = progress?.fraction?.let { (it * 100).toInt() },
            )
        }.stateIn(scope, SharingStarted.Eagerly, Work())
        scope.launch(Dispatchers.Main) {
            work.map { it.active }.distinctUntilChanged().collect { if (it) WorkService.start(this@App) }
        }
    }

    fun setLanguage(language: Language) {
        mutableLanguage.value = language
        settings.edit().putString("language", language.code).apply()
    }

    /** The language of the last live session, which the live text is in whatever has been picked since. */
    val liveLanguage: Language get() = settings.getString("liveLanguage", null)?.let(Language::of) ?: language.value

    fun startLive() {
        settings.edit().putString("liveLanguage", language.value.code).apply()
        live.start(language.value)
    }

    /** Learns from a paragraph the user corrected, and says so. */
    fun learn(language: Language, old: String, new: String) {
        val words = corrections(old, new)
        dictionary.add(language, words)
        say(if (words.isEmpty()) "Saved" else "Saved. Added to your dictionary: ${words.joinToString(", ")}")
    }

    fun say(message: String) {
        mutableMessages.tryEmit(message)
    }

    fun stopCapture() {
        live.stop()
        recorder.stop()
    }
}

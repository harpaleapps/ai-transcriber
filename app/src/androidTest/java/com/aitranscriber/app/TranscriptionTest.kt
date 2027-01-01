package com.aitranscriber.app

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aitranscriber.app.audio.AudioFileDecoder
import com.aitranscriber.app.audio.SAMPLE_RATE
import com.aitranscriber.app.data.RecordingStore
import com.aitranscriber.app.data.Status
import com.aitranscriber.app.data.plainText
import com.aitranscriber.app.engine.AsrEngine
import com.aitranscriber.app.engine.Language
import com.aitranscriber.app.work.LiveController
import com.aitranscriber.app.work.LivePhase
import com.aitranscriber.app.work.TranscriptionQueue
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The real models on synthetic speech (src/androidTest/assets), in a folder of its own. */
@RunWith(AndroidJUnit4::class)
class TranscriptionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val folder = File(instrumentation.targetContext.cacheDir, "test-${System.nanoTime()}").apply { mkdirs() }
    private val context: Context = object : ContextWrapper(instrumentation.targetContext) {
        override fun getFilesDir() = folder
    }
    private val engine = AsrEngine(context)
    private val job = Job()
    private val scope = CoroutineScope(job + Dispatchers.Default)

    @After
    fun cleanUp() {
        runBlocking { job.cancelAndJoin() }
        folder.deleteRecursively()
    }

    private fun asset(name: String) = File(folder, name).apply {
        instrumentation.context.assets.open(name).use { from -> outputStream().use(from::copyTo) }
    }

    private fun samples(file: File): FloatArray {
        val blocks = AudioFileDecoder(file).use { decoder -> generateSequence { decoder.read() }.toList() }
        val all = FloatArray(blocks.sumOf { it.size })
        var at = 0
        for (block in blocks) {
            block.copyInto(all, at)
            at += block.size
        }
        return all
    }

    private fun writeWav(file: File, pcm: FloatArray, times: Int) {
        val one = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        pcm.forEach { one.putShort((it * 32767).toInt().toShort()) }
        val size = one.capacity() * times
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(size)
        file.outputStream().use { out ->
            out.write(header.array())
            repeat(times) { out.write(one.array()) }
        }
    }

    private fun transcribe(language: Language, asset: String, words: List<String> = emptyList()): String = runBlocking {
        val store = RecordingStore(context)
        val recording = store.newRecording(asset, language, "m4a")
        asset(asset).copyTo(store.audioFile(recording))
        store.update(recording.id) { it.copy(status = Status.QUEUED) }
        TranscriptionQueue(store, engine, scope, MutableStateFlow(false), { words })
        val done = withTimeout(60_000) { store.recordings.first { it.single().status != Status.QUEUED }.single() }
        assertEquals(done.error, Status.DONE, done.status)
        store.transcript(done).paragraphs.value.plainText()
    }

    private fun assertContains(text: String, vararg words: String) =
        words.forEach { assertTrue("\"$it\" not in: $text", text.contains(it, ignoreCase = true)) }

    @Test fun english() = assertContains(transcribe(Language.ENGLISH, "en.m4a"), "budget", "library", "Tuesday", "questions")
    /** MP3 has a faster way through the decoder. It must lose nothing: both files hold the same clip. */
    @Test
    fun mp3() {
        val expected = samples(asset("en.m4a")).size / SAMPLE_RATE.toDouble()
        assertEquals(expected, samples(asset("en.mp3")).size / SAMPLE_RATE.toDouble(), 0.1)
        assertContains(transcribe(Language.ENGLISH, "en.mp3"), "budget", "library", "Tuesday", "questions")
    }

    @Test fun hindi() = assertContains(transcribe(Language.HINDI, "hi.m4a"), "नमस्ते", "मौसम", "बाज़ार")
    @Test fun marathi() = assertContains(transcribe(Language.MARATHI, "mr.m4a"), "सुनील", "पुण्यात", "राहतो")
    @Test fun gujarati() = assertContains(transcribe(Language.GUJARATI, "gu.m4a"), "નામ", "રમેશ", "વરસાદ")

    @Test
    fun silenceHasALengthButNoText() = runBlocking {
        val store = RecordingStore(context)
        val recording = store.newRecording("silence", Language.ENGLISH, "wav")
        writeWav(store.audioFile(recording), FloatArray(SAMPLE_RATE * 5), 1)
        store.update(recording.id) { it.copy(status = Status.QUEUED) }
        TranscriptionQueue(store, engine, scope, MutableStateFlow(false))
        val done = withTimeout(30_000) { store.recordings.first { it.single().status == Status.DONE }.single() }
        assertEquals(5.0, done.seconds!!, 0.05)
        assertTrue(store.transcript(done).paragraphs.value.isEmpty())
    }

    /** Names the models do not know; what they get wrong without the dictionary may change with other models. */
    @Test
    fun dictionaryWordsAreRecognized() {
        val without = transcribe(Language.ENGLISH, "names.m4a")
        for (name in listOf("Khyati", "Deshmukh")) assertTrue("$name needs no help: $without", name !in without)
        folder.resolve("recordings").deleteRecursively()
        assertContains(transcribe(Language.ENGLISH, "names.m4a", listOf("Khyati", "Deshmukh")), "Khyati", "Deshmukh", "before noon")
    }

    /** Plays the English clip at the pace of a microphone. */
    private fun liveEnglish(): LiveController {
        val speech = samples(asset("en.m4a"))
        return LiveController(context, engine, scope, { throw AssertionError(it) }, source = { running ->
            flow {
                for (from in speech.indices step 1600) {
                    if (!running()) break
                    emit(speech.copyOfRange(from, minOf(from + 1600, speech.size)))
                    delay(100)
                }
            }
        }).also { it.start(Language.ENGLISH) }
    }

    @Test
    fun live() = runBlocking {
        val live = liveEnglish()
        val partial = withTimeout(20_000) { live.state.first { "budget" in it.open + it.tail } }
        assertEquals("text shows while the speaker is talking", LivePhase.LISTENING, partial.phase)
        withTimeout(40_000) { live.state.first { it.phase == LivePhase.IDLE } }
        assertContains(live.transcript().paragraphs.value.plainText(), "Good morning", "budget", "Tuesday", "questions")
    }

    @Test
    fun clearingWhileListeningKeepsOnlyWhatFollows() = runBlocking {
        val live = liveEnglish()
        withTimeout(20_000) { live.state.first { "budget" in it.open + it.tail } }
        live.clear()
        assertTrue(live.transcript().paragraphs.value.isEmpty())
        withTimeout(40_000) { live.state.first { it.phase == LivePhase.IDLE } }
        val text = live.transcript().paragraphs.value.plainText()
        assertContains(text, "windows", "Tuesday", "questions")
        for (gone in listOf("morning", "budget")) assertTrue("\"$gone\" came back: $text", !text.contains(gone, ignoreCase = true))
    }

    /** Interrupted in the middle and picked up by a new store and queue, as after the app was killed. */
    @Test
    fun interruptedRecordingGoesOnWhereItStopped() = runBlocking {
        val times = 12
        val store = RecordingStore(context)
        val recording = store.newRecording("long", Language.ENGLISH, "wav")
        writeWav(store.audioFile(recording), samples(asset("en.m4a")) + FloatArray(SAMPLE_RATE), times)
        store.update(recording.id) { it.copy(status = Status.QUEUED) }

        val first = Job()
        TranscriptionQueue(store, engine, CoroutineScope(first + Dispatchers.Default), MutableStateFlow(false))
        withTimeout(60_000) { store.transcript(recording).paragraphs.first { it.isNotEmpty() } }
        first.cancelAndJoin()
        val before = store.transcript(recording).paragraphs.value.plainText()
        val reached = store.transcript(recording).end

        val reopened = RecordingStore(context)
        assertEquals(Status.QUEUED, reopened.get(recording.id)!!.status)
        assertTrue("stopped at $reached s, too late to test anything", reached < times * 12 * 0.8)
        TranscriptionQueue(reopened, engine, scope, MutableStateFlow(false))
        withTimeout(90_000) { reopened.recordings.first { it.single().status == Status.DONE } }
        val text = reopened.transcript(recording).paragraphs.value.plainText()
        assertTrue("the text from before is kept", text.startsWith(before))
        assertEquals("every repetition once", times, Regex("good morning", RegexOption.IGNORE_CASE).findAll(text).count())
        assertEquals(times, Regex("arrive on tuesday", RegexOption.IGNORE_CASE).findAll(text).count())
    }
}

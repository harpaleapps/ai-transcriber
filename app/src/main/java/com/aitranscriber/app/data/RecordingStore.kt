package com.aitranscriber.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import com.aitranscriber.app.engine.Language
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject

enum class Status { RECORDING, QUEUED, DONE, FAILED }

data class Recording(
    val id: String,
    val title: String,
    val createdAt: Long,
    val audio: String,
    val language: Language,
    val status: Status,
    val seconds: Double? = null,
    val error: String? = null,
    /** Goes up when the recording is transcribed afresh; each attempt writes its own transcript file. */
    val attempt: Int = 0,
)

/** Recordings on disk, a folder each: the audio, `recording.json`, and the transcript (see [TranscriptLog]). */
class RecordingStore(private val context: Context) {
    private val root = File(context.filesDir, "recordings").apply { mkdirs() }
    private val transcripts = ConcurrentHashMap<String, TranscriptLog>()
    private val state: MutableStateFlow<List<Recording>>

    /** Newest first. */
    val recordings: StateFlow<List<Recording>> get() = state

    init {
        val found = root.listFiles().orEmpty().mapNotNull { dir ->
            // no description: an import that was cut off
            load(dir) ?: null.also { dir.deleteRecursively() }
        }
        state = MutableStateFlow(found.sortedByDescending { it.createdAt })
        // the app was killed while recording: what was recorded is in the file, and gets transcribed like the rest
        found.filter { it.status == Status.RECORDING }.forEach { update(it.id) { r -> r.copy(status = Status.QUEUED) } }
    }

    fun get(id: String): Recording? = state.value.firstOrNull { it.id == id }

    fun audioFile(recording: Recording) = File(File(root, recording.id), recording.audio)

    /** Reads the file on first use: call it off the main thread. */
    fun transcript(recording: Recording): TranscriptLog =
        transcripts.getOrPut("${recording.id}/${recording.attempt}") { TranscriptLog(transcriptFile(recording)) }

    fun deleteOlderTranscripts(recording: Recording) {
        for (attempt in 0 until recording.attempt) {
            transcripts.remove("${recording.id}/$attempt")
            transcriptFile(recording.copy(attempt = attempt)).delete()
        }
    }

    private fun transcriptFile(recording: Recording) =
        File(File(root, recording.id), "transcript-${recording.attempt}.jsonl")

    fun newRecording(title: String, language: Language, extension: String): Recording {
        val recording = Recording(
            UUID.randomUUID().toString(), title, System.currentTimeMillis(), "audio.$extension", language, Status.RECORDING,
        )
        File(root, recording.id).mkdirs()
        save(recording)
        state.update { listOf(recording) + it }
        return recording
    }

    /** Copies the file in, so the recording stays usable when the original is moved or deleted. */
    suspend fun importAudio(uri: Uri, language: Language) = withContext(Dispatchers.IO) {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Audio file"
        val extension = name.substringAfterLast('.', "").filter(Char::isLetterOrDigit).ifEmpty { "audio" }
        val recording = Recording(
            UUID.randomUUID().toString(), name.substringBeforeLast('.'), System.currentTimeMillis(), "audio.$extension",
            language, Status.QUEUED,
        )
        val dir = File(root, recording.id).apply { mkdirs() }
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("The file could not be opened")
            input.use { from -> audioFile(recording).outputStream().use { from.copyTo(it, 1 shl 16) } }
            save(recording)
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
        state.update { listOf(recording) + it }
    }

    @Synchronized
    fun update(id: String, change: (Recording) -> Recording) {
        val changed = change(get(id) ?: return)
        save(changed)
        state.update { list -> list.map { if (it.id == id) changed else it } }
    }

    @Synchronized
    fun delete(id: String) {
        state.update { list -> list.filterNot { it.id == id } }
        transcripts.keys.removeAll { it.startsWith("$id/") }
        File(root, id).deleteRecursively()
    }

    private fun save(r: Recording) {
        val json = JSONObject().put("title", r.title).put("createdAt", r.createdAt).put("audio", r.audio)
            .put("language", r.language.code).put("status", r.status.name)
            .putOpt("seconds", r.seconds).putOpt("error", r.error).put("attempt", r.attempt)
        val file = AtomicFile(File(File(root, r.id), "recording.json"))
        val out = file.startWrite()
        try {
            out.write(json.toString().toByteArray())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }

    private fun load(dir: File): Recording? = try {
        val json = JSONObject(AtomicFile(File(dir, "recording.json")).readFully().decodeToString())
        Recording(
            dir.name, json.getString("title"), json.getLong("createdAt"), json.getString("audio"),
            Language.of(json.getString("language")), Status.valueOf(json.getString("status")),
            json.optDouble("seconds").takeUnless(Double::isNaN), json.optString("error").ifEmpty { null },
            json.optInt("attempt"),
        )
    } catch (_: Exception) {
        null
    }
}

package com.aitranscriber.app.data

import com.aitranscriber.app.engine.Word
import com.aitranscriber.app.engine.joined
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONException
import org.json.JSONObject

/** A stretch of final text. Times are seconds into the audio. */
data class Segment(val start: Double, val end: Double, val text: String, val newParagraph: Boolean)

data class Paragraph(val start: Double, val text: String)

/** Splits words at the line breaks among them. */
fun List<Word>.toSegments(): List<Segment> {
    val segments = mutableListOf<Segment>()
    val line = mutableListOf<Word>()
    var newParagraph = false
    fun close() {
        if (line.isEmpty()) return
        segments += Segment(line.first().start, line.last().end, line.joined(), newParagraph)
        line.clear()
        newParagraph = false
    }
    for (word in this) {
        if (word.text.isBlank()) {
            close()
            newParagraph = newParagraph || '\n' in word.text
        } else {
            line += word
        }
    }
    close()
    return segments
}

/**
 * A transcript kept in a file, one JSON line per segment, written as the text is recognized: if the app is killed,
 * everything recognized so far is still there. Reads the file when created, so create it off the main thread.
 */
class TranscriptLog(private val file: File) {
    private val segments = ArrayList<Segment>()
    private val shown = ArrayList<Paragraph>()
    private val state = MutableStateFlow<List<Paragraph>>(emptyList())

    val paragraphs: StateFlow<List<Paragraph>> = state

    val size: Int @Synchronized get() = segments.size

    /** Seconds of audio the text covers. */
    val end: Double @Synchronized get() = segments.lastOrNull()?.end ?: 0.0

    init {
        if (file.exists()) {
            val text = file.readText()
            // a line cut short by a crash is dropped, and the file rewritten without it
            val parsed = text.lineSequence().filter(String::isNotEmpty).map(::decode).toList()
            segments += parsed.filterNotNull()
            if (null in parsed || (text.isNotEmpty() && !text.endsWith('\n'))) rewrite()
            segments.forEach(::show)
            state.value = shown.toList()
        }
    }

    @Synchronized
    fun append(new: List<Segment>) {
        if (new.isEmpty()) return
        file.appendText(new.joinToString("") { encode(it) + "\n" })
        segments += new
        new.forEach(::show)
        state.value = shown.toList()
    }

    /** Keeps the first [keep] segments and puts [new] after them. */
    @Synchronized
    fun replaceFrom(keep: Int, new: List<Segment>) {
        segments.subList(keep, segments.size).clear()
        segments += new
        rewrite()
        shown.clear()
        segments.forEach(::show)
        state.value = shown.toList()
    }

    /**
     * Gives paragraph [index] the text [new]; blank deletes it. False, and nothing changed, if the paragraph does not
     * read [old] any more.
     */
    @Synchronized
    fun edit(index: Int, old: String, new: String): Boolean {
        if (shown.getOrNull(index)?.text != old) return false
        val starts = segments.indices.filter { it == 0 || segments[it].newParagraph }
        val from = starts[index]
        val to = starts.getOrElse(index + 1) { segments.size }
        val edited = Segment(segments[from].start, segments[to - 1].end, new.trim(), segments[from].newParagraph)
        replaceFrom(from, listOf(edited).filter { it.text.isNotEmpty() } + segments.subList(to, segments.size).toList())
        return true
    }

    fun clear() = replaceFrom(0, emptyList())

    private fun show(segment: Segment) {
        val last = shown.lastOrNull()
        if (last == null || segment.newParagraph) shown += Paragraph(segment.start, segment.text)
        else shown[shown.lastIndex] = last.copy(text = last.text + " " + segment.text)
    }

    private fun rewrite() {
        val temporary = File(file.path + ".tmp")
        temporary.bufferedWriter().use { out -> segments.forEach { out.appendLine(encode(it)) } }
        check(temporary.renameTo(file)) { "Could not save the transcript" }
    }

    private fun encode(s: Segment): String =
        JSONObject().put("s", s.start).put("e", s.end).put("t", s.text).put("p", s.newParagraph).toString()

    private fun decode(line: String): Segment? = try {
        JSONObject(line).run { Segment(getDouble("s"), getDouble("e"), getString("t"), getBoolean("p")) }
    } catch (_: JSONException) {
        null
    }
}

fun List<Paragraph>.plainText(): String = joinToString("\n\n") { it.text }

package com.aitranscriber.app

import com.aitranscriber.app.data.Paragraph
import com.aitranscriber.app.data.Segment
import com.aitranscriber.app.data.TranscriptLog
import com.aitranscriber.app.data.plainText
import com.aitranscriber.app.data.toSegments
import com.aitranscriber.app.engine.LiveEvent
import com.aitranscriber.app.engine.Word
import com.aitranscriber.app.engine.parseEvents
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TranscriptLogTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { folder.root.resolve("transcript.jsonl") }

    private fun word(text: String, at: Double, join: Boolean = false) = Word(text, at, at + 0.5, join)

    @Test
    fun wordsSplitAtLineBreaks() {
        val words = listOf(word("One", 0.0), word("two.", 1.0), word("\n\n", 1.5, true), word("Three.", 2.0))
        assertEquals(
            listOf(Segment(0.0, 1.5, "One two.", false), Segment(2.0, 2.5, "Three.", true)),
            words.toSegments(),
        )
    }

    @Test
    fun survivesReopening() {
        TranscriptLog(file).append(listOf(Segment(0.0, 1.0, "नमस्ते \"सब\"", false), Segment(1.0, 2.0, "ठीक है.", false)))
        val log = TranscriptLog(file)
        log.append(listOf(Segment(3.0, 4.5, "Next.", true)))
        assertEquals(listOf(Paragraph(0.0, "नमस्ते \"सब\" ठीक है."), Paragraph(3.0, "Next.")), log.paragraphs.value)
        assertEquals(4.5, TranscriptLog(file).end, 0.0)
    }

    @Test
    fun lineCutShortByACrashIsDropped() {
        TranscriptLog(file).append(listOf(Segment(0.0, 1.0, "Kept.", false), Segment(1.0, 2.0, "Lost.", false)))
        file.writeText(file.readText().dropLast(9))
        val log = TranscriptLog(file)
        assertEquals(1.0, log.end, 0.0)
        log.append(listOf(Segment(1.0, 2.0, "Again.", false)))
        assertEquals("Kept. Again.", TranscriptLog(file).paragraphs.value.plainText())
    }

    @Test
    fun replacingKeepsEarlierText() {
        val log = TranscriptLog(file)
        log.append(listOf(Segment(0.0, 1.0, "Old.", false), Segment(0.0, 1.0, "rough", true)))
        log.replaceFrom(1, listOf(Segment(0.0, 1.0, "Final.", true)))
        assertEquals("Old.\n\nFinal.", TranscriptLog(file).paragraphs.value.plainText())
    }

    @Test
    fun editsOneParagraph() {
        val log = TranscriptLog(file)
        log.append(
            listOf(
                Segment(0.0, 1.0, "One.", false), Segment(1.0, 2.0, "Two.", false),
                Segment(5.0, 6.0, "Three.", true), Segment(6.0, 7.0, "Four.", false), Segment(9.0, 9.5, "Five.", true),
            ),
        )
        assertEquals(true, log.edit(1, "Three. Four.", " Changed. "))
        assertEquals("a stale edit is refused", false, log.edit(1, "Three. Four.", "Again."))
        val expected = listOf(Paragraph(0.0, "One. Two."), Paragraph(5.0, "Changed."), Paragraph(9.0, "Five."))
        assertEquals(expected, log.paragraphs.value)
        assertEquals(expected, TranscriptLog(file).paragraphs.value)
        assertEquals(true, log.edit(0, "One. Two.", ""))
        assertEquals(true, log.edit(1, "Five.", "5"))
        assertEquals(listOf(Paragraph(5.0, "Changed."), Paragraph(9.0, "5")), TranscriptLog(file).paragraphs.value)
        assertEquals(9.5, log.end, 0.0)
    }

    @Test
    fun readsEngineEvents() {
        val events = parseEvents(
            """[{"type":"commit","words":[{"text":"Hi.","start":0.10,"end":0.40,"join":false}]},
               {"type":"partial","open":[],"tail":[{"text":"so","start":1.00,"end":1.20,"join":false}]}]""",
        )
        assertEquals(LiveEvent.Commit(listOf(Word("Hi.", 0.1, 0.4, false))), events[0])
        assertEquals(LiveEvent.Partial(emptyList(), listOf(Word("so", 1.0, 1.2, false))), events[1])
    }
}

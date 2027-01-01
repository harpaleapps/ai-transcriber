package com.aitranscriber.app

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aitranscriber.app.data.Export
import com.aitranscriber.app.data.Paragraph
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExportTest {
    private val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private fun pages(name: String, export: Export): Int {
        val file = File(folder, name)
        file.outputStream().use(export::writePdf)
        return PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { it.pageCount }
    }

    @Test
    fun allScriptsOnOnePage() {
        val paragraphs = listOf(
            "Today we will review the budget for the new library.",
            "नमस्ते, आज मौसम बहुत अच्छा है. हम शाम को बाज़ार जाएंगे और ताज़े फल खरीदेंगे.",
            "माझे नाव सुनील आहे, मी पुण्यात राहतो, आज मला शाळेत जायचे आहे.",
            "મારું નામ રમેશ છે, હું અમદાવાદમાં રહું છું, આજે વરસાદ પડે છે.",
        ).mapIndexed { i, text -> Paragraph(i * 65.0, text) }
        assertEquals(1, pages("scripts.pdf", Export("Library: मीटिंग", "1 January 2027  ·  4:20", paragraphs, timed = true)))
    }

    /** About eight hours of speech, and one paragraph longer than a page. */
    @Test
    fun veryLongTranscript() {
        val sentence = "The builders finished the roof last week, and the windows arrive on Tuesday. "
        val paragraphs = List(1_000) { Paragraph(it * 30.0, "Number $it. " + sentence.repeat(5)) } +
            Paragraph(30_000.0, sentence.repeat(120) + "The very end.")
        val pages = pages("long.pdf", Export("Long", "", paragraphs, timed = true))
        assertTrue("$pages pages", pages in 100..250)
    }

    @Test
    fun textFileHasTitleAndTimes() {
        val out = java.io.ByteArrayOutputStream()
        Export("Title", "Details", listOf(Paragraph(3_725.0, "નામ")), timed = true).writeText(out)
        assertEquals("Title\nDetails\n\n[1:02:05] નામ\n\n", out.toString("UTF-8"))
    }
}

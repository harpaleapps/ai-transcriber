package com.aitranscriber.app.data

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.StaticLayout
import android.text.TextPaint
import java.io.OutputStream
import java.util.Locale

fun clock(seconds: Double): String {
    val s = seconds.toLong()
    return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}

/** A transcript to save or send. [details] is the line under the title; [timed] puts the time before each paragraph. */
class Export(val title: String, private val details: String, private val paragraphs: List<Paragraph>, private val timed: Boolean) {
    val fileName = title.replace(Regex("[^\\p{L}\\p{M}\\p{N} _-]"), "").trim().take(60).ifEmpty { "Transcript" }

    fun writeText(out: OutputStream) = out.bufferedWriter().run {
        append(title).append('\n').append(details).append("\n\n")
        for (p in paragraphs) {
            if (timed) append('[').append(clock(p.start)).append("] ")
            append(p.text).append("\n\n")
        }
        flush()
    }

    /** A4 pages. The text stays text: it can be searched and copied, in Devanagari and Gujarati too. */
    fun writePdf(out: OutputStream) {
        val pdf = PdfDocument()
        try {
            Pages(pdf).run {
                text(title, TITLE, 4f)
                text(details, SMALL, 18f)
                for (p in paragraphs) {
                    if (timed) {
                        makeRoom(SMALL.lineHeight() + 2 * BODY.lineHeight() * LINE_SPACING) // not alone at the end of a page
                        text(clock(p.start), TIME, 1f)
                    }
                    text(p.text, BODY, 11f)
                }
                finish()
            }
            pdf.writeTo(out)
        } finally {
            pdf.close()
        }
    }

    private class Pages(private val pdf: PdfDocument) {
        private var number = 0
        private var page = next()
        private var y = MARGIN

        private fun next() = pdf.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, ++number).create())

        fun finish() {
            val label = number.toString()
            page.canvas.drawText(label, (WIDTH - SMALL.measureText(label)) / 2, HEIGHT - MARGIN / 2, SMALL)
            pdf.finishPage(page)
        }

        private fun turn() {
            finish()
            page = next()
            y = MARGIN
        }

        fun makeRoom(height: Float) {
            if (y + height > BOTTOM && y > MARGIN) turn()
        }

        fun text(text: String, paint: TextPaint, spaceAfter: Float) {
            val whole = layout(text, paint)
            var line = 0
            while (line < whole.lineCount) {
                val top = whole.getLineTop(line)
                var end = line
                while (end < whole.lineCount && y + whole.getLineBottom(end) - top <= BOTTOM) end++
                if (end == line) {
                    turn()
                    continue
                }
                // the lines that fit, laid out by themselves, so that nothing is written twice into the file
                val part = layout(text.substring(whole.getLineStart(line), whole.getLineEnd(end - 1)), paint)
                page.canvas.save()
                page.canvas.translate(MARGIN, y)
                part.draw(page.canvas)
                page.canvas.restore()
                y += part.height
                line = end
            }
            y += spaceAfter
        }

        private fun layout(text: String, paint: TextPaint) =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, (WIDTH - 2 * MARGIN).toInt())
                .setLineSpacing(0f, LINE_SPACING).build()
    }

    private companion object {
        // points, 72 to the inch
        const val WIDTH = 595
        const val HEIGHT = 842
        const val MARGIN = 56f
        const val BOTTOM = HEIGHT - MARGIN
        const val LINE_SPACING = 1.25f

        fun paint(size: Float, color: Int, style: Int = Typeface.NORMAL) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = Typeface.create(Typeface.SANS_SERIF, style)
        }

        val TITLE = paint(18f, Color.BLACK, Typeface.BOLD)
        val BODY = paint(11.5f, Color.BLACK)
        val SMALL = paint(9.5f, 0xFF555555.toInt())
        val TIME = paint(9.5f, 0xFF0F4C4A.toInt(), Typeface.BOLD)

        fun TextPaint.lineHeight() = fontMetrics.run { bottom - top }
    }
}

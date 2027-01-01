package com.aitranscriber.app.engine

import org.json.JSONArray

/** One recognized word. [join]: written without a space before it. Line breaks arrive as words of their own. */
data class Word(val text: String, val start: Double, val end: Double, val join: Boolean)

sealed interface LiveEvent {
    /** Final words, following all earlier ones. */
    data class Commit(val words: List<Word>) : LiveEvent

    /** Every word of the session again, now laid out in paragraphs. */
    data class Replace(val words: List<Word>) : LiveEvent

    /** Words still being worked out: [open] is fairly settled, [tail] is the newest guess. */
    data class Partial(val open: List<Word>, val tail: List<Word>) : LiveEvent
}

fun parseWords(json: String): List<Word> = JSONArray(json).toWords()

fun parseEvents(json: String): List<LiveEvent> {
    val array = JSONArray(json)
    return List(array.length()) { i ->
        val event = array.getJSONObject(i)
        when (val type = event.getString("type")) {
            "commit" -> LiveEvent.Commit(event.getJSONArray("words").toWords())
            "replace" -> LiveEvent.Replace(event.getJSONArray("words").toWords())
            "partial" -> LiveEvent.Partial(event.getJSONArray("open").toWords(), event.getJSONArray("tail").toWords())
            else -> error("Unknown event $type")
        }
    }
}

private fun JSONArray.toWords() = List(length()) { i ->
    val w = getJSONObject(i)
    Word(w.getString("text"), w.getDouble("start"), w.getDouble("end"), w.optBoolean("join"))
}

fun List<Word>.joined(): String = buildString {
    for (word in this@joined) {
        if (isNotEmpty() && !word.join && !last().isWhitespace()) append(' ')
        append(word.text)
    }
}

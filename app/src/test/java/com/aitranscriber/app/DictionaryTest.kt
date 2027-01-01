package com.aitranscriber.app

import com.aitranscriber.app.data.Dictionary
import com.aitranscriber.app.data.corrections
import com.aitranscriber.app.engine.Language
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DictionaryTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { folder.root.resolve("dictionary.json") }

    @Test
    fun learnsReplacedWords() {
        assertEquals(
            listOf("Sanjeev", "Wankhede", "Kothrud", "lease"),
            corrections(
                "Please ask Sanjeevan Akrade to call. The Kotarud Office Lees are late.",
                "Please ask Sanjeev Wankhede to call. The Kothrud office lease are late.",
            ),
        )
        assertEquals(listOf("वानखेडे"), corrections("उद्या वांगे दे आणि ख्याती भेटतील.", "उद्या वानखेडे आणि ख्याती भेटतील."))
        assertEquals(listOf("કોથરૂડમાં"), corrections("ખ્યાતિ કોથરૂમમાં મળશે", "ખ્યાતિ કોથરૂડમાં, મળશે"))
    }

    @Test
    fun ignoresWhatIsNotACorrection() {
        val text = "We meet at the office on Tuesday."
        assertEquals("nothing", emptyList<String>(), corrections(text, text))
        assertEquals("punctuation and capitals", emptyList<String>(), corrections(text, "we meet, at the Office on tuesday!"))
        assertEquals("added", emptyList<String>(), corrections(text, "We always meet at the office on Tuesday."))
        assertEquals("removed", emptyList<String>(), corrections(text, "We meet on Tuesday."))
        assertEquals("numbers and short words", emptyList<String>(), corrections("It is for you", "It is 42 you"))
        assertEquals("written anew", emptyList<String>(), corrections(text, "Nobody knows where or when they all gather these days"))
        assertEquals("emptied", emptyList<String>(), corrections(text, " "))
    }

    @Test
    fun keepsNewestFirstAndRemembers() {
        val dictionary = Dictionary(file)
        dictionary.add(Language.ENGLISH, listOf("Kothrud", "  Sanjeev   Wankhede "))
        dictionary.add(Language.ENGLISH, listOf("Khyati", "KOTHRUD", " ", "42"))
        dictionary.add(Language.MARATHI, listOf("वानखेडे"))
        val reopened = Dictionary(file)
        assertEquals(listOf("Khyati", "KOTHRUD", "Sanjeev Wankhede"), reopened.active(Language.ENGLISH))
        reopened.remove(Language.ENGLISH, "KOTHRUD")
        assertEquals(listOf("Khyati", "Sanjeev Wankhede"), Dictionary(file).active(Language.ENGLISH))
        assertEquals(listOf("वानखेडे"), Dictionary(file).active(Language.MARATHI))
        assertEquals(emptyList<String>(), Dictionary(file).active(Language.HINDI))
    }

    @Test
    fun engineGetsTheNewestWords() {
        val dictionary = Dictionary(file)
        for (i in 0 until 70) dictionary.add(Language.HINDI, listOf("word" + ('a' + i / 26) + ('a' + i % 26)))
        assertEquals(70, dictionary.words.value.getValue(Language.HINDI).size)
        assertEquals(Dictionary.LIMIT, dictionary.active(Language.HINDI).size)
        assertEquals("wordcr", dictionary.active(Language.HINDI).first())
    }
}

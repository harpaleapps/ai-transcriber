package com.aitranscriber.app.data

import com.aitranscriber.app.engine.Language
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Words the speech engine should favour: names, places and terms, for each language, the newest first. */
class Dictionary(private val file: File) {
    private val state = MutableStateFlow(load())
    val words: StateFlow<Map<Language, List<String>>> = state

    /** The words the engine gets: it takes no more than [LIMIT]. */
    fun active(language: Language): List<String> = state.value[language].orEmpty().take(LIMIT)

    /** Puts [new] first. A word already there, in any capitals, moves up and takes the new spelling. */
    @Synchronized
    fun add(language: Language, new: List<String>) {
        val cleaned = new.map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.any(Char::isLetter) }
            .distinctBy { it.lowercase() }
        if (cleaned.isEmpty()) return
        val keys = cleaned.map { it.lowercase() }.toSet()
        save(language, cleaned + state.value[language].orEmpty().filterNot { it.lowercase() in keys })
    }

    @Synchronized
    fun remove(language: Language, word: String) = save(language, state.value[language].orEmpty() - word)

    private fun save(language: Language, words: List<String>) {
        val all = state.value + (language to words)
        val json = JSONObject()
        all.forEach { (key, list) -> json.put(key.code, JSONArray(list)) }
        val temporary = File(file.path + ".tmp")
        temporary.writeText(json.toString())
        check(temporary.renameTo(file)) { "Could not save the dictionary" }
        state.value = all
    }

    private fun load(): Map<Language, List<String>> = try {
        val json = JSONObject(if (file.exists()) file.readText() else "{}")
        Language.entries.associateWith { language ->
            val list = json.optJSONArray(language.code) ?: JSONArray()
            List(list.length()) { list.getString(it) }
        }
    } catch (_: JSONException) {
        emptyMap()
    }

    companion object {
        const val LIMIT = 64
    }
}

/**
 * The words in [new] that were put in place of others in [old]: what the engine should have heard. Words only added or
 * taken away teach nothing about hearing, nor does a passage that was written anew.
 */
fun corrections(old: String, new: String): List<String> {
    val before = old.split(Regex("\\s+")).map(::bare).filter(String::isNotEmpty)
    val after = new.split(Regex("\\s+")).map(::bare).filter(String::isNotEmpty)
    val a = before.map { it.lowercase() }
    val b = after.map { it.lowercase() }
    // longest common subsequence: common[i][j] words in common from a[i] and b[j] on
    val common = Array(a.size + 1) { IntArray(b.size + 1) }
    for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
        common[i][j] = if (a[i] == b[j]) common[i + 1][j + 1] + 1 else maxOf(common[i + 1][j], common[i][j + 1])
    }
    val learned = mutableListOf<String>()
    var i = 0
    var j = 0
    while (i < a.size && j < b.size) {
        if (a[i] == b[j]) {
            i++
            j++
            continue
        }
        val fromOld = i
        val fromNew = j
        while ((i < a.size || j < b.size) && !(i < a.size && j < b.size && a[i] == b[j])) {
            if (j == b.size || (i < a.size && common[i + 1][j] >= common[i][j + 1])) i++ else j++
        }
        if (i > fromOld && j - fromNew in 1..LONGEST_CORRECTION) learned += after.subList(fromNew, j)
    }
    return learned.filter { word -> word.length >= 3 && word.none(Char::isDigit) }.distinctBy { it.lowercase() }
}

private const val LONGEST_CORRECTION = 5

/** Without the punctuation around it. Vowel signs of Indian scripts are marks, not letters, and belong to the word. */
private fun bare(word: String) = word.replace(Regex("^[^\\p{L}\\p{M}\\p{N}]+|[^\\p{L}\\p{M}\\p{N}]+$"), "")

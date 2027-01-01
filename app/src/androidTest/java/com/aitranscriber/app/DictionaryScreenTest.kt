package com.aitranscriber.app

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aitranscriber.app.data.Segment
import com.aitranscriber.app.engine.Language
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Correcting a transcript fills the dictionary. Uses the app's own live transcript and dictionary. */
@RunWith(AndroidJUnit4::class)
class DictionaryScreenTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()
    private val app get() = screen.activity.application as App

    @Before
    fun start() = cleanUp()

    @After
    fun cleanUp() = runBlocking {
        app.live.clear()
        for (language in Language.entries) app.dictionary.words.value[language].orEmpty().forEach { app.dictionary.remove(language, it) }
    }

    private fun waitFor(text: String) {
        screen.waitUntil(10_000) { runCatching { screen.onNodeWithText(text, substring = true).assertIsDisplayed() }.isSuccess }
    }

    @Test
    fun correctedWordJoinsTheDictionary() {
        runBlocking { app.live.transcript().append(listOf(Segment(0.0, 3.0, "Please call Krati today.", true))) }
        waitFor("Edit")
        screen.onNodeWithText("Edit").performClick()
        screen.onNode(hasSetTextAction()).performTextReplacement("Please call Khyati today.")
        screen.onNodeWithText("Save").performClick()
        waitFor("Please call Khyati today.")
        waitFor("Added to your dictionary: Khyati")
        assertEquals(listOf("Khyati"), app.dictionary.active(app.liveLanguage))
    }

    @Test
    fun wordsAreAddedAndDeletedByHand() {
        screen.onNodeWithText("Dictionary").performClick()
        screen.onNodeWithText("मराठी").performClick()
        screen.onNode(hasSetTextAction()).performTextInput("वानखेडे")
        screen.onNodeWithText("Add").performClick()
        screen.waitUntil(5_000) { app.dictionary.active(Language.MARATHI) == listOf("वानखेडे") }
        screen.onNodeWithContentDescription("Delete वानखेडे").performClick()
        screen.waitUntil(5_000) { app.dictionary.active(Language.MARATHI).isEmpty() }
        screen.waitForIdle()
        screen.onAllNodesWithText("वानखेडे").assertCountEquals(0)
    }
}

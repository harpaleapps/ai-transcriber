package com.aitranscriber.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.aitranscriber.app.data.Segment
import com.aitranscriber.app.work.LivePhase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The buttons stay in reach when the text is longer than the screen. Uses the app's own live transcript. */
@RunWith(AndroidJUnit4::class)
class LiveScreenTest {
    @get:Rule(order = 0) val microphone: GrantPermissionRule = GrantPermissionRule.grant(android.Manifest.permission.RECORD_AUDIO)
    @get:Rule(order = 1) val screen = createAndroidComposeRule<MainActivity>()
    private val live get() = (screen.activity.application as App).live

    @Before
    fun fillTheScreen() = runBlocking {
        live.clear()
        live.transcript().append(List(40) { Segment(it * 20.0, it * 20.0 + 15, "Paragraph $it. " + "Some words. ".repeat(12), true) })
    }

    @After
    fun cleanUp() = runBlocking {
        live.stop()
        live.clear()
    }

    private fun waitFor(text: String) {
        screen.waitUntil(20_000) { runCatching { screen.onNodeWithText(text).assertIsDisplayed() }.isSuccess }
    }

    @Test
    fun startStopAndClearWithALongText() {
        waitFor("Clear")
        waitFor("Start listening")
        screen.onNodeWithText("Start listening").performClick()
        waitFor("Stop")
        screen.onNodeWithText("Clear").assertIsDisplayed()
        screen.onNodeWithText("Stop").performClick()
        screen.waitUntil(20_000) { live.state.value.phase == LivePhase.IDLE }
        waitFor("Start listening")
    }
}

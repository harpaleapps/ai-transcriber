package com.aitranscriber.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aitranscriber.app.App
import com.aitranscriber.app.data.Export
import com.aitranscriber.app.data.Paragraph
import com.aitranscriber.app.data.plainText
import com.aitranscriber.app.work.LivePhase
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@Composable
fun LiveScreen(app: App, withMicrophone: (() -> Unit) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val language by app.language.collectAsStateWithLifecycle()
    val state by app.live.state.collectAsStateWithLifecycle()
    val recording by app.recorder.active.collectAsStateWithLifecycle()
    var paragraphs by remember { mutableStateOf(emptyList<Paragraph>()) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { app.live.transcript().paragraphs.collect { paragraphs = it } }

    val idle = state.phase == LivePhase.IDLE
    val pending = state.open.isNotEmpty() || state.tail.isNotEmpty()

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Live", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            if (paragraphs.isNotEmpty()) {
                IconButton(onClick = {
                    app.say(if (context.copyText(paragraphs.plainText())) "Copied" else "Too long to copy. Save or share it as a file.")
                }) { Icon(AppIcons.Copy, "Copy text") }
                ExportMenu(app) {
                    val now = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date())
                    Export("Live transcript", now, paragraphs, timed = false)
                }
            }
            if (paragraphs.isNotEmpty() || pending) TextButton(onClick = { confirmClear = true }) {
                Icon(Icons.Default.Delete, null)
                Spacer(Modifier.width(4.dp))
                Text("Clear")
            }
        }
        LanguagePicker(language, enabled = idle, onSelect = app::setLanguage, modifier = Modifier.padding(vertical = 4.dp))

        if (paragraphs.isEmpty() && !pending) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (idle) "Tap the microphone and speak ${language.englishName}. The text appears here as you talk."
                    else "Listening. Start speaking.",
                    style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            val list = rememberLazyListState()
            val count = paragraphs.size + if (pending) 1 else 0
            // follow the newest words, unless the reader has scrolled up to something earlier
            var following by remember { mutableStateOf(true) }
            LaunchedEffect(list) {
                snapshotFlow { list.isScrollInProgress to list.canScrollForward }
                    .collect { (scrolling, more) -> if (scrolling) following = !more else if (!more) following = true }
            }
            LaunchedEffect(count, paragraphs.lastOrNull(), state.open, state.tail) {
                if (following && count > 0) list.scrollToItem(count - 1, Int.MAX_VALUE / 2)
            }
            // the weight belongs on a box: SelectionContainer does not pass it on, and the text would push the button away
            Box(Modifier.weight(1f)) { SelectionContainer {
                LazyColumn(
                    Modifier.fillMaxSize(), list, PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    itemsIndexed(paragraphs) { index, paragraph ->
                        Text(paragraph.text, style = TranscriptStyle)
                        // only between sessions: the text is laid out once more when one ends
                        if (idle) EditButton(paragraph.text) { new ->
                            app.scope.launch {
                                if (app.live.edit(index, paragraph.text, new)) app.learn(app.liveLanguage, paragraph.text, new)
                                else app.say("The text has changed. Try again.")
                            }
                        }
                    }
                    if (pending) item {
                        val faint = MaterialTheme.colorScheme.onSurfaceVariant
                        Text(
                            buildAnnotatedString {
                                append(state.open)
                                if (state.open.isNotEmpty() && state.tail.isNotEmpty()) append(' ')
                                withStyle(SpanStyle(color = faint)) { append(state.tail) }
                            },
                            style = TranscriptStyle,
                        )
                    }
                }
            } }
        }

        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val listening = state.phase == LivePhase.LOADING || state.phase == LivePhase.LISTENING
            CaptureButton(
                active = listening,
                enabled = state.phase != LivePhase.FINISHING && recording == null,
                level = { app.live.level.collectAsStateWithLifecycle().value },
                label = if (listening) "Stop" else "Start listening",
                onClick = { if (listening) app.live.stop() else withMicrophone(app::startLive) },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    recording != null -> "Stop the recording to use live text"
                    state.phase == LivePhase.LOADING -> "Getting ready. You can start speaking."
                    state.phase == LivePhase.LISTENING -> "Listening"
                    state.phase == LivePhase.FINISHING -> "Writing the last words"
                    else -> "Ready"
                },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (confirmClear) ConfirmDialog(
        title = "Clear this text?", text = if (idle) "The live transcript is deleted from this phone."
        else "The live transcript is deleted from this phone. Listening goes on.",
        confirm = "Clear",
        onDismiss = { confirmClear = false },
        onConfirm = { scope.launch { app.live.clear() } },
    )
}

/** The button that starts and stops the microphone; the glow around it follows the [level] of the sound. */
@Composable
fun CaptureButton(active: Boolean, enabled: Boolean, level: @Composable () -> Float, label: String, onClick: () -> Unit) {
    val color = if (active) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Box(contentAlignment = Alignment.Center) {
        if (active) {
            val glow by animateFloatAsState(level(), label = "level")
            Box(
                Modifier.matchParentSize().padding(GLOW * (1 - glow.coerceIn(0f, 1f)))
                    .background(color.copy(alpha = 0.22f), CircleShape),
            )
        }
        Button(
            onClick, Modifier.padding(GLOW).height(60.dp).widthIn(min = 180.dp), enabled,
            colors = ButtonDefaults.buttonColors(containerColor = color),
        ) {
            Icon(if (active) AppIcons.Stop else AppIcons.Mic, null, Modifier.size(28.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}

private val GLOW = 14.dp

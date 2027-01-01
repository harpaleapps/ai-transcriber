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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.scale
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
import kotlinx.coroutines.Dispatchers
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
            if (paragraphs.isNotEmpty() && idle) {
                IconButton(onClick = {
                    app.say(if (context.copyText(paragraphs.plainText())) "Copied" else "Too long to copy. Save or share it as a file.")
                }) { Icon(AppIcons.Copy, "Copy text") }
                ExportMenu(app) {
                    val now = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date())
                    Export("Live transcript", now, paragraphs, timed = false)
                }
                IconButton(onClick = { confirmClear = true }) { Icon(Icons.Default.Delete, "Clear text") }
            }
        }
        LanguagePicker(language, enabled = idle, onSelect = app::setLanguage, modifier = Modifier.padding(vertical = 4.dp))

        if (paragraphs.isEmpty() && !pending) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (idle) "Tap the microphone and speak ${language.englishName}. The text appears here as you talk."
                    else "Go ahead, I'm listening.",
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
            SelectionContainer(Modifier.weight(1f)) {
                LazyColumn(
                    Modifier.fillMaxSize(), list, PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(paragraphs) { Text(it.text, style = TranscriptStyle) }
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
            }
        }

        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val listening = state.phase == LivePhase.LOADING || state.phase == LivePhase.LISTENING
            CaptureButton(
                active = listening,
                enabled = state.phase != LivePhase.FINISHING && recording == null,
                level = { app.live.level.collectAsStateWithLifecycle().value },
                label = if (listening) "Stop listening" else "Start listening",
                onClick = { if (listening) app.live.stop() else withMicrophone { app.live.start(language) } },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    recording != null -> "Stop the recording to use live text"
                    state.phase == LivePhase.LOADING -> "Getting ready. You can start speaking."
                    state.phase == LivePhase.LISTENING -> "Listening"
                    state.phase == LivePhase.FINISHING -> "Writing the last words"
                    else -> "Tap to speak"
                },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (confirmClear) ConfirmDialog(
        title = "Clear this text?", text = "The live transcript is deleted from this phone.", confirm = "Clear",
        onDismiss = { confirmClear = false },
        onConfirm = { scope.launch(Dispatchers.IO) { app.live.transcript().clear() } },
    )
}

/** The round button that starts and stops the microphone; the ring around it follows the [level] of the sound. */
@Composable
fun CaptureButton(active: Boolean, enabled: Boolean, level: @Composable () -> Float, label: String, onClick: () -> Unit) {
    val color = if (active) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
        if (active) {
            val size by animateFloatAsState(1f + 0.5f * level(), label = "level")
            Box(Modifier.size(72.dp).scale(size).background(color.copy(alpha = 0.22f), CircleShape))
        }
        FilledIconButton(
            onClick, Modifier.size(72.dp), enabled,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = color),
        ) { Icon(if (active) AppIcons.Stop else AppIcons.Mic, label, Modifier.size(32.dp)) }
    }
}

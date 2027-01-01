package com.aitranscriber.app.ui

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aitranscriber.app.App
import com.aitranscriber.app.data.Export
import com.aitranscriber.app.data.Paragraph
import com.aitranscriber.app.data.Recording
import com.aitranscriber.app.data.Status
import com.aitranscriber.app.data.clock
import com.aitranscriber.app.data.plainText
import com.aitranscriber.app.engine.Language
import com.aitranscriber.app.work.LivePhase
import com.aitranscriber.app.work.Progress
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RecordingsScreen(app: App, withMicrophone: (() -> Unit) -> Unit, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val language by app.language.collectAsStateWithLifecycle()
    val recordings by app.store.recordings.collectAsStateWithLifecycle()
    val active by app.recorder.active.collectAsStateWithLifecycle()
    val live by app.live.state.collectAsStateWithLifecycle()
    val progress by app.queue.progress.collectAsStateWithLifecycle()
    var importing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importing = true
            // the app's scope: copying a long file goes on when this screen is left
            app.scope.launch {
                try {
                    app.store.importAudio(uri, language)
                } catch (e: Exception) {
                    app.say("Import failed: ${e.message ?: "the file could not be read"}")
                } finally {
                    importing = false
                }
            }
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Recordings", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { picker.launch(arrayOf("audio/*", "video/*", "application/ogg")) }, enabled = !importing) {
                Icon(AppIcons.Import, null)
                Spacer(Modifier.width(8.dp))
                Text(if (importing) "Importing" else "Import")
            }
        }
        LanguagePicker(language, enabled = active == null, onSelect = app::setLanguage, modifier = Modifier.padding(vertical = 4.dp))

        val saved = recordings.filter { it.status != Status.RECORDING }
        if (saved.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Record something or import an audio file. It is transcribed in the language chosen above.",
                    style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(saved, key = { it.id }) { recording ->
                    Column(Modifier.fillMaxWidth().clickable { onOpen(recording.id) }.padding(horizontal = 20.dp, vertical = 14.dp)) {
                        Text(recording.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(2.dp))
                        StatusLine(recording, progress)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }

        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            var level by remember { mutableFloatStateOf(0f) }
            var now by remember { mutableLongStateOf(0L) }
            LaunchedEffect(active) {
                while (active != null) {
                    level = app.recorder.level()
                    now = SystemClock.elapsedRealtime()
                    delay(100)
                }
            }
            CaptureButton(
                active = active != null, enabled = live.phase == LivePhase.IDLE, level = { level },
                label = if (active != null) "Stop" else "Record",
                onClick = { if (active != null) app.recorder.stop() else withMicrophone { app.recorder.start(language) } },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                active?.let { "Recording ${clock(maxOf(0, now - it.since) / 1000.0)}" }
                    ?: if (live.phase == LivePhase.IDLE) "Transcribed when you stop" else "Stop live text to record",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusLine(recording: Recording, progress: Progress?) {
    val current = progress?.takeIf { it.id == recording.id }
    val status = when (recording.status) {
        Status.RECORDING -> "Recording"
        Status.QUEUED -> when {
            current == null -> "Waiting to transcribe"
            current.fraction == null -> "Transcribing"
            else -> "Transcribing, ${(current.fraction * 100).toInt()}%"
        }
        Status.FAILED -> recording.error ?: "Transcription failed"
        Status.DONE -> DateUtils.getRelativeTimeSpanString(recording.createdAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    }
    Text(
        listOfNotNull(recording.seconds?.let(::clock), recording.language.englishName, status).joinToString("  ·  "),
        style = MaterialTheme.typography.bodyMedium,
        color = if (recording.status == Status.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (current != null) {
        Spacer(Modifier.height(8.dp))
        if (current.fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator({ current.fraction }, Modifier.fillMaxWidth(), drawStopIndicator = {})
    }
}

@Composable
fun RecordingScreen(app: App, recording: Recording, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val progress by app.queue.progress.collectAsStateWithLifecycle()
    var paragraphs by remember { mutableStateOf(emptyList<Paragraph>()) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var chooseLanguage by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(recording.id, recording.attempt) {
        withContext(Dispatchers.IO) { app.store.transcript(recording) }.paragraphs.collect { paragraphs = it }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Spacer(Modifier.weight(1f))
            if (paragraphs.isNotEmpty()) {
                IconButton(onClick = {
                    app.say(if (context.copyText(paragraphs.plainText())) "Copied" else "Too long to copy. Save or share it as a file.")
                }) { Icon(AppIcons.Copy, "Copy text") }
                ExportMenu(app) {
                    val date = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date(recording.createdAt))
                    val details = listOfNotNull(date, recording.seconds?.let(::clock), recording.language.englishName)
                    Export(recording.title, details.joinToString("  ·  "), paragraphs, timed = true)
                }
            }
            IconButton(onClick = { chooseLanguage = true }) { Icon(Icons.Default.Refresh, "Transcribe again") }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete recording") }
        }
        Box(Modifier.weight(1f)) { SelectionContainer {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item {
                    Text(recording.title, style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(4.dp))
                    StatusLine(recording, progress)
                }
                if (paragraphs.isEmpty() && recording.status == Status.DONE) item {
                    Text("No speech was found in this recording.", style = MaterialTheme.typography.bodyLarge)
                }
                itemsIndexed(paragraphs) { index, paragraph ->
                    Text(clock(paragraph.start), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(paragraph.text, style = TranscriptStyle)
                    // not while text is still being added
                    if (recording.status != Status.QUEUED) EditButton(paragraph.text) { new ->
                        app.scope.launch(Dispatchers.IO) {
                            if (app.store.transcript(recording).edit(index, paragraph.text, new)) app.learn(recording.language, paragraph.text, new)
                            else app.say("The text has changed. Try again.")
                        }
                    }
                }
            }
        } }
    }

    if (confirmDelete) ConfirmDialog(
        title = "Delete this recording?", text = "The audio and its transcript are deleted from this phone.", confirm = "Delete",
        onDismiss = { confirmDelete = false },
        onConfirm = {
            onBack()
            app.scope.launch(Dispatchers.IO) { app.store.delete(recording.id) }
        },
    )
    if (chooseLanguage) AlertDialog(
        onDismissRequest = { chooseLanguage = false },
        title = { Text("Transcribe again in") },
        text = {
            Column {
                Text("This replaces the text, including your corrections. Words in your dictionary are used.")
                Spacer(Modifier.height(8.dp))
                for (language in Language.entries) {
                    val choose = {
                        chooseLanguage = false
                        scope.launch(Dispatchers.IO) { app.queue.restart(recording.id, language) }
                        Unit
                    }
                    Row(Modifier.fillMaxWidth().clickable(onClick = choose), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(language == recording.language, choose)
                        Text(language.label)
                    }
                }
            }
        },
        confirmButton = { TextButton({ chooseLanguage = false }) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = {
        TextButton(onClick = {
            onDismiss()
            onConfirm()
        }) { Text(confirm) }
    },
    dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
)

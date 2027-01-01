package com.aitranscriber.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aitranscriber.app.App
import com.aitranscriber.app.data.Dictionary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun DictionaryScreen(app: App, modifier: Modifier = Modifier) {
    // which list is shown; the language to listen in stays as it is
    var language by rememberSaveable { mutableStateOf(app.language.value) }
    var draft by rememberSaveable { mutableStateOf("") }
    val all by app.dictionary.words.collectAsStateWithLifecycle()
    val words = all[language].orEmpty()

    fun add() {
        val word = draft
        if (word.isBlank()) return
        draft = ""
        app.scope.launch(Dispatchers.IO) { app.dictionary.add(language, listOf(word)) }
    }

    Column(modifier.fillMaxSize()) {
        Text("Dictionary", Modifier.padding(start = 20.dp, top = 8.dp), style = MaterialTheme.typography.headlineMedium)
        LanguagePicker(language, enabled = true, onSelect = { language = it }, modifier = Modifier.padding(vertical = 4.dp))
        Text(
            "Names, places and special terms to listen for in ${language.englishName}. Words you correct in a transcript are added here.",
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Add a word") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions { add() },
            )
            Spacer(Modifier.width(12.dp))
            Button(::add, enabled = draft.isNotBlank()) { Text("Add") }
        }
        if (words.size > Dictionary.LIMIT) Text(
            "Only the newest ${Dictionary.LIMIT} words are used. Delete words you no longer need.",
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
        )
        LazyColumn(Modifier.weight(1f)) {
            items(words, key = { it }) { word ->
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(word, Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    IconButton(onClick = { app.scope.launch(Dispatchers.IO) { app.dictionary.remove(language, word) } }) {
                        Icon(Icons.Default.Delete, "Delete $word", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

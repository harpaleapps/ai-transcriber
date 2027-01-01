package com.aitranscriber.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Opens [text] for correction. [onSave] gets the new text, blank to delete the paragraph. */
@Composable
fun EditButton(text: String, onSave: (String) -> Unit) = DisableSelection {
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    TextButton(onClick = { draft = text }, contentPadding = PaddingValues(0.dp)) {
        Icon(Icons.Default.Edit, null, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Edit")
    }
    draft?.let { current ->
        AlertDialog(
            onDismissRequest = {}, // a tap outside must not lose what was typed
            title = { Text("Correct the text") },
            text = {
                OutlinedTextField(
                    current, onValueChange = { draft = it }, Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    textStyle = TranscriptStyle,
                    supportingText = { Text("Words you correct are added to your dictionary.") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    draft = null
                    if (current.trim() != text) onSave(current)
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { draft = null }) { Text("Cancel") } },
        )
    }
}

package com.aitranscriber.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.aitranscriber.app.App
import com.aitranscriber.app.data.Export
import com.aitranscriber.app.engine.Language
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun LanguagePicker(selected: Language, enabled: Boolean, onSelect: (Language) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (language in Language.entries) {
            FilterChip(
                selected = language == selected,
                onClick = { onSelect(language) },
                enabled = enabled,
                label = { Text(language.label) },
            )
        }
    }
}

/** Text handed to another app goes through a channel limited to about 1 MB; hours of speech can exceed it. */
private const val DIRECT_LIMIT = 100_000

/** False if the text is too long for the clipboard. */
fun Context.copyText(text: String): Boolean {
    if (text.length > DIRECT_LIMIT) return false
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Transcript", text))
    return true
}

/** The share button and its menu: the transcript as a PDF or a text file, saved where the user picks or sent to an app. */
@Composable
fun ExportMenu(app: App, export: () -> Export) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }

    fun run(action: () -> Unit) {
        app.scope.launch(Dispatchers.IO) {
            try {
                action()
            } catch (e: Exception) {
                app.say("Export failed: ${e.message ?: "the file could not be written"}")
            }
        }
    }

    fun save(uri: Uri?, write: Export.(OutputStream) -> Unit) {
        if (uri == null) return
        val content = export()
        run {
            val out = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("the file could not be opened")
            out.use { content.write(it) }
            app.say("Saved")
        }
    }

    fun share(type: String, extension: String, write: Export.(OutputStream) -> Unit) {
        val content = export()
        run {
            val folder = File(app.cacheDir, "shared").apply {
                deleteRecursively()
                mkdirs()
            }
            val file = File(folder, "${content.fileName}.$extension")
            file.outputStream().use { content.write(it) }
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
            val intent = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, content.title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.clipData = ClipData.newRawUri(content.title, uri)
            context.startActivity(Intent.createChooser(intent, null))
        }
    }

    val savePdf = rememberLauncherForActivityResult(CreateDocument("application/pdf")) { save(it, Export::writePdf) }
    val saveText = rememberLauncherForActivityResult(CreateDocument("text/plain")) { save(it, Export::writeText) }

    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.Share, "Save or share") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            @Composable
            fun item(label: String, action: () -> Unit) = DropdownMenuItem(
                text = { Text(label) },
                onClick = {
                    open = false
                    action()
                },
            )
            item("Save as PDF") { savePdf.launch("${export().fileName}.pdf") }
            item("Save as text file") { saveText.launch("${export().fileName}.txt") }
            HorizontalDivider()
            item("Share PDF") { share("application/pdf", "pdf", Export::writePdf) }
            item("Share text file") { share("text/plain", "txt", Export::writeText) }
        }
    }
}

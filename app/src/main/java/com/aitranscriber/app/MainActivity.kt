package com.aitranscriber.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aitranscriber.app.ui.AppIcons
import com.aitranscriber.app.ui.AppTheme
import com.aitranscriber.app.ui.DictionaryScreen
import com.aitranscriber.app.ui.LiveScreen
import com.aitranscriber.app.ui.RecordingScreen
import com.aitranscriber.app.ui.RecordingsScreen
import com.aitranscriber.app.work.WorkService

private enum class Tab(val label: String, val icon: ImageVector) {
    LIVE("Live", AppIcons.Mic),
    RECORDINGS("Recordings", AppIcons.Waveform),
    DICTIONARY("Dictionary", AppIcons.Book),
}

class MainActivity : ComponentActivity() {
    private val app get() = application as App
    private var afterPermission: (() -> Unit)? = null

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasMicrophone()) afterPermission?.invoke()
        else app.say("Allow the microphone for AI Transcriber in Android settings to do this.")
        afterPermission = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { AppTheme { Content() } }
    }

    override fun onStart() {
        super.onStart()
        // transcription left over from last time starts with the app, when a service may not be started yet
        if (app.work.value.active) WorkService.start(this)
    }

    private fun hasMicrophone() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun withMicrophone(action: () -> Unit) {
        if (hasMicrophone()) return action()
        afterPermission = action
        val wanted = mutableListOf(Manifest.permission.RECORD_AUDIO)
        // for the notification with the Stop button; everything works without it
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) wanted += Manifest.permission.POST_NOTIFICATIONS
        permissions.launch(wanted.toTypedArray())
    }

    @Composable
    private fun Content() {
        var tab by rememberSaveable { mutableStateOf(Tab.LIVE) }
        var openId by rememberSaveable { mutableStateOf<String?>(null) }
        val recordings by app.store.recordings.collectAsStateWithLifecycle()
        val open = recordings.firstOrNull { it.id == openId }
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(Unit) { app.messages.collect { snackbar.showSnackbar(it) } }
        BackHandler(open != null) { openId = null }

        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (open == null) NavigationBar {
                    for (item in Tab.entries) NavigationBarItem(
                        selected = item == tab, onClick = { tab = item },
                        icon = { Icon(item.icon, null) }, label = { Text(item.label) },
                    )
                }
            },
        ) { padding ->
            val modifier = Modifier.padding(padding)
            when {
                open != null -> RecordingScreen(app, open, onBack = { openId = null }, modifier)
                tab == Tab.RECORDINGS -> RecordingsScreen(app, ::withMicrophone, onOpen = { openId = it }, modifier)
                tab == Tab.DICTIONARY -> DictionaryScreen(app, modifier)
                else -> LiveScreen(app, ::withMicrophone, modifier)
            }
        }
    }
}

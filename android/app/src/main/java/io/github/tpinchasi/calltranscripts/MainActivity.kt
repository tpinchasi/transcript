package io.github.tpinchasi.calltranscripts

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.tpinchasi.calltranscripts.ui.AppTheme
import io.github.tpinchasi.calltranscripts.ui.HomeScreen
import io.github.tpinchasi.calltranscripts.ui.SettingsScreen
import io.github.tpinchasi.calltranscripts.ui.TranscriptScreen

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_RECORDING_ID = "recording_id"
        const val EXTRA_TRANSCRIBE_PENDING = "transcribe_pending"
    }

    /** Set from notification taps; the UI navigates to it. */
    private val openRecording: MutableState<Long?> = mutableStateOf(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        TranscribeService.createChannels(this)
        NewRecordingJob.schedule(this)
        handleIntent(intent)
        setContent { AppTheme { App(openRecording) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        intent.getLongExtra(EXTRA_RECORDING_ID, -1).takeIf { it >= 0 }?.let { openRecording.value = it }
        if (intent.getBooleanExtra(EXTRA_TRANSCRIBE_PENDING, false)) {
            runCatching { NewRecordingJob.enqueuePending(this) }
        }
    }
}

@Composable
private fun App(openRecording: MutableState<Long?>) {
    var screen by rememberSaveable { mutableStateOf("home") }
    var recordingId by rememberSaveable { mutableStateOf(-1L) }
    openRecording.value?.let {
        recordingId = it
        screen = "transcript"
        openRecording.value = null
    }
    BackHandler(enabled = screen != "home") { screen = "home" }
    when (screen) {
        "settings" -> SettingsScreen(onBack = { screen = "home" })
        "transcript" -> TranscriptScreen(recordingId, onBack = { screen = "home" })
        else -> HomeScreen(
            onOpen = { recordingId = it; screen = "transcript" },
            onSettings = { screen = "settings" },
        )
    }
}

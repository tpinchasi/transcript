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
import io.github.tpinchasi.calltranscripts.ui.ChatScreen
import io.github.tpinchasi.calltranscripts.ui.ChatsScreen
import io.github.tpinchasi.calltranscripts.ui.HomeScreen
import io.github.tpinchasi.calltranscripts.ui.SettingsScreen
import io.github.tpinchasi.calltranscripts.ui.TranscriptScreen

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_RECORDING_ID = "recording_id"
        const val EXTRA_TRANSCRIBE_PENDING = "transcribe_pending"
        const val EXTRA_CHAT = "chat"
    }

    /** Set from notification taps; the UI navigates to it. */
    private val openRecording: MutableState<Long?> = mutableStateOf(null)
    private val openChat: MutableState<String?> = mutableStateOf(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        TranscribeService.createChannels(this)
        NewRecordingJob.schedule(this)
        handleIntent(intent)
        setContent { AppTheme { App(openRecording, openChat) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        intent.getLongExtra(EXTRA_RECORDING_ID, -1).takeIf { it >= 0 }?.let { openRecording.value = it }
        intent.getStringExtra(EXTRA_CHAT)?.let { openChat.value = it }
        if (intent.getBooleanExtra(EXTRA_TRANSCRIBE_PENDING, false)) {
            runCatching { NewRecordingJob.enqueuePending(this) }
        }
    }
}

@Composable
private fun App(openRecording: MutableState<Long?>, openChat: MutableState<String?>) {
    var screen by rememberSaveable { mutableStateOf("home") }
    var recordingId by rememberSaveable { mutableStateOf(-1L) }
    var chat by rememberSaveable { mutableStateOf("") }
    openRecording.value?.let {
        recordingId = it
        screen = "transcript"
        openRecording.value = null
    }
    openChat.value?.let {
        chat = it
        screen = "chat"
        openChat.value = null
    }
    BackHandler(enabled = screen != "home") { screen = if (screen == "chat") "chats" else "home" }
    when (screen) {
        "settings" -> SettingsScreen(onBack = { screen = "home" })
        "transcript" -> TranscriptScreen(recordingId, onBack = { screen = "home" })
        "chats" -> ChatsScreen(onOpen = { chat = it; screen = "chat" }, onBack = { screen = "home" })
        "chat" -> ChatScreen(chat, onBack = { screen = "chats" })
        else -> HomeScreen(
            onOpen = { recordingId = it; screen = "transcript" },
            onSettings = { screen = "settings" },
            onWhatsApp = { screen = "chats" },
        )
    }
}

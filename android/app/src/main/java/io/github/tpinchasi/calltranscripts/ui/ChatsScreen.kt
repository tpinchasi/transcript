package io.github.tpinchasi.calltranscripts.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.tpinchasi.calltranscripts.Chat
import io.github.tpinchasi.calltranscripts.ChatSummaryJob
import io.github.tpinchasi.calltranscripts.Chats
import io.github.tpinchasi.calltranscripts.Jobs
import io.github.tpinchasi.calltranscripts.Models
import io.github.tpinchasi.calltranscripts.Settings
import io.github.tpinchasi.calltranscripts.TranscribeService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** WhatsApp chats: the ones followed (WhatsAppListener saves their
 *  messages), and recent ones to follow. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatsScreen(onOpen: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var resumeCount by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumeCount++
        onPauseOrDispose { }
    }
    val changes by Jobs.changes.collectAsState()
    val running by Jobs.running.collectAsState()
    var settings by remember { mutableStateOf(Settings.load(context)) }
    var chats by remember { mutableStateOf<Map<String, Chat>>(emptyMap()) }
    var seen by remember { mutableStateOf<List<String>>(emptyList()) }
    var groups by remember { mutableStateOf<Set<String>>(emptySet()) }
    var listening by remember { mutableStateOf(true) }
    var filesAccess by remember { mutableStateOf(true) }
    LaunchedEffect(resumeCount, changes) {
        settings = Settings.load(context)
        listening = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
        filesAccess = Chats.canReadVoiceFiles()
        withContext(Dispatchers.IO) {
            chats = Chats.all(context).associateBy { it.name }
            seen = Chats.seen(context)
            groups = (seen + settings.autoContacts.keys).filter { Chats.isGroup(context, it) }.toSet()
        }
    }
    val summaryReady = remember(resumeCount) { Models.summaryModelFile(context) != null }
    fun follow(name: String, on: Boolean) {
        settings = settings.withContact(name, on)
        Settings.save(context, settings)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("WhatsApp summaries") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!listening) item {
                SetupItem(
                    "Allow notification access, so the app can save messages from the chats you follow. " +
                        "If it's greyed out: App info → ⋮ → Allow restricted settings, then try again.",
                    "Allow",
                ) { context.startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            }
            if (!filesAccess) item {
                SetupItem("Allow \"All files access\", to transcribe voice messages (WhatsApp saves them as files)", "Allow") {
                    context.startActivity(
                        Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")),
                    )
                }
            }
            if (!summaryReady) item {
                Text(
                    "To get summaries and tasks, download the summary model in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            item {
                Text(
                    "Your contacts are the same as for calls (☆ there): their calls are transcribed and their WhatsApp " +
                        "messages saved as the notifications arrive, with voice messages transcribed. Not saved: " +
                        "messages that arrive while the chat is open on the phone, muted chats, and replies you type in WhatsApp.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Summarize automatically", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${ChatSummaryJob.QUIET_MS / 60_000} minutes after a contact's last message: everything since " +
                                "their last summary, voice messages included.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.whatsAppAutoSummary,
                        enabled = summaryReady,
                        onCheckedChange = { on ->
                            settings = settings.copy(whatsAppAutoSummary = on)
                            Settings.save(context, settings)
                        },
                    )
                }
            }
            running?.takeIf { it.recordingId == Jobs.CHAT }?.let { job ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(job.title, style = MaterialTheme.typography.titleSmall)
                            Text(job.stage, style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(progress = { job.fraction }, Modifier.fillMaxWidth())
                            TextButton(onClick = { TranscribeService.cancel(context) }) { Text("Cancel") }
                        }
                    }
                }
            }
            item { Text("Your contacts", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
            if (settings.autoContacts.isEmpty()) item {
                Text(
                    "No one yet. Chats appear under Recent as their messages arrive; or add one by name below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val followed = settings.autoContacts.keys.sortedByDescending { chats[it]?.messages?.lastOrNull()?.time ?: (settings.autoContacts[it]!! * 1000) }
            items(followed, key = { it }) { name ->
                ChatRow(name, chats[name], (settings.autoContacts[name] ?: 0) * 1000, group = name in groups, onOpen = { onOpen(name) })
            }
            item { AddByName { follow(it, true) } }
            val others = seen.filter { it !in settings.autoContacts }
            if (others.isNotEmpty()) {
                item {
                    Column(Modifier.padding(top = 8.dp)) {
                        Text("Recent", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Contacts and 👥 groups, from WhatsApp notifications: a group shows up here after a message " +
                                "from it. Muted chats send no notifications, so they don't — unmute one to add it, " +
                                "then turn on \"Hide its WhatsApp notifications\" on its page. Only the names are kept " +
                                "until you add one.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(others, key = { "seen:$it" }) { name ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text((if (name in groups) "👥 " else "") + name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = { follow(name, true) }) { Text("Add") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatRow(name: String, chat: Chat?, since: Long, group: Boolean, onOpen: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column(Modifier.padding(16.dp)) {
            Text(
                (if (group) "👥 " else "") + name,
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val messages = chat?.messages.orEmpty()
            val last = messages.lastOrNull()
            Text(
                if (last == null) "Following since ${formatMillis(since)} · no messages yet"
                else "${messages.size} messages · last ${formatMillis(last.time)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val open = chat?.tasks?.count { !it.done } ?: 0
            if (open > 0) {
                Text(
                    if (open == 1) "1 open task" else "$open open tasks",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun AddByName(onAdd: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            name, { name = it },
            label = { Text("Contact or group name, as in WhatsApp") },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        OutlinedButton(enabled = name.isNotBlank(), onClick = { onAdd(name.trim()); name = "" }) { Text("Add") }
    }
}

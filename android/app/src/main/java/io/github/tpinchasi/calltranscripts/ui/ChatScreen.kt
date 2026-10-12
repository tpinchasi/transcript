package io.github.tpinchasi.calltranscripts.ui

import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.calltranscripts.Chat
import io.github.tpinchasi.calltranscripts.ChatMessage
import io.github.tpinchasi.calltranscripts.MediaNote
import io.github.tpinchasi.calltranscripts.ChatSummaryJob
import io.github.tpinchasi.calltranscripts.ChatTask
import io.github.tpinchasi.calltranscripts.Chats
import io.github.tpinchasi.calltranscripts.ContactProfile
import io.github.tpinchasi.calltranscripts.Profiles
import io.github.tpinchasi.calltranscripts.Jobs
import io.github.tpinchasi.calltranscripts.Models
import io.github.tpinchasi.calltranscripts.Settings
import io.github.tpinchasi.calltranscripts.TranscribeService
import io.github.tpinchasi.calltranscripts.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId

fun formatMillis(t: Long): String =
    Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDateTime().format(dateFormat)

fun formatDay(t: Long): String =
    Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
        .format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))

/** Which messages to show and summarize. */
private enum class Period(val label: String) {
    NEW("New"), DAY("24 hours"), WEEK("7 days"), ALL("All");

    fun since(chat: Chat): Long = when (this) {
        NEW -> chat.watermark + 1
        DAY -> System.currentTimeMillis() - 24 * 3600_000L
        WEEK -> System.currentTimeMillis() - 7 * 24 * 3600_000L
        ALL -> 0
    }
}

/** One followed WhatsApp chat: its summary, tasks and saved messages. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(name: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val changes by Jobs.changes.collectAsState()
    val running by Jobs.running.collectAsState()
    val queued by Jobs.chats.collectAsState()
    var chat by remember { mutableStateOf<Chat?>(null) }
    LaunchedEffect(name, changes) { chat = withContext(Dispatchers.IO) { Chats.load(context, name) } }
    var following by remember(name) { mutableStateOf(name in Settings.load(context).autoContacts) }
    var confirmDelete by remember { mutableStateOf(false) }
    var profile by remember(name) { mutableStateOf(Profiles.load(context, name)) }
    var editing by remember { mutableStateOf(false) }
    var period by rememberSaveable(name) { mutableStateOf<Period?>(null) }
    val summaryReady = remember(changes) { Models.summaryModelFile(context) != null }
    val autoSummary = remember(changes) { Settings.load(context).whatsAppAutoSummary }

    // Voice message player: the file playing, if any.
    var playing by remember { mutableStateOf<String?>(null) }
    val player = remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(Unit) { onDispose { player.value?.release() } }
    fun play(file: String) {
        player.value?.release()
        player.value = null
        if (playing == file) {
            playing = null
            return
        }
        val mp = runCatching { MediaPlayer().apply { setDataSource(File(Chats.voiceDir(context), file).path); prepare(); start() } }.getOrNull()
        mp?.setOnCompletionListener { playing = null }
        player.value = mp
        playing = mp?.let { file }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = {
                        following = !following
                        Settings.save(context, Settings.load(context).withContact(name, following))
                    }) {
                        Icon(
                            if (following) Icons.Default.Star else Icons.Default.StarBorder,
                            if (following) "Remove $name from your contacts" else "Add $name to your contacts",
                        )
                    }
                    if (chat != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete") }
                },
            )
        },
    ) { padding ->
        val c = chat
        if (c == null || c.messages.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                ProfileCard(name, profile) { editing = true }
                // Before any messages too: it's set up before they come.
                if (following) QuietRow(name, group = c?.group == true || Chats.isGroup(context, name))
                // Reminders from calls, before any messages were saved.
                if (c != null && c.tasks.isNotEmpty()) {
                    RemindersCard(c.tasks, LayoutDirection.Ltr, onDone = { t, done -> Chats.setTask(context, name, t, done); Jobs.changes.value++ })
                }
                Text(
                    if (following) "No messages saved yet. Messages from $name are saved as their notifications arrive."
                    else "$name isn't one of your contacts: tap ☆ to save their messages (and transcribe their calls) from now on.",
                )
            }
            return@Scaffold
        }
        val newCount = c.unsummarized.size
        val p = period ?: if (c.summary != null && newCount > 0) Period.NEW else Period.ALL
        val since = p.since(c)
        val messages = c.messages.filter { it.time >= since }
        val busy = running?.takeIf { it.chat == name }
        val isQueued = queued.any { it.chat == name }
        val direction = remember(c) { if (Chats.isHebrew(c.messages)) LayoutDirection.Rtl else LayoutDirection.Ltr }

        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { ProfileCard(name, profile) { editing = true } }
            item { QuietRow(name, group = c.group) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Period.entries.filter { it != Period.NEW || c.summary != null }.forEach { option ->
                            FilterChip(selected = option == p, onClick = { period = option }, label = { Text(option.label) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val voices = messages.count { it.voice != null }
                        Text(
                            "${messages.size} messages" + if (voices > 0) " · $voices voice" else "",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            enabled = messages.isNotEmpty() && busy == null && !isQueued && summaryReady,
                            onClick = { TranscribeService.chat(context, name, since) },
                        ) { Text("Summarize") }
                    }
                }
            }
            if (newCount > 0 && busy == null && !isQueued && summaryReady && autoSummary) item {
                Text(
                    "$newCount new since the last summary: summarized automatically " +
                        "${ChatSummaryJob.QUIET_MS / 60_000} minutes after the last message.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item { SummaryCard(c, direction, busy, isQueued, summaryReady) }
            if (c.tasks.isNotEmpty()) item {
                RemindersCard(c.tasks, direction, onDone = { t, done -> Chats.setTask(context, name, t, done); Jobs.changes.value++ })
            }
            item { Text("Messages", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
            items(messages.asReversed()) { m ->
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    MessageView(m, playing = playing != null && playing == m.voice?.file, onPlay = ::play)
                }
                HorizontalDivider(Modifier.padding(top = 8.dp))
            }
        }
    }

    if (editing) {
        ProfileDialog(name, profile, onDismiss = { editing = false }) {
            Profiles.save(context, name, it)
            profile = it
            editing = false
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete $name?") },
            text = { Text("Deletes the saved messages, voice messages, summary and tasks. Stays in your contacts unless you tap ☆.") },
            confirmButton = {
                TextButton(onClick = {
                    Chats.delete(context, name)
                    confirmDelete = false
                    Jobs.changes.value++
                    onBack()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SummaryCard(c: Chat, direction: LayoutDirection, progress: Jobs.Running?, queued: Boolean, modelReady: Boolean) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Summaries", style = MaterialTheme.typography.titleSmall)
            when {
                progress != null -> {
                    Text(progress.stage, style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(progress = { progress.fraction }, Modifier.fillMaxWidth())
                }
                queued -> Text("Waiting…", style = MaterialTheme.typography.bodySmall)
            }
            // Newest first: one per burst of messages.
            var showAll by remember { mutableStateOf(false) }
            val shown = c.summaries.asReversed().let { if (showAll) it else it.take(3) }
            shown.forEachIndexed { i, s ->
                if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text(
                    "${formatMillis(s.from)} – ${formatMillis(s.to)} · ${s.messages} messages",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        summaryLines(s.text).forEach { line ->
                            Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                Text(
                    "Written on the phone by ${s.model} in ${s.ms / 1000}s" +
                        (if (s.loadMs > 0) " (${s.loadMs / 1000}s of it loading the model)" else " (model already loaded)") +
                        " — a small model: check important details against the messages.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (c.summaries.size > shown.size) {
                TextButton(onClick = { showAll = true }) { Text("Show ${c.summaries.size - shown.size} older") }
            }
            when {
                progress != null || queued || c.summaries.isNotEmpty() -> {}
                !modelReady -> Text(
                    "To get summaries, download the summary model in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Text("No summary yet: pick the messages above and tap Summarize.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Open tasks first; ticked-off ones below, struck through. */
@Composable
fun RemindersCard(tasks: List<ChatTask>, direction: LayoutDirection, onDone: (ChatTask, Boolean?) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text("Reminders", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 14.dp))
            val now = System.currentTimeMillis()
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                // Open ones by when they're due (undated last), then the ticked-off ones.
                tasks.sortedWith(compareBy({ it.done }, { it.due ?: Long.MAX_VALUE })).forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(t.done, { onDone(t, it) })
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (t.who.isNotEmpty()) "${t.who}: ${t.what}" else t.what,
                                style = MaterialTheme.typography.bodyMedium,
                                textDecoration = if (t.done) TextDecoration.LineThrough else null,
                                color = if (t.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            )
                            if (t.source.startsWith("call:")) {
                                Text(
                                    "📞 From a call · ${formatMillis(t.from)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (t.at != null) {
                                // An event: when it is (reminded of that morning, or the evening before).
                                Text(
                                    "📅 " + (if (t.timed) formatMillis(t.at) else formatDay(t.at)) + if (!t.done && t.at < now) " · past" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else t.due?.let { due ->
                                Text(
                                    "⏰ " + formatMillis(due) + if (!t.done && due < now) " · overdue" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (!t.done && due < now) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        IconButton(onClick = { onDone(t, null) }) {
                            Icon(Icons.Default.Close, "Remove", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageView(m: ChatMessage, playing: Boolean, onPlay: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(m.sender ?: "You", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(8.dp))
            Text(formatMillis(m.time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        m.media?.let {
            MediaView(it)
            return@Column
        }
        val v = m.voice
        if (v == null) {
            Text(m.text, style = MaterialTheme.typography.bodyLarge)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "🎤 Voice message" + (v.seconds?.let { " (${formatTime(it.toDouble())})" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            v.file?.let { f ->
                IconButton(onClick = { onPlay(f) }) {
                    Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, if (playing) "Stop" else "Play")
                }
            }
        }
        when {
            v.transcript != null -> Text(v.transcript, style = MaterialTheme.typography.bodyLarge)
            v.error != null -> Text(v.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            v.file == null && !Chats.canReadVoiceFiles() -> Text(
                "Allow \"All files access\" (on the previous screen) to transcribe voice messages.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            v.file == null -> Text(
                "Waiting for WhatsApp to download it.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> Text(
                "Not transcribed yet: Summarize transcribes it.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** What the user told the app about the contact (ContactProfile). */
@Composable
fun ProfileCard(name: String, p: ContactProfile, onEdit: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("About $name", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onEdit) { Text(if (p.isEmpty) "Add" else "Edit") }
            }
            if (p.isEmpty) {
                Text(
                    "Tell the app who $name is, what their summaries should cover, and what to remind you about.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            listOf("Who" to p.about, "Summaries" to p.focus, "Remind me about" to p.remind).filter { it.second.isNotBlank() }.forEach { (label, text) ->
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
fun ProfileDialog(name: String, p: ContactProfile, onDismiss: () -> Unit, onSave: (ContactProfile) -> Unit) {
    var about by remember { mutableStateOf(p.about) }
    var focus by remember { mutableStateOf(p.focus) }
    var remind by remember { mutableStateOf(p.remind) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("About $name") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    OutlinedTextField(
                        about, { about = it }, Modifier.fillMaxWidth(), minLines = 2,
                        label = { Text("Who is $name?") },
                        placeholder = { Text("My accountant; handles the company's taxes and VAT reports") },
                    )
                }
                item {
                    OutlinedTextField(
                        focus, { focus = it }, Modifier.fillMaxWidth(), minLines = 2,
                        label = { Text("What should summaries cover?") },
                        placeholder = { Text("Only money matters, documents and deadlines; skip small talk") },
                    )
                }
                item {
                    OutlinedTextField(
                        remind, { remind = it }, Modifier.fillMaxWidth(), minLines = 2,
                        label = { Text("What should I be reminded about?") },
                        placeholder = { Text("Payments I need to make, and documents they ask me to send") },
                    )
                }
                item {
                    Text(
                        "Used for the next summaries (in any language). Leave empty for the defaults.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(ContactProfile(about, focus, remind)) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A picture (a small preview) or document, and what was read in it. */
@Composable
private fun MediaView(d: MediaNote) {
    val context = LocalContext.current
    val file = d.file?.let { File(Chats.mediaDir(context), it) }
    if (d.isImage) {
        val preview = remember(file) { file?.let { previewOf(it) } }
        preview?.let {
            Image(
                it.asImageBitmap(), "Picture",
                Modifier.padding(vertical = 4.dp).size(width = 200.dp, height = 200.dp * it.height / it.width.coerceAtLeast(1))
                    .clip(RoundedCornerShape(8.dp)),
            )
        } ?: Text("📷 Picture", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        d.name?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }  // the caption
    } else {
        Text("📄 " + (d.name ?: "Document"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val small = MaterialTheme.typography.bodySmall
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    when {
        d.text != null -> Text(d.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
        d.error != null -> Text(d.error, style = small, color = MaterialTheme.colorScheme.error)
        d.file == null && !Chats.canReadVoiceFiles() -> Text("Allow \"All files access\" (on the previous screen) to read pictures and documents.", style = small, color = dim)
        d.file == null -> Text("Waiting for WhatsApp to download it.", style = small, color = dim)
        Models.visionModelFile(context) == null -> Text("To read it, download \"Gemma 4 E4B — pictures\" in Settings.", style = small, color = dim)
        else -> Text("Not read yet: Summarize reads it.", style = small, color = dim)
    }
}

/** A picture scaled down to about 400px, for the preview. */
private fun previewOf(f: File): android.graphics.Bitmap? = runCatching {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(f.path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 400) sample *= 2
    android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

/** Following a chat without its WhatsApp notifications (Settings.quietChats). */
@Composable
private fun QuietRow(name: String, group: Boolean) {
    val context = LocalContext.current
    var quiet by remember(name) { mutableStateOf(name in Settings.load(context).quietChats) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Hide its WhatsApp notifications", style = MaterialTheme.typography.titleSmall)
            Text(
                "Messages are still saved, and the notification is taken away — like muting " +
                    (if (group) "the group" else "the chat") + " in WhatsApp. (Muting it in WhatsApp itself stops its " +
                    "notifications, so nothing could be saved.)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = quiet, onCheckedChange = { on ->
            quiet = on
            val s = Settings.load(context)
            Settings.save(context, s.copy(quietChats = if (on) s.quietChats + name else s.quietChats - name))
        })
    }
}

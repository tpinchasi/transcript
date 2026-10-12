package io.github.tpinchasi.calltranscripts.ui

import android.content.Intent
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.calltranscripts.Chats
import io.github.tpinchasi.calltranscripts.Jobs
import io.github.tpinchasi.calltranscripts.Profiles
import io.github.tpinchasi.calltranscripts.Models
import io.github.tpinchasi.calltranscripts.Recording
import io.github.tpinchasi.calltranscripts.Recordings
import io.github.tpinchasi.calltranscripts.Segment
import io.github.tpinchasi.calltranscripts.Settings
import io.github.tpinchasi.calltranscripts.Store
import io.github.tpinchasi.calltranscripts.Transcript
import io.github.tpinchasi.calltranscripts.TranscribeService
import io.github.tpinchasi.calltranscripts.Voice
import io.github.tpinchasi.calltranscripts.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Consecutive segments by one speaker; `first` indexes transcript.segments. */
private data class Turn(val speaker: Int?, val first: Int, val segments: List<Segment>)

private fun turns(t: Transcript): List<Turn> {
    val out = mutableListOf<Turn>()
    t.segments.forEachIndexed { i, s ->
        val last = out.lastOrNull()
        if (last != null && t.speakers.isNotEmpty() && last.speaker == s.speaker) {
            out[out.size - 1] = last.copy(segments = last.segments + s)
        } else {
            out += Turn(s.speaker, i, listOf(s))
        }
    }
    return out
}

private fun isRtl(t: Transcript): Boolean {
    val text = t.segments.joinToString(" ") { it.text }
    return text.count { it in '֐'..'ࣿ' } > text.count { it.isLetter() && it < 'ɐ' }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranscriptScreen(recordingId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val changes by Jobs.changes.collectAsState()
    val running by Jobs.running.collectAsState()
    val summaryQueued by Jobs.summaryOnly.collectAsState()
    var recording by remember { mutableStateOf<Recording?>(null) }
    var transcript by remember { mutableStateOf<Transcript?>(null) }
    LaunchedEffect(recordingId, changes) {
        recording = Recordings.get(context, recordingId)
        transcript = recording?.let { Store.load(context, it) }
    }
    val r = recording
    val t = transcript

    // Player
    val player = remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableDoubleStateOf(0.0) }
    DisposableEffect(r?.uri) {
        val mp = r?.let { runCatching { MediaPlayer.create(context, it.uri) }.getOrNull() }
        mp?.setOnCompletionListener { playing = false }
        player.value = mp
        onDispose { mp?.release(); player.value = null; playing = false }
    }
    LaunchedEffect(playing) {
        while (playing) {
            position = (player.value?.currentPosition ?: 0) / 1000.0
            delay(200)
        }
    }
    fun seek(sec: Double) {
        val mp = player.value ?: return
        mp.seekTo((sec * 1000).toInt())
        position = sec
        if (!mp.isPlaying) mp.start()
        playing = true
    }

    var renaming by remember { mutableStateOf<Int?>(null) }
    // The contact as in the user's contacts: their About text and reminders.
    val contact = remember(r) { r?.let { rec -> rec.contact?.let { Settings.load(context).contactFor(it) ?: it } ?: rec.title } ?: "" }
    var profile by remember(contact) { mutableStateOf(Profiles.load(context, contact)) }
    var editingProfile by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var follow by remember { mutableStateOf(true) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(r?.title ?: "", maxLines = 1)
                        r?.let { Text(it.time.format(dateFormat), style = MaterialTheme.typography.bodySmall) }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    // Your contacts: always transcribe their calls, save their WhatsApp messages.
                    r?.contact?.let { c ->
                        var marked by remember(c) { mutableStateOf(c in Settings.load(context).autoContacts) }
                        IconButton(onClick = {
                            marked = !marked
                            Settings.save(context, Settings.load(context).withContact(c, marked))
                        }) {
                            Icon(
                                if (marked) Icons.Default.Star else Icons.Default.StarBorder,
                                if (marked) "Remove $c from your contacts" else "Add $c to your contacts",
                            )
                        }
                    }
                    if (t != null && r != null) {
                        IconButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, r.title)
                                .putExtra(Intent.EXTRA_TEXT, t.toText())
                            context.startActivity(Intent.createChooser(send, "Share transcript"))
                        }) { Icon(Icons.Default.Share, "Share") }
                        IconButton(onClick = { TranscribeService.enqueue(context, listOf(r.id)) }) {
                            Icon(Icons.Default.Refresh, "Transcribe again with current settings")
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (r == null || t == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(if (r == null) "Recording not found" else "Not transcribed yet")
            }
            return@Scaffold
        }
        val turnList = remember(t) { turns(t) }
        val direction = remember(t) { if (isRtl(t)) LayoutDirection.Rtl else LayoutDirection.Ltr }
        val starts = remember(t) { t.segments.map { it.start } }
        val current = starts.indexOfLast { it <= position + 0.05 }.takeIf { position > 0 } ?: -1
        val listState = rememberLazyListState()
        val currentTurn = turnList.indexOfLast { it.first <= current }
        LaunchedEffect(currentTurn) {
            if (follow && playing && currentTurn >= 0) {
                val visible = listState.layoutInfo.visibleItemsInfo.map { it.index }
                // +1: the header item comes first.
                if (currentTurn + 1 !in visible.drop(1).dropLast(1)) listState.animateScrollToItem(currentTurn + 1)
            }
        }

        Column(Modifier.fillMaxSize().padding(padding)) {
            // Player bar
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledIconButton(onClick = {
                    val mp = player.value ?: return@FilledIconButton
                    if (mp.isPlaying) { mp.pause(); playing = false } else { mp.start(); playing = true }
                }) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play") }
                Slider(
                    value = position.toFloat(),
                    onValueChange = { position = it.toDouble() },
                    onValueChangeFinished = { player.value?.seekTo((position * 1000).toInt()) },
                    valueRange = 0f..t.duration.toFloat().coerceAtLeast(1f),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Text("${formatTime(position)} / ${formatTime(t.duration)}", style = MaterialTheme.typography.labelSmall)
            }
            HorizontalDivider()
            LazyColumn(state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
                // One item (the list's scrolling counts on it): the summary,
                // this call's reminders, and what the user said about the contact.
                item {
                    val busy = running?.takeIf { it.recordingId == r.id }
                    SummaryCard(
                        t,
                        direction,
                        progress = busy?.takeIf { it.stage.startsWith("Summar") || it.stage.startsWith("Combin") || it.stage.startsWith("Loading summary") },
                        queued = r.id in summaryQueued,
                        modelReady = remember(changes) { Models.summaryModelFile(context) != null },
                        onSummarize = { TranscribeService.summarize(context, listOf(r.id)) },
                    )
                    val reminders = remember(contact, changes) {
                        Chats.load(context, contact)?.tasks?.filter { it.source == Chats.callSource(r) }.orEmpty()
                    }
                    if (reminders.isNotEmpty()) {
                        RemindersCard(reminders, direction) { task, done ->
                            Chats.setTask(context, contact, task, done)
                            Jobs.changes.value++
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    ProfileCard(contact, profile) { editingProfile = true }
                    Spacer(Modifier.height(12.dp))
                }
                item { Header(t, follow, { follow = it }, onRename = { renaming = it }) }
                itemsIndexed(turnList) { _, turn ->
                    // Hebrew transcripts lay out right-to-left: speaker bar and name on the right.
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        TurnView(t, turn, current, onSeek = ::seek, onRename = { renaming = it })
                    }
                }
            }
        }

        if (editingProfile) {
            ProfileDialog(contact, profile, onDismiss = { editingProfile = false }) {
                Profiles.save(context, contact, it)
                profile = it
                editingProfile = false
            }
        }

        renaming?.let { i ->
            var name by remember(i) { mutableStateOf(t.speakers[i]) }
            var learning by remember(i) { mutableStateOf(false) }
            val owner = remember(i) { Voice.load(context).name }
            // "This is me": names this speaker after the owner (and the other
            // after the contact), and remembers this voice as the owner's.
            val myName = owner.ifBlank { name.trim().takeIf { it.isNotEmpty() && it != "Speaker ${i + 1}" } ?: "" }
            fun thisIsMe() {
                learning = true
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        if (owner.isBlank()) Voice.setName(context, myName)
                        val withVoices = Voice.withVoices(context, t, r)
                        withVoices.voices?.getOrNull(i)?.let { Voice.addSample(context, it) }
                        Voice.named(withVoices, i, myName, r, force = true).also { Store.save(context, r, it) }
                    }
                    transcript = updated
                    renaming = null
                    Jobs.changes.value++
                }
            }
            AlertDialog(
                onDismissRequest = { if (!learning) renaming = null },
                title = { Text("Rename ${t.speakers[i]}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(name, { name = it }, singleLine = true, enabled = !learning)
                        OutlinedButton(enabled = !learning && myName.isNotEmpty(), onClick = ::thisIsMe) {
                            Text(if (myName.isNotEmpty()) "This is me ($myName)" else "This is me")
                        }
                        Text(
                            when {
                                learning -> "Learning your voice…"
                                myName.isEmpty() -> "To use \"This is me\", type your name above first."
                                else -> "Labels you and the contact in this call, and teaches the app your voice."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(enabled = name.isNotBlank() && !learning, onClick = {
                        val updated = t.copy(speakers = t.speakers.toMutableList().also { it[i] = name.trim() })
                        Store.save(context, r, updated)
                        transcript = updated
                        renaming = null
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
            )
        }
    }
}

@Composable
private fun SummaryCard(
    t: Transcript,
    direction: LayoutDirection,
    progress: Jobs.Running?,
    queued: Boolean,
    modelReady: Boolean,
    onSummarize: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Summary", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                when {
                    progress != null || queued -> {}
                    modelReady -> TextButton(onClick = onSummarize) {
                        Text(if (t.summary == null) "Summarize" else "Summarize again")
                    }
                }
            }
            when {
                progress != null -> {
                    Text(progress.stage, style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(progress = { progress.fraction }, Modifier.fillMaxWidth())
                }
                queued -> Text("Waiting…", style = MaterialTheme.typography.bodySmall)
                t.summary != null -> {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            summaryLines(t.summary.text).forEach { line ->
                                Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                    Text(
                        "Written on the phone by ${t.summary.model} in ${t.summary.ms / 1000}s — " +
                            "a small model: check important details against the transcript.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                !modelReady -> Text(
                    "To get summaries, download the summary model in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Text("No summary yet.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Renders the model's light markdown: **bold** spans, "*"/"-" bullets. */
fun summaryLines(text: String): List<AnnotatedString> =
    text.lines().map { it.trimEnd() }.filter { it.isNotBlank() }.map { raw ->
        val line = raw.trimStart().let {
            if (it.startsWith("* ") || it.startsWith("- ")) "•  " + it.drop(2).trimStart() else it
        }
        buildAnnotatedString {
            val parts = line.split("**")
            parts.forEachIndexed { i, part ->
                if (i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part) } else append(part)
            }
        }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(t: Transcript, follow: Boolean, onFollow: (Boolean) -> Unit, onRename: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        t.timings?.let { tm ->
            val total = tm.total
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (tm.afterCallMs > 0) {
                            "Transcribed during the call — ready ${formatTime(tm.afterCallMs / 1000.0)} after it ended " +
                                "(${formatTime(t.duration)} call)"
                        } else {
                            "Transcribed in ${formatTime(total / 1000.0)} for ${formatTime(t.duration)} of audio " +
                                "(%.2f× real time)".format(total / 1000.0 / t.duration.coerceAtLeast(0.1))
                        },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    val small = MaterialTheme.typography.bodySmall
                    Text("Decode ${tm.decodeMs / 1000.0}s · speech-to-text ${tm.transcribeMs / 1000.0}s · speakers ${tm.diarizeMs / 1000.0}s", style = small)
                    Text("Model ${t.model} · ${tm.threads} threads", style = small)
                    Text("${tm.device} · ${tm.cpu}", style = small)
                }
            }
        }
        t.warning?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (t.speakers.isNotEmpty()) {
            val talk = DoubleArray(t.speakers.size)
            t.segments.forEach { s -> s.speaker?.let { talk[it] += s.end - s.start } }
            val total = talk.sum().coerceAtLeast(0.001)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                t.speakers.forEachIndexed { i, name ->
                    Row(
                        Modifier.clip(RoundedCornerShape(8.dp)).clickable { onRename(i) }.padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(speakerColor(i)))
                        Spacer(Modifier.width(6.dp))
                        Text(name, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(6.dp))
                        Text("${(100 * talk[i] / total).toInt()}%", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text("Tap a name to rename · tap a line to play from there",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onFollow(!follow) }) {
            Checkbox(follow, onFollow)
            Text("Follow playback", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun TurnView(t: Transcript, turn: Turn, current: Int, onSeek: (Double) -> Unit, onRename: (Int) -> Unit) {
    val color = turn.speaker?.let { speakerColor(it) } ?: MaterialTheme.colorScheme.outlineVariant
    Row(Modifier.padding(vertical = 8.dp).height(IntrinsicSize.Min)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(color))
        Column(Modifier.padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                turn.speaker?.let { spk ->
                    Text(
                        t.speakers[spk],
                        color = color,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f))
                            .clickable { onRename(spk) }.padding(horizontal = 10.dp, vertical = 2.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    formatTime(turn.segments.first().start),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clickable { onSeek(turn.segments.first().start) },
                )
            }
            turn.segments.forEachIndexed { k, s ->
                val now = turn.first + k == current
                Text(
                    s.text,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp).clip(RoundedCornerShape(4.dp))
                        .background(if (now) color.copy(alpha = 0.22f) else Color.Transparent)
                        .clickable { onSeek(s.start) }.padding(horizontal = 2.dp),
                )
            }
        }
    }
}

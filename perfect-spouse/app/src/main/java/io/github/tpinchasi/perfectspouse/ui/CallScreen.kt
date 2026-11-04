package io.github.tpinchasi.perfectspouse.ui

import android.content.Intent
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.ChatTask
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.PersonNote
import io.github.tpinchasi.perfectspouse.Recording
import io.github.tpinchasi.perfectspouse.Recordings
import io.github.tpinchasi.perfectspouse.Segment
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.Store
import io.github.tpinchasi.perfectspouse.Summaries
import io.github.tpinchasi.perfectspouse.Transcript
import io.github.tpinchasi.perfectspouse.TranscribeService
import io.github.tpinchasi.perfectspouse.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class CallData(
    val recording: Recording? = null,
    val transcript: Transcript? = null,
    val error: String? = null,
    val summaryFailed: Boolean = false,
    val person: String = "",
    val tasks: List<ChatTask> = emptyList(),
    val notes: List<PersonNote> = emptyList(),
    val owner: String = "",
    val loaded: Boolean = false,
)

/** Consecutive segments by one speaker; `first` indexes transcript.segments. */
private data class Turn(val speaker: Int?, val first: Int, val segments: List<Segment>)

private fun turns(t: Transcript): List<Turn> {
    val out = mutableListOf<Turn>()
    t.segments.forEachIndexed { i, s ->
        val last = out.lastOrNull()
        if (last != null && t.speakers.isNotEmpty() && last.speaker == s.speaker) out[out.size - 1] = last.copy(segments = last.segments + s)
        else out += Turn(s.speaker, i, listOf(s))
    }
    return out
}

/**
 * A call, by its recording's file name: its summary first, then what came
 * of it; the whole call (player and transcript) below, folded. Works after
 * the recording itself was deleted, without the player.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallScreen(fileName: String) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val d by loaded(refresh to fileName, CallData()) {
        val r = Recordings.byName(context, fileName) ?: return@loaded CallData(loaded = true)
        val person = Settings.load(context).personFor(r.contact ?: r.title)
        val chat = Chats.load(context, person)
        val source = Chats.callSource(r)
        CallData(
            r, Store.load(context, r), Store.loadError(context, r), Store.summaryFailed(context, fileName), person,
            chat?.tasks?.filter { it.source == source }.orEmpty(), chat?.notes?.filter { it.source == source }.orEmpty(),
            MyVoice.load(context).name, true,
        )
    }
    val running by Jobs.running.collectAsState()
    val summaryQueued by Jobs.summaryOnly.collectAsState()
    val queue by Jobs.queue.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var confirmResummarize by remember { mutableStateOf(false) }
    var confirmRetranscribe by remember { mutableStateOf(false) }
    var askWhole by remember { mutableStateOf(false) }
    var full by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Int?>(null) }
    var sheet by remember { mutableStateOf<People.Item?>(null) }
    val r = d.recording
    val t = d.transcript
    val id = r?.id ?: -1
    val onPhone = id >= 0
    val busy = onPhone && (running?.takeIf { it.recordingId == id } != null || id in queue || id in summaryQueued)
    val preparing = remember(refresh) { Models.summaryModelFile(context) == null }

    // The player (the recording is the Phone app's file).
    val player = remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableDoubleStateOf(0.0) }
    DisposableEffect(r?.uri, full) {
        val mp = if (full && onPhone) r?.let { runCatching { MediaPlayer.create(context, it.uri) }.getOrNull() } else null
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (d.person.isNotEmpty()) "שיחה עם " + Dates.bidi(d.person) else "שיחה", maxLines = 1) },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") } },
                actions = {
                    if (t?.summary != null) {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "עוד") }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("לשתף את הסיכום") }, onClick = {
                                menu = false
                                val text = "שיחה עם ${d.person}\n\n" + Summaries.parse(t.summary.text).let { p ->
                                    (listOf(p.short) + p.points.map { "• $it" }).joinToString("\n")
                                }
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                            })
                            if (onPhone && !busy && !preparing) DropdownMenuItem(text = { Text("לסכם מחדש") }, onClick = { menu = false; confirmResummarize = true })
                            // All of it again, speakers too: a call transcribed before a fix (one heard as one speaker, 22.10.2026).
                            if (onPhone && !busy && !preparing) DropdownMenuItem(text = { Text("לתמלל מחדש") }, onClick = { menu = false; confirmRetranscribe = true })
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (!d.loaded) return@Scaffold
        if (r == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { Pending("השיחה הזו כבר לא בטלפון.") }
            return@Scaffold
        }
        val list = rememberLazyListState()
        val turnList = remember(t) { t?.let(::turns).orEmpty() }
        val current = t?.segments?.indexOfLast { it.start <= position + 0.05 }?.takeIf { position > 0 } ?: -1
        LazyColumn(Modifier.fillMaxSize().padding(padding), state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
            item {
                val ms = r.time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                SmallNote(Dates.dayAndTime(ms) + " · " + Dates.length(r.durationMs / 1000.0))
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        when (val state = callState(t, d.error, d.summaryFailed, busy, preparing)) {
                            CallState.SUMMARIZED -> SummaryText(t!!.summary!!.text)
                            CallState.WORKING -> {
                                Pending(state.text)
                                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                            }
                            else -> {
                                Pending(state.text, error = state.error)
                                val retry = when {
                                    !onPhone || preparing -> null
                                    t == null -> "לנסות שוב" to { TranscribeService.enqueue(context, listOf(id)) }
                                    else -> (if (state.error) "לנסות שוב" else "לסכם עכשיו") to { TranscribeService.summarize(context, listOf(id)) }
                                }
                                retry?.let { (label, action) -> Button(onClick = action, Modifier.padding(top = 8.dp)) { Text(label) } }
                            }
                        }
                    }
                }
            }
            // Only its start transcribed (Settings.callMinutes, or read only in part as it went): the rest, if wanted.
            val part = t?.let { io.github.tpinchasi.perfectspouse.CutCalls.withLength(it, r.durationMs) }
            if (part?.cut == true && onPhone) item { CutCallNote(part, busy) { askWhole = true } }
            val todo = d.tasks.filter { !it.event && Chats.eventOf(it, d.tasks) == null }
            val events = d.tasks.filter { it.event }
            if (todo.isNotEmpty()) {
                item { SectionTitle("משימות") }
                items(todo, key = { "t${it.id}" }) { task ->
                    SwipeItem(People.Item(d.person, task, "בשיחה")) {
                        ReminderRow(People.Item(d.person, task, "בשיחה"), d.owner, { on -> markDone(context, nav, d.person, task, on) },
                            { sheet = People.Item(d.person, task, "בשיחה") }, showPerson = false)
                    }
                }
            }
            if (events.isNotEmpty()) {
                item { SectionTitle("אירועים") }
                items(events, key = { "e${it.id}" }) { task ->
                    val item = People.Item(d.person, task, "בשיחה", Chats.parts(task, d.tasks))
                    ReminderRow(item, d.owner, {}, { sheet = item }, showPerson = false)
                }
            }
            if (d.notes.isNotEmpty()) {
                item { SectionTitle("כדאי לזכור") }
                items(d.notes, key = { "n${it.id}" }) { n -> NoteRow(d.person, n) }
            }
            if (t?.summary != null) item {
                SmallNote("הסיכום נכתב אוטומטית. פרטים חשובים כדאי לבדוק בשיחה המלאה.")
            }

            if (t != null) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 16.dp).clip(RoundedCornerShape(8.dp)).clickable { full = !full }
                            .semantics { stateDescription = if (full) "פתוח" else "סגור" }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("השיחה המלאה", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                        Icon(if (full) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                    }
                }
                if (full) {
                    item {
                        if (onPhone) {
                            // A player reads left to right whatever the language.
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FilledIconButton(onClick = {
                                        val mp = player.value ?: return@FilledIconButton
                                        if (mp.isPlaying) { mp.pause(); playing = false } else { mp.start(); playing = true }
                                    }) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "להשהות" else "לנגן") }
                                    Slider(
                                        value = position.toFloat(),
                                        onValueChange = { position = it.toDouble() },
                                        onValueChangeFinished = { player.value?.seekTo((position * 1000).toInt()) },
                                        valueRange = 0f..t.duration.toFloat().coerceAtLeast(1f),
                                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics {
                                            contentDescription = "מיקום בהקלטה"
                                            stateDescription = formatTime(position)
                                        },
                                    )
                                    Text("${formatTime(position)} / ${formatTime(t.duration)}", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            SmallNote("ללחוץ על משפט כדי לשמוע אותו · ללחוץ על שם כדי לשנות אותו")
                        } else {
                            SmallNote("ההקלטה נמחקה מהטלפון; מה שנכתב בשיחה נשאר כאן.")
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    }
                    items(turnList, key = { "turn${it.first}" }) { turn ->
                        TurnView(t, turn, current, onSeek = ::seek, onRename = { renaming = it })
                    }
                }
            }
        }
        // Follow playback: keep the line being played in view.
        val currentTurn = turnList.indexOfLast { it.first <= current }
        LaunchedEffect(currentTurn) {
            if (!playing || currentTurn < 0) return@LaunchedEffect
            val header = list.layoutInfo.totalItemsCount - turnList.size
            val target = header + currentTurn
            if (target !in list.layoutInfo.visibleItemsInfo.map { it.index }.drop(1).dropLast(1)) list.animateScrollToItem(target)
        }
    }

    if (confirmRetranscribe) ConfirmDialog(
        "לתמלל מחדש?", "נתמלל את כל השיחה שוב, נזהה מי אמר מה ונסכם מחדש. האירועים והמשימות שנוצרו משיחה זו עשויים להשתנות.", "לתמלל מחדש",
        onDismiss = { confirmRetranscribe = false },
    ) { TranscribeService.enqueue(context, listOf(id), whole = true) }
    if (confirmResummarize) ConfirmDialog(
        "לסכם מחדש?", "האירועים והמשימות שנוצרו משיחה זו עשויים להשתנות.", "לסכם מחדש", onDismiss = { confirmResummarize = false },
    ) { TranscribeService.summarize(context, listOf(id)) }
    sheet?.let { ReminderSheet(it) { sheet = null } }
    renaming?.let { i -> if (t != null && r != null) SpeakerDialog(t, r, i, d.person) { renaming = null } }
    if (askWhole && t != null && r != null) WholeCallsDialog(
        listOf(io.github.tpinchasi.perfectspouse.CutCalls.Call(d.person, r, io.github.tpinchasi.perfectspouse.CutCalls.withLength(t, r.durationMs))), onDismiss = { askWhole = false },
    )
}

/** A detail worth remembering, with "למחוק" (and "לבטל"). */
@Composable
fun NoteRow(person: String, n: PersonNote, meta: String? = null) {
    val context = LocalContext.current
    val nav = LocalNav.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
        Icon(Icons.Default.Lightbulb, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(n.text, style = MaterialTheme.typography.bodyLarge)
            meta?.let { SmallNote(it) }
        }
        IconButton(onClick = {
            Chats.removeNote(context, person, n)
            Jobs.changes.value++
            nav.tell("המידע נמחק") { Chats.restoreNote(context, person, n); Jobs.changes.value++ }
        }) { Icon(Icons.Default.Close, "למחוק: ${n.text}", Modifier.size(18.dp)) }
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
                    val name = speakerName(t.speakers[spk], spk)
                    Box(
                        Modifier.minimumInteractiveComponentSize()
                            .clickable(role = Role.Button, onClickLabel = "מי מדבר כאן?") { onRename(spk) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            name, color = color, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    formatTime(turn.segments.first().start), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.minimumInteractiveComponentSize()
                        .clickable(role = Role.Button, onClickLabel = "לשמוע מכאן") { onSeek(turn.segments.first().start) }.padding(8.dp),
                )
            }
            turn.segments.forEachIndexed { k, s ->
                val now = turn.first + k == current
                Text(
                    s.text, style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp).clip(RoundedCornerShape(4.dp))
                        .background(if (now) color.copy(alpha = 0.22f) else Color.Transparent)
                        .clickable(onClickLabel = "לשמוע") { onSeek(s.start) }.padding(horizontal = 2.dp),
                )
            }
        }
    }
}

/** "מי מדבר כאן?": me (which also teaches the app the user's voice), the
 *  person, or another name. */
@Composable
private fun SpeakerDialog(t: Transcript, r: Recording, i: Int, person: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var other by remember { mutableStateOf<String?>(null) }
    var learning by remember { mutableStateOf(false) }
    val owner = remember { MyVoice.load(context).name }
    fun save(updated: Transcript) {
        Store.save(context, r, updated)
        Jobs.changes.value++
        onDismiss()
    }
    fun thisIsMe() {
        learning = true
        scope.launch {
            withContext(Dispatchers.IO) {
                val me = owner.ifBlank { "אני" }
                // The voice is learned from the recording; without it, just the name.
                val withVoices = if (r.id >= 0) runCatching { MyVoice.withVoices(context, t, r) }.getOrDefault(t) else t
                withVoices.voices?.getOrNull(i)?.let { MyVoice.addSample(context, it) }
                Store.save(context, r, MyVoice.named(withVoices, i, me, r, force = true))
            }
            Jobs.changes.value++
            onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = { if (!learning) onDismiss() },
        title = { Text("מי מדבר כאן?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (learning) {
                    Pending("לומדים את הקול שלך…")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    return@Column
                }
                OutlinedButton(onClick = ::thisIsMe, Modifier.fillMaxWidth()) { Text("זה אני") }
                OutlinedButton(onClick = {
                    save(t.copy(speakers = t.speakers.toMutableList().also { it[i] = person }))
                }, Modifier.fillMaxWidth()) { Text("זה " + Dates.bidi(person)) }
                if (other == null) TextButton(onClick = { other = "" }) { Text("שם אחר…") }
                else OutlinedTextField(other!!, { other = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("השם") })
            }
        },
        confirmButton = {
            if (!other.isNullOrBlank() && !learning) TextButton(onClick = {
                save(t.copy(speakers = t.speakers.toMutableList().also { it[i] = other!!.trim() }))
            }) { Text("שמירה") }
        },
        dismissButton = { if (!learning) TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

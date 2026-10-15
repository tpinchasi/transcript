package io.github.tpinchasi.perfectspouse.ui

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Chat
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.ContactProfile
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.PersonNote
import io.github.tpinchasi.perfectspouse.Profiles
import io.github.tpinchasi.perfectspouse.Reminders
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.TranscribeService

private data class PersonData(
    val chat: Chat? = null,
    val profile: ContactProfile = ContactProfile(),
    val feed: List<People.Entry> = emptyList(),
    val owner: String = "",
    val group: Boolean = false,
    val following: Boolean = true,
)

/** One person: what to do for them, what's coming up, what's worth
 *  remembering about them, and everything that happened, calls and
 *  WhatsApp together. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PersonScreen(name: String) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val d by loaded(refresh to name, PersonData()) {
        PersonData(
            Chats.load(context, name), Profiles.load(context, name), People.feed(context, name, since = People.historyFrom()), MyVoice.load(context).name,
            Chats.isGroup(context, name), name in Settings.load(context).autoContacts,
        )
    }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var showOthers by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<People.Item?>(null) }
    var addReminder by remember { mutableStateOf(false) }
    var addNote by remember { mutableStateOf(false) }
    var catchUp by remember { mutableStateOf(false) }
    var redo by remember { mutableStateOf(false) }
    val preparing = remember(refresh) { Models.summaryModelFile(context) == null }
    val tasks = d.chat?.tasks.orEmpty()
    // What's for an event is in the event's row.
    val mine = tasks.filter { !it.done && !it.event && Reminders.isMine(it, d.owner) && Chats.eventOf(it, tasks) == null }.sortedBy { it.due ?: Long.MAX_VALUE }
    val others = tasks.filter { !it.done && !it.event && !Reminders.isMine(it, d.owner) && Chats.eventOf(it, tasks) == null }
    val now = System.currentTimeMillis()
    val events = tasks.filter { it.event && !it.done && (it.at ?: 0) > now - 6 * 3600_000L }.sortedBy { it.at }
    val unsummarized = d.chat?.unsummarized.orEmpty()
    /** A clinic, a bank: what it sent, without what's about people. */
    val service = d.chat?.service == true
    val ignored = remember(refresh) { name in Settings.load(context).ignoredSenders }
    // In the family, by this contact (Family): a way to their family page.
    val inFamily = remember(refresh) { io.github.tpinchasi.perfectspouse.Family.withContact(context, name) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1) },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") } },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "עוד") }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("להוסיף תזכורת") }, onClick = { menu = false; addReminder = true })
                        if (!d.group && !service) DropdownMenuItem(text = { Text("להוסיף פרט ששווה לזכור") }, onClick = { menu = false; addNote = true })
                        DropdownMenuItem(
                            text = { Text(if (service || d.group) "להביא הודעות קודמות" else "להביא שיחות והודעות קודמות") },
                            onClick = { menu = false; catchUp = true },
                        )
                        if (d.chat?.summaries?.isNotEmpty() == true && !preparing) DropdownMenuItem(
                            text = { Text("לסכם מחדש") },
                            onClick = { menu = false; redo = true },
                        )
                        if (unsummarized.isNotEmpty() && !preparing) DropdownMenuItem(
                            text = { Text("לסכם עכשיו את ההודעות החדשות") },
                            onClick = {
                                menu = false
                                runCatching { TranscribeService.chat(context, name, auto = true) }
                                nav.tell("מסכמים את ההודעות…")
                            },
                        )
                        if (service) DropdownMenuItem(
                            text = { Text(if (d.following) "לשמור רק תורים ומועדים" else "לשמור ולסכם את כל ההודעות שלהם") },
                            onClick = {
                                menu = false
                                if (d.following) People.unfollow(context, name) else follow(context, name)
                                Jobs.changes.value++
                            },
                        )
                        if (service) DropdownMenuItem(
                            text = { Text(if (ignored) "לקרוא שוב SMS ומיילים מהם" else "לא לקרוא יותר SMS ומיילים מהם") },
                            onClick = {
                                menu = false
                                Settings.update(context) { s -> s.copy(ignoredSenders = if (ignored) s.ignoredSenders - name else s.ignoredSenders + name) }
                                Jobs.changes.value++
                            },
                        )
                        else if (d.following) DropdownMenuItem(text = { Text("להפסיק לעקוב") }, onClick = { menu = false; confirm = "unfollow" })
                        else DropdownMenuItem(text = { Text("לעקוב שוב") }, onClick = {
                            menu = false
                            follow(context, name)
                            Jobs.changes.value++
                        })
                        DropdownMenuItem(text = { Text("למחוק את כל המידע על ${Dates.bidi(name)}") }, onClick = { menu = false; confirm = "delete" })
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(name, 64, group = d.group)
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(name, style = MaterialTheme.typography.headlineSmall)
                        if (service) SmallNote(if (d.following) "כל הודעות ה-SMS שלהם נשמרות ומסוכמות" else "הודעות SMS עם תורים ומועדים")
                        else shownRelationship(d.profile).takeIf { it.isNotEmpty() }?.let { SmallNote(it) }
                    }
                }
            }
            if (service) {
                if (ignored) item { Pending("הודעות חדשות מ-${Dates.bidi(name)} לא נקראות.") }
            } else {
                item { Channels(d.group) }
                if (!d.following) item { Pending("לא עוקבים יותר אחרי ${Dates.bidi(name)}: שיחות והודעות חדשות לא נשמרות.") }
            }
            if (d.group) item { QuietRow(name) }
            if (d.group) item { GroupFamilyRow(name) }
            inFamily?.let { m ->
                item { TextButton(onClick = { nav.family(m.name) }) { Text("במשפחה: ${Dates.bidi(m.name)}" + (m.about.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")) } }
            }
            if (!d.group && !service) item { ShoppingRow(name) }
            if (d.profile.about.isBlank() && !service) item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("כמה מילים על ${Dates.bidi(name)} יעזרו לנו לסכם טוב יותר ולהזכיר את הדברים הנכונים.", style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { nav.about(name) }) { Text("לספר") }
                    }
                }
            }

            item { SectionTitle("לעשות") }
            if (mine.isEmpty()) item { Pending("אין משהו פתוח.") }
            items(mine, key = { "m${it.id}" }) { t ->
                ReminderRow(People.Item(name, t, Chats.via(d.chat, t)), d.owner, { on -> markDone(context, nav, name, t, on) }, { sheet = People.Item(name, t, Chats.via(d.chat, t)) }, showPerson = false)
            }
            if (others.isNotEmpty()) {
                item {
                    TextButton(onClick = { showOthers = !showOthers }) {
                        Text(if (showOthers) "להסתיר את המשימות של אחרים" else "להציג גם משימות של אחרים (${others.size})")
                    }
                }
                if (showOthers) items(others, key = { "o${it.id}" }) { t ->
                    ReminderRow(People.Item(name, t, Chats.via(d.chat, t)), d.owner, { on -> markDone(context, nav, name, t, on) }, { sheet = People.Item(name, t, Chats.via(d.chat, t)) }, showPerson = false)
                }
            }

            if (events.isNotEmpty()) {
                item { SectionTitle("בקרוב") }
                items(events, key = { "e${it.id}" }) { t ->
                    val item = People.Item(name, t, Chats.via(d.chat, t), Chats.parts(t, tasks))
                    ReminderRow(item, d.owner, {}, { sheet = item }, showPerson = false)
                }
            }

            val notes = d.chat?.notes.orEmpty().asReversed()
            if (notes.isNotEmpty()) {
                item { SectionTitle("כדאי לזכור") }
                item { NotesCard(name, notes) }
            }

            item { SectionTitle("מה היה") }
            if (d.feed.isEmpty()) item { Pending("עוד אין סיכומים. אחרי השיחה או ההודעה הבאה עם ${Dates.bidi(name)}, הם יופיעו כאן.") }
            items(d.feed, key = { it.key }) { e ->
                FeedCard(e, showPerson = false, preparing = preparing) { openEntry(nav, e) }
            }
            if (unsummarized.isNotEmpty() && !service) item {
                SmallNote(
                    Dates.plural(unsummarized.size, "הודעה חדשה אחת", "2 הודעות חדשות", "{n} הודעות חדשות") +
                        " מחכות לסיכום — " + (if (preparing) "נסכם כשההכנה תסתיים." else "נסכם כמה דקות אחרי ההודעה האחרונה."),
                )
            }
            if (d.chat?.messages?.isNotEmpty() == true) item {
                TextButton(onClick = { nav.messages(name, 0) }) { Text("כל ההודעות השמורות") }
            }

            if (!service) {
                item {
                    SectionTitle("על ${Dates.bidi(name)}") { TextButton(onClick = { nav.about(name) }) { Text("לערוך") } }
                }
                item { AboutView(name, d.profile) }
            }
        }
    }

    sheet?.let { ReminderSheet(it) { sheet = null } }
    if (addReminder) AddReminderDialog(name) { addReminder = false }
    if (addNote) AddNoteDialog(name) { addNote = false }
    if (catchUp) CatchUpSheet(name) { catchUp = false }
    if (redo) {
        // Read again (from WhatsApp itself when it's read directly: a video
        // saved before videos were watched comes back too), then summarized.
        fun start(period: io.github.tpinchasi.perfectspouse.CatchUp.Period) {
            redo = false
            val app = context.applicationContext
            val direct = io.github.tpinchasi.perfectspouse.WhatsAppLink.active(context)
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            Thread {
                val asked = runCatching { io.github.tpinchasi.perfectspouse.CatchUp.redo(app, name, period.since()) }.getOrDefault(false)
                main.post {
                    nav.tell(
                        when {
                            asked -> "מבקשים את ההודעות מוואטסאפ ומסכמים מחדש — נודיע כשהסיכום מוכן."
                            // Read directly, but this chat had no message since linking to ask from.
                            direct -> "מוואטסאפ אפשר לבקש רק מצ׳אט שהגיעה ממנו הודעה מאז החיבור. מסכמים מחדש את מה שנשמר."
                            else -> "מסכמים מחדש — נודיע כשהסיכום מוכן."
                        },
                    )
                }
            }.start()
        }
        AlertDialog(
            onDismissRequest = { redo = false },
            title = { Text("לסכם מחדש") },
            text = {
                Text(
                    "נקרא שוב את ההודעות" +
                        (if (io.github.tpinchasi.perfectspouse.WhatsAppLink.active(context)) ", ישירות מוואטסאפ," else "") +
                        " עם התמונות, הסרטונים וההודעות הקוליות, ונכתוב את הסיכום מחדש. מאיזה זמן?",
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { start(io.github.tpinchasi.perfectspouse.CatchUp.Period.TODAY) }) { Text("היום") }
                    TextButton(onClick = { start(io.github.tpinchasi.perfectspouse.CatchUp.Period.WEEK) }) { Text("השבוע") }
                }
            },
            dismissButton = { TextButton(onClick = { redo = false }) { Text("ביטול") } },
        )
    }
    when (confirm) {
        "unfollow" -> ConfirmDialog(
            "להפסיק לעקוב אחרי ${Dates.bidi(name)}?", "לא נסכם יותר שיחות והודעות חדשות. מה שכבר נשמר יישאר.", "להפסיק",
            onDismiss = { confirm = null },
        ) {
            People.unfollow(context, name)
            Jobs.changes.value++
        }
        "delete" -> ConfirmDialog(
            "למחוק את כל המידע על ${Dates.bidi(name)}?",
            "הסיכומים, ההודעות השמורות, התמלולים והתזכורות יימחקו, ואי אפשר לבטל. ההקלטות עצמן נשארות באפליקציית הטלפון.",
            "למחוק", onDismiss = { confirm = null },
        ) {
            People.delete(context, name)
            Jobs.changes.value++
            nav.back()
        }
    }
}

/** Whether calls and WhatsApp messages are getting through. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Channels(group: Boolean) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val calls = remember(refresh) { Health.ok(context, Health.Item.RECORDINGS) }
    val whatsapp = remember(refresh) { Health.ok(context, Health.Item.WHATSAPP) }
    @Composable
    fun channel(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, ok: Boolean, step: SetupStep) {
        if (ok) Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(4.dp))
            SmallNote(label)
        } else AssistChip(
            onClick = { nav.fix(step) },
            label = { Text("$label · חסר אישור") },
            leadingIcon = { Icon(Icons.Default.Warning, null, Modifier.size(AssistChipDefaults.IconSize)) },
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.Center, modifier = Modifier.padding(top = 4.dp)) {
        if (!group) channel("שיחות", Icons.Default.Call, calls, SetupStep.CALLS)
        channel("וואטסאפ", Icons.AutoMirrored.Filled.Chat, whatsapp, SetupStep.WHATSAPP)
    }
}

/** Details worth remembering about the person, from their calls and
 *  messages ("loves dark chocolate"); each can be removed. */
@Composable
private fun NotesCard(name: String, notes: List<PersonNote>) {
    val context = LocalContext.current
    val nav = LocalNav.current
    var all by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp)) {
            (if (all) notes else notes.take(6)).forEach { n ->
                Box(Modifier.padding(start = 10.dp)) {
                    NoteRow(
                        name, n,
                        when {
                            n.source.startsWith("call:") -> "בשיחה " + Dates.day(n.time)
                            n.source == io.github.tpinchasi.perfectspouse.Reminders.MANUAL -> "נוסף ביד " + Dates.day(n.time)
                            else -> "בוואטסאפ " + Dates.day(n.time)
                        },
                    )
                }
            }
            if (notes.size > 6) TextButton(onClick = { all = !all }, Modifier.padding(horizontal = 6.dp)) {
                Text(if (all) "פחות" else "להציג הכול (${notes.size})")
            }
        }
    }
}

/** A detail the user adds by hand ("מידה M", "אלרגית לבוטנים"). */
@Composable
private fun AddNoteDialog(name: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("פרט ששווה לזכור") },
        text = {
            OutlinedTextField(
                text, { text = it }, Modifier.fillMaxWidth(), label = { Text("על ${Dates.bidi(name)}") },
                placeholder = { Text("למשל: מידה M, לא אוהבת ורדים") },
            )
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                Chats.addNote(context, name, text)
                Jobs.changes.value++
                nav.tell("נשמר")
                onDismiss()
            }) { Text("לשמור") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

/** What the user wrote about the person, read-only. */
@Composable
private fun AboutView(name: String, p: ContactProfile) {
    val shown = listOf(
        "מי ${Dates.bidi(name)} בשבילך?" to p.about,
        "מה חשוב לך לדעת מהשיחות האלה?" to p.focus,
        "על מה להזכיר לך?" to p.remind,
    ).filter { it.second.isNotBlank() }
    if (shown.isEmpty()) {
        Pending("עוד לא נכתב כלום.")
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { (q, a) ->
            Column {
                Text(q, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(a, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Groups only: follow it with its WhatsApp notifications hidden. */
@Composable
private fun QuietRow(name: String) {
    val context = LocalContext.current
    var quiet by remember(name) { mutableStateOf(name in Settings.load(context).quietChats) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text("להסתיר את ההתראות של הקבוצה", style = MaterialTheme.typography.titleSmall)
            SmallNote("ההודעות עדיין יישמרו וייסוכמו כאן. השתקה בוואטסאפ עצמו עוצרת את ההתראות, ואז אין לנו מה לשמור.")
        }
        Switch(checked = quiet, onCheckedChange = { on ->
            quiet = on
            Settings.update(context) { it.copy(quietChats = if (on) it.quietChats + name else it.quietChats - name) }
        })
    }
}

/** People only: what they ask the user to buy goes on the shopping list (Shopping). */
@Composable
private fun ShoppingRow(name: String) {
    val context = LocalContext.current
    var on by remember(name) { mutableStateOf(Profiles.load(context, name).shopping) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text("רשימת קניות", style = MaterialTheme.typography.titleSmall)
            SmallNote("בקשות לקנות מ-${Dates.bidi(name)} — רשימה שלמה בהודעה, או ״תקנה חלב בדרך״ — ייכנסו לרשימת הקניות, ולא לתזכורות.")
        }
        Switch(checked = on, onCheckedChange = { v ->
            on = v
            Profiles.save(context, name, Profiles.load(context, name).copy(shopping = v))
            Jobs.changes.value++
        })
    }
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

/** The three friendly questions about a person, full screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(name: String) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val p = remember(name) { Profiles.load(context, name) }
    var about by rememberSaveable { mutableStateOf(p.about) }
    var focus by rememberSaveable { mutableStateOf(p.focus) }
    var remind by rememberSaveable { mutableStateOf(p.remind) }
    // As the words already written say too ("רק התראה על…": ALERT).
    var show by rememberSaveable { mutableStateOf(p.effectiveShow) }
    // Leaving the screen keeps what was written (back or "לשמור").
    fun saveAndBack() {
        Profiles.save(context, name, p.copy(about = about, focus = focus, remind = remind, show = show))
        Jobs.changes.value++
        nav.back()
    }
    androidx.activity.compose.BackHandler(onBack = ::saveAndBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("על ${Dates.bidi(name)}") },
                navigationIcon = { IconButton(onClick = ::saveAndBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") } },
                actions = { TextButton(onClick = ::saveAndBack) { Text("לשמור") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                about, { about = it }, Modifier.fillMaxWidth(), minLines = 2,
                label = { Text("מי ${Dates.bidi(name)} בשבילך?") },
                placeholder = { Text("אשתי. עובדת בהייטק, ויש לנו שני ילדים: נועה ואיתי") },
            )
            OutlinedTextField(
                focus,
                {
                    focus = it
                    // "רק התראה על…": that's the choice below.
                    if (show == ContactProfile.Show.ALL && io.github.tpinchasi.perfectspouse.Watch.asksForAlert(it)) show = ContactProfile.Show.ALERT
                },
                Modifier.fillMaxWidth(), minLines = 2,
                label = { Text("מה חשוב לך לדעת מהשיחות האלה?") },
                placeholder = { Text("הבית, הילדים, קניות ותוכניות לסוף השבוע. בלי שיחות חולין.") },
            )
            OutlinedTextField(
                remind, { remind = it }, Modifier.fillMaxWidth(), minLines = 2,
                label = { Text("על מה להזכיר לך?") },
                placeholder = { Text("דברים לקנות, איסופים מהגן, תורים, ימי הולדת ואירועים") },
            )
            SmallNote("משפיע על הסיכומים הבאים. אפשר להשאיר ריק — ואז נזכיר כל דבר שביקשו ממך.")
            // Busy groups: their every summary is noise.
            Text("מה להראות לך", style = MaterialTheme.typography.titleSmall)
            Column(Modifier.selectableGroup()) {
                ChoiceRow(show == ContactProfile.Show.ALL, "הכול", "כל סיכום מופיע ב״מה חדש״ ומגיע בהתראה, עם התזכורות. סיכום של שיחה מגיע בהתראה רק כשיש בו תזכורת או אירוע בשבילך.") {
                    show = ContactProfile.Show.ALL
                }
                ChoiceRow(
                    show == ContactProfile.Show.MINE, "רק מה שנוגע אליי",
                    "סיכום יופיע ויגיע בהתראה רק כשיש בו תזכורת או אירוע בשבילך — למשל בקבוצה עמוסה כמו קבוצת ההורים בכיתה. " +
                        "״על מה להזכיר לך״ קובע מה נחשב. הסיכומים מהשבוע האחרון נמצאים כאן, בדף של ${Dates.bidi(name)}.",
                ) { show = ContactProfile.Show.MINE }
                ChoiceRow(show == ContactProfile.Show.SUMMARIES, "רק סיכומים", "בלי תזכורות מההודעות והשיחות איתם.") {
                    show = ContactProfile.Show.SUMMARIES
                }
                ChoiceRow(
                    show == ContactProfile.Show.ALERT, "רק התראה על מה שחשוב לי",
                    if (focus.isBlank()) "קודם לכתוב למעלה ״מה חשוב לך לדעת״ — למשל ״שיח אלים״."
                    else "התראה רק כשבהודעות יש מה שכתבת ב״מה חשוב לך לדעת״, עם ההודעות עצמן. בלי סיכום של כל השאר, ובלי תזכורות ואירועים.",
                ) { if (focus.isNotBlank()) show = ContactProfile.Show.ALERT }
            }
            if (Models.summaryModelFile(context) == null) SmallNote("הסיכומים יתחילו כשההכנה תסתיים.")
        }
    }
}

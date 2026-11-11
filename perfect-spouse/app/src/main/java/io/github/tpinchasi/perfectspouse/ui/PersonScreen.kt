package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.foundation.background
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Chat
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.ContactProfile
import io.github.tpinchasi.perfectspouse.ChatMessage
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.GoogleSheets
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Links
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.PersonNote
import io.github.tpinchasi.perfectspouse.Profiles
import io.github.tpinchasi.perfectspouse.Reminders
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.TranscribeService
import kotlinx.coroutines.launch

internal data class PersonData(
    val chat: Chat? = null,
    val profile: ContactProfile = ContactProfile(),
    val feed: List<People.Entry> = emptyList(),
    val owner: String = "",
    val group: Boolean = false,
    val following: Boolean = true,
)

/**
 * One person (the designer's, 17.10.2026): the page is about them — what to
 * do for them, what's coming up, what happened (calls and messages
 * together), and in one row what's worth remembering. How the app treats
 * them (who they are, what to show, the shopping list, family, earlier
 * messages, summarizing again, following) is in one sheet, behind the
 * settings button (PersonSettingsSheet).
 */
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
    var showOthers by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<People.Item?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var notesOpen by remember { mutableStateOf(false) }
    var addReminder by remember { mutableStateOf(false) }
    /** A linked sheet of turns, to sign up in (SignUpSheet). */
    var signUp by remember { mutableStateOf<ChatMessage?>(null) }
    // From a sheet's notification ("להירשם", MainActivity.EXTRA_SIGN_UP): that sheet, straight away.
    androidx.compose.runtime.LaunchedEffect(nav.signUp.value) {
        nav.signUp.value?.let { t ->
            nav.signUp.value = null
            Chats.load(context, name)?.messages?.lastOrNull { it.time == t && it.media?.isLink == true }?.let { signUp = it }
        }
    }
    // The sign-up sheets linked lately, as they are now (read again if older than two minutes): the offer comes and goes with them.
    androidx.compose.runtime.LaunchedEffect(name) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Links.refreshSignUps(context, name, Links.OPENED) } }
    }
    val preparing = remember(refresh) { Models.summaryModelFile(context) == null }
    val tasks = d.chat?.tasks.orEmpty()
    val alerts = remember(d, refresh) { io.github.tpinchasi.perfectspouse.TopicAlerts.alerts(context, name) }
    // What's for an event is in the event's row.
    val mine = tasks.filter { !it.done && !it.event && Reminders.isMine(it, d.owner) && Chats.eventOf(it, tasks) == null }.sortedBy { it.due ?: Long.MAX_VALUE }
    val others = tasks.filter { !it.done && !it.event && !Reminders.isMine(it, d.owner) && Chats.eventOf(it, tasks) == null }
    val now = System.currentTimeMillis()
    val events = tasks.filter { it.event && !it.done && (it.at ?: 0) > now - 6 * 3600_000L }.sortedBy { it.at }
    val unsummarized = d.chat?.unsummarized.orEmpty()
    /** A clinic, a bank: what it sent, without what's about people. */
    val service = d.chat?.service == true
    val ignored = remember(refresh) { name in Settings.load(context).ignoredSenders }
    val callsOk = remember(refresh) { Health.ok(context, Health.Item.RECORDINGS) }
    val notes = d.chat?.notes.orEmpty().asReversed()

    BackScreen(null, actions = {
        // A person with a gear: the contact's settings (UX review, 21.10.2026: the sliders didn't say "settings").
        IconButton(onClick = { settings = true }) { Icon(Icons.Default.ManageAccounts, "הגדרות איש הקשר", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)) {
                    Avatar(name, 56, group = d.group)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(name, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold))
                        // Who they are, and what's read from them; calls not coming in, as a link to fix.
                        val who = when {
                            service -> if (d.following) "כל הודעות ה-SMS שלהם נשמרות" else "תורים ומועדים מ-SMS"
                            d.group -> io.github.tpinchasi.perfectspouse.Kinds.of(d.profile.relationship)?.let { "${it.label} · קבוצת וואטסאפ" } ?: "קבוצת וואטסאפ"
                            else -> shownRelationship(d.profile)
                        }
                        val sources = channelsOf(d.chat).joinToString(", ")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(listOf(who, sources).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (!callsOk && !d.group && !service) Text(
                                " · שיחות לא מחוברות", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { nav.fix(SetupStep.CALLS) },
                            )
                        }
                        // "רק התראות על נושאים": said, and tapped to change (TopicAlerts).
                        alertsBadge(d.profile)?.let { badge ->
                            Text(
                                badge, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 2.dp).clickable(onClickLabel = "לשנות") { settings = true },
                            )
                        }
                        // Everyone's is "הכול" (28.10.2026); a group's line stays (round 3, H8).
                        val mode = if (d.group) io.github.tpinchasi.perfectspouse.Kinds.outcome(d.profile, true, true).first { it.first == io.github.tpinchasi.perfectspouse.Kinds.Line.NOTIFY }.second else null
                        // A group's only: a contact's choice went (UX review round 2, 24.10.2026: E21).
                        if (!service && d.group && mode != null) Text(
                            mode, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 2.dp).clickable(onClickLabel = "לשנות") { settings = true },
                        )
                    }
                }
            }
            // Nothing said yet about who they are or what matters: ask (AboutScreen,
            // their settings full screen). The answers steer the summaries.
            if (!service && d.profile.about.isBlank()) item {
                Column(
                    Modifier.padding(top = 10.dp).fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(16.dp)).padding(14.dp),
                ) {
                    Text(
                        "כמה מילים על ${Dates.bidi(name)} יעזרו לנו לסכם טוב יותר ולהזכיר את הדברים הנכונים.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "לספר", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp).clickable { nav.about(name) }.padding(vertical = 6.dp),
                    )
                }
            }
            // The sign-up sheets shared lately (turns, things to bring) with free rows, as read last (Links.offered;
            // on home too): one line each, with the family's rows if down in it by hand; gone once a turn is taken
            // here, or on "להתעלם".
            val sheets = d.chat?.let { Links.offered(it, now) }.orEmpty()
            sheets.forEach { turns ->
                item {
                    QuietLine(
                        Links.offer(turns),
                        "להירשם", { signUp = turns }, Modifier.padding(top = 10.dp),
                        second = "להתעלם" to {
                            Chats.updateMessage(context, name, turns) { it.copy(media = it.media?.copy(ignored = true)) }
                            Jobs.changes.value++
                            // No message (UX review round 3, 27.10.2026: SB34).
                        },
                    )
                }
            }
            if (!d.following && !service) item { Pending("לא עוקבים יותר אחרי ${Dates.bidi(name)}: שיחות והודעות חדשות לא נשמרות.") }
            if (service && ignored) item { Pending("הודעות חדשות מ-${Dates.bidi(name)} לא נקראות.") }

            // What their topics' alerts found, newest first, each with "לא בנושא".
            if (d.profile.alertsOn || alerts.isNotEmpty()) {
                item { SectionTitle("התראות על נושאים") }
                if (alerts.isEmpty()) item { Pending("כשידברו על ״${d.profile.alertAbout.trim()}״ — תקפוץ לך התראה, והיא תופיע כאן") }
                // A message about two topics is one row, with both.
                items(alerts.groupBy { it.line }.values.take(10).toList(), key = { "alert${it.first().at}${it.first().line.hashCode()}" }) { same ->
                    val a = same.first()
                    val topics = same.map { it.topic }.distinct()
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(topics.joinToString(", ") + " · " + Dates.dayAndTime(a.at), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(a.line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
                        Text(
                            "לא בנושא", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp).clickable {
                                topics.forEach { io.github.tpinchasi.perfectspouse.TopicAlerts.markOffTopic(context, name, it, a.line) }
                                Jobs.changes.value++
                                nav.tell("נלמד: הודעות כאלה לא על " + topics.joinToString(" או ") { "״$it״" })
                            }.padding(vertical = 6.dp),
                        )
                    }
                }
            }
            item {
                SectionTitle("משימות") {
                    Text("+ להוסיף", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { addReminder = true }.padding(8.dp))
                }
            }
            // The designer's words (UX review round 3, 27.10.2026: H8).
            if (mine.isEmpty()) item { Pending("כשיהיו משימות הן יופיעו כאן") }
            items(mine, key = { "m${it.id}" }) { t ->
                val item = People.Item(name, t, Chats.via(d.chat, t))
                SwipeItem(item) { TodoRow(item, d.owner, { on -> markDone(context, nav, name, t, on) }) { sheet = item } }
            }
            if (others.isNotEmpty()) {
                item {
                    Text(
                        if (d.group) (if (showOthers) "להסתיר" else "כל המשימות והאירועים שבקבוצה (${others.size})")
                        else if (showOthers) "להסתיר את המשימות של אחרים" else "גם משימות של אחרים (${others.size})",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { showOthers = !showOthers }.padding(vertical = 10.dp),
                    )
                }
                if (showOthers) items(others, key = { "o${it.id}" }) { t ->
                    val item = People.Item(name, t, Chats.via(d.chat, t))
                    SwipeItem(item) { TodoRow(item, d.owner, { on -> markDone(context, nav, name, t, on) }) { sheet = item } }
                }
            }

            if (events.isNotEmpty()) {
                item { SectionTitle("אירועים") }
                items(events, key = { "e${it.id}" }) { t ->
                    val item = People.Item(name, t, Chats.via(d.chat, t), Chats.parts(t, tasks))
                    EventRow(item, d.owner) { sheet = item }
                }
            }

            // A group's and a service's: their messages (round 3, H8).
            item { SectionTitle(if (d.group || service) "סיכום ההתכתבויות האחרונות" else "על מה דיברתם?") }
            if (d.feed.isEmpty()) item { Pending("עוד אין סיכומים. אחרי השיחה או ההודעה הבאה עם ${Dates.bidi(name)}, הם יופיעו כאן.") }
            items(d.feed, key = { it.key }) { e ->
                Box(Modifier.padding(bottom = 8.dp)) { FeedCard(e, showPerson = false, preparing = preparing) { openEntry(nav, e) } }
            }
            if (unsummarized.isNotEmpty() && !service) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        Dates.plural(unsummarized.size, "הודעה חדשה אחת", "2 הודעות חדשות", "{n} הודעות חדשות") + " מחכות לסיכום",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!preparing) Text(
                        "לסכם עכשיו", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            runCatching { TranscribeService.chat(context, name, auto = true) }
                            nav.tell("מסכמים את ההודעות…")
                        }.padding(8.dp),
                    )
                }
            }
            if (d.chat?.messages?.isNotEmpty() == true) item {
                Text(
                    "כל ההודעות השמורות", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().clickable { nav.messages(name, 0) }.padding(vertical = 12.dp),
                )
            }
            if (!d.group && !service) item {
                Column {
                    Hairline()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { notesOpen = true }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Lightbulb, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (notes.isEmpty()) "דברים לזכור על ${Dates.bidi(name)}" else Dates.plural(notes.size, "דבר אחד לזכור", "2 דברים לזכור", "{n} דברים לזכור") + " על ${Dates.bidi(name)}",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, tint = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }

    sheet?.let { ReminderSheet(it) { sheet = null } }
    if (addReminder) AddReminderDialog(name) { addReminder = false }
    if (notesOpen) NotesSheet(name, notes) { notesOpen = false }
    if (settings) PersonSettingsSheet(name, d, service, ignored) { settings = false }
    signUp?.let { SignUpSheet(name, it) { signUp = null } }
}

/** "וואטסאפ, SMS": where what's kept from them came from. */
private fun channelsOf(chat: Chat?): List<String> {
    val m = chat?.messages.orEmpty()
    return listOfNotNull(
        if (m.any { !it.sms && !it.email }) "וואטסאפ" else null,
        if (m.any { it.sms }) "SMS" else null,
        if (m.any { it.email }) "מייל" else null,
    )
}

/** Something to do, on a person's page: its tick box, what, and when on the side. */
@Composable
private fun TodoRow(item: People.Item, owner: String, onDone: (Boolean) -> Unit, onOpen: () -> Unit) {
    val t = item.task
    val late = io.github.tpinchasi.perfectspouse.Reminders.late(t)
    Column(Modifier.clickable(onClickLabel = "לפתוח", onClick = onOpen).semantics(mergeDescendants = true) {
        contentDescription = listOfNotNull(taskText(t, owner), t.due?.let { if (t.timed) Dates.dayAndTime(it) else Dates.day(it) }, if (late) "באיחור" else null).joinToString(". ")
    }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TickBox(t.done, Modifier.clickable(onClickLabel = "סימון כבוצע") { onDone(!t.done) })
            Spacer(Modifier.width(12.dp))
            Text(taskText(t, owner), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp))
            t.due?.let {
                Text(
                    shortWhen(it), style = MaterialTheme.typography.bodyMedium,
                    color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Hairline()
    }
}

/** An event on a person's page: its day's block, what, what goes with it, the time. */
@Composable
private fun EventRow(item: People.Item, owner: String, onOpen: () -> Unit) {
    val t = item.task
    val at = t.at ?: return
    Column(Modifier.clickable(onClickLabel = "לפתוח", onClick = onOpen).semantics(mergeDescendants = true) {
        contentDescription = listOfNotNull(taskText(t, owner), if (t.timed) Dates.dayAndTime(at) else Dates.day(at)).joinToString(". ")
    }) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            DateBlock(at)
            Column(Modifier.weight(1f)) {
                Text(taskText(t, owner), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp))
                val parts = item.parts.filter { !it.done }
                if (parts.isNotEmpty()) Text(parts.joinToString(", ") { it.what }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (t.timed) Text(Dates.time(at), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Hairline()
    }
}

/** "היום 19:00", "מחר 9:00", "א׳ 9:00", "12.11". */
private fun shortWhen(ms: Long): String {
    val d = Dates.zoned(ms).toLocalDate()
    val today = java.time.LocalDate.now()
    val day = when {
        d == today -> "היום"
        d == today.plusDays(1) -> "מחר"
        d.isAfter(today) && d.isBefore(today.plusDays(7)) -> weekdayLetter(d)
        else -> "${d.dayOfMonth}.${d.monthValue}"
    }
    return "$day ${Dates.time(ms)}"
}

/** What's worth remembering about them, in a sheet; one can be added. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotesSheet(name: String, notes: List<PersonNote>, onDismiss: () -> Unit) {
    var adding by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp).verticalScroll(rememberScrollState())) {
            Text("דברים לזכור על ${Dates.bidi(name)}", style = MaterialTheme.typography.titleLarge)
            if (notes.isEmpty()) Text(
                "מה שעולה בשיחות ובהודעות ושווה לזכור (מה הם אוהבים, מה מעסיק אותם) יופיע כאן.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
            ) else NotesCard(name, notes)
            Text(
                "+ להוסיף", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { adding = true }.padding(vertical = 12.dp),
            )
        }
    }
    if (adding) AddNoteDialog(name) { adding = false }
}

/**
 * How the app treats one person, in one sheet (the designer's
 * PersonSettings): what they are, who they are, what to show, what matters
 * to the user, what will come of it (ProfileFields); family, earlier
 * messages, summarizing again; and, at the end, to stop following.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PersonSettingsSheet(name: String, d: PersonData, service: Boolean, ignored: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    var edit by rememberSaveable(stateSaver = ProfileSaver) { mutableStateOf(Profiles.load(context, name)) }
    fun close() { saveProfile(context, name, edit); onDismiss() }
    ModalBottomSheet(onDismissRequest = ::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp).verticalScroll(rememberScrollState()).imePadding()) {
            Text("ההגדרות של ${Dates.bidi(name)}", style = MaterialTheme.typography.titleLarge)
            PersonSettingsContent(name, d, service, ignored, edit, { edit = it }, onClose = ::close, onGone = { onDismiss(); nav.back() })
        }
    }
}

/**
 * A person's settings as a screen of their own: the sheet's, for the help's
 * guides ("קח אותי לשם", the tour of a person's settings), which light its
 * parts and can't over a sheet. Saved on leaving.
 */
@Composable
fun PersonSettingsScreen(name: String) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val d by loaded(refresh to name, PersonData()) {
        PersonData(
            Chats.load(context, name), Profiles.load(context, name), emptyList(), MyVoice.load(context).name,
            Chats.isGroup(context, name), name in Settings.load(context).autoContacts,
        )
    }
    var edit by rememberSaveable(stateSaver = ProfileSaver) { mutableStateOf(Profiles.load(context, name)) }
    val latest by androidx.compose.runtime.rememberUpdatedState(edit)
    DisposableEffect(name) { onDispose { saveProfile(context, name, latest) } }
    val ignored = remember(refresh) { name in Settings.load(context).ignoredSenders }
    BackScreen("ההגדרות של ${Dates.bidi(name)}") { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).imePadding().padding(bottom = 32.dp)) {
            PersonSettingsContent(name, d, d.chat?.service == true, ignored, edit, { edit = it }, onClose = { nav.back() }, onGone = { nav.back() })
        }
    }
}

/** What's in a person's settings, for the sheet and the screen: `onClose`
 *  when done, `onGone` when they're no longer followed or kept. */
@Composable
private fun PersonSettingsContent(
    name: String, d: PersonData, service: Boolean, ignored: Boolean,
    edit: ContactProfile, onEdit: (ContactProfile) -> Unit, onClose: () -> Unit, onGone: () -> Unit,
) {
    val context = LocalContext.current
    val nav = LocalNav.current
    // Deleting is files and locks: not on the screen's thread (it hung there, 8.11.2026).
    val scope = rememberCoroutineScope()
    var catchUp by remember { mutableStateOf(false) }
    var redo by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    val preparing = remember { Models.summaryModelFile(context) == null }
    if (!service) {
        Box(Modifier.padding(top = 16.dp)) { ProfileFields(name, d.group, edit, onEdit) }
        // Gone (UX review round 2, 24.10.2026: E9); a group whose notifications are hidden already can still show them again.
        val quiet = remember { mutableStateOf(name in Settings.load(context).quietChats) }
        val wasQuiet = remember { quiet.value }
        if (d.group && wasQuiet) Box(Modifier.spot("person:quiet")) {
            SettingSwitch("להסתיר את ההתראות של הקבוצה", "ההודעות עדיין יישמרו ויסוכמו כאן", quiet) { on ->
                Settings.update(context) { it.copy(quietChats = if (on) it.quietChats + name else it.quietChats - name) }
            }
        }
        if (d.group) Box(Modifier.padding(top = 8.dp).spot("person:family")) { GroupFamilyRow(name) }
        // Family (a kind of theirs): the groups about them, as a group's page links them (GroupFamilyRow).
        if (!d.group && io.github.tpinchasi.perfectspouse.Kinds.of(edit.relationship)?.family == true) {
            Box(Modifier.padding(top = 8.dp).spot("person:groups")) { FamilyGroupsRow(name) }
        }
    } else {
        SettingSwitch(
            // The designer's words, without the line under it (UX review round 3, 27.10.2026: H5).
            "לשמור ולסכם את כל ההודעות", null,
            remember { mutableStateOf(d.following) },
        ) { on ->
            if (on) follow(context, name) else People.unfollow(context, name)
            Jobs.changes.value++
        }
    }
    Box(Modifier.spot("person:catchup")) {
        SettingLink(if (service || d.group) "לסכם הודעות קודמות" else "לסכם שיחות והודעות קודמות", null) { catchUp = true }
    }
    if (d.chat?.summaries?.isNotEmpty() == true && !preparing) Box(Modifier.spot("person:redo")) { SettingLink("לסכם מחדש הודעות", null) { redo = true } }
    Spacer(Modifier.height(10.dp))
    Column(Modifier.spot("person:stop")) {
        when {
            service -> if (!ignored) DangerLink("להפסיק לנטר את ההודעות מנותן השירות") { confirm = "stopReading" }
            d.following -> DangerLink(if (d.group) "להפסיק את ניטור התקשורת עם הקבוצה" else "להפסיק את ניטור התקשורת עם איש הקשר") { confirm = "unfollow" }
            else -> DangerLink("לעקוב שוב") {
                follow(context, name)
                Jobs.changes.value++
                onClose()
            }
        }
        if (!service) DangerLink(if (d.group) "למחוק את היסטוריית ההתכתבויות עם הקבוצה" else "למחוק את היסטוריית השיחות וההתכתבויות עם איש הקשר") { confirm = "delete" }
    }
    if (catchUp) CatchUpSheet(name) { catchUp = false }
    if (redo) RedoDialog(name) { redo = false }
    when (confirm) {
        "unfollow" -> ConfirmDialog(
            "להפסיק לעקוב אחרי ${Dates.bidi(name)}?",
            "לא נסכם יותר שיחות והתכתבויות עם איש הקשר. משימות ואירועים שנוצרו ורלוונטיים לאיש הקשר, יישארו.", "להפסיק לעקוב",
            onDismiss = { confirm = null },
        ) {
            People.unfollow(context, name)
            Jobs.changes.value++
            onClose()
        }
        "stopReading" -> ConfirmDialog(
            // The designer's words (UX review round 3, 27.10.2026: H6).
            "להפסיק לנטר את התקשורת שלך עם ${Dates.bidi(name)}?",
            "נפסיק לעקוב אחרי הודעות ומיילים מנותן השירות, ונמחק את כל המידע שנאסף, כולל משימות ואירועים רלוונטיים לנותן השירות",
            "אישור", onDismiss = { confirm = null },
        ) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                People.stopReading(context, name)
                Jobs.changes.value++
            }
            onGone()
            nav.tell("לא נקרא יותר הודעות מ-${Dates.bidi(name)}")
        }
        "delete" -> ConfirmDialog(
            "למחוק את כל המידע על ${Dates.bidi(name)}?",
            // The designer's words (UX review, 21.10.2026), and what else goes: it can't be undone.
            "כל האירועים, המשימות והתזכורות שנוגעים לאיש הקשר יימחקו, וגם הסיכומים, ההודעות השמורות והתמלולים. אי אפשר לבטל.",
            "למחוק", onDismiss = { confirm = null },
        ) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                People.delete(context, name)
                Jobs.changes.value++
            }
            onGone()
        }
    }
}

@Composable
private fun SettingSwitch(title: String, sub: String?, state: androidx.compose.runtime.MutableState<Boolean>, onChange: (Boolean) -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(state.value, role = Role.Switch) { state.value = it; onChange(it) }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp))
                sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Switch(checked = state.value, onCheckedChange = null)
        }
        Hairline()
    }
}

@Composable
private fun SettingLink(title: String, sub: String?, onClick: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp))
                sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, tint = MaterialTheme.colorScheme.outline)
        }
        Hairline()
    }
}

@Composable
private fun DangerLink(text: String, onClick: () -> Unit) {
    Text(
        text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
    )
}

/** "לסכם מחדש": read again (from WhatsApp itself when linked), then summarized, from when. */
@Composable
private fun RedoDialog(name: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    // An email's or an SMS's are summarized again from what was saved: no WhatsApp in what's said (25.10.2026).
    val whatsApp = remember(name) { Chats.load(context, name)?.let { c -> !c.service && c.messages.any { !it.sms && !it.email } } ?: true }
    fun start(period: io.github.tpinchasi.perfectspouse.CatchUp.Period) {
        onDismiss()
        val app = context.applicationContext
        val direct = io.github.tpinchasi.perfectspouse.WhatsAppLink.active(context) && whatsApp
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val asked = runCatching { io.github.tpinchasi.perfectspouse.CatchUp.redo(app, name, period.since()) }.getOrDefault(false)
            main.post {
                nav.tell(
                    when {
                        // The designer's words (UX review round 3, 27.10.2026: SB21).
                        asked -> "עוברים על ההודעות ומסכמים מחדש. נודיע לך כשנסיים."
                        // Read directly, but this chat had no message since linking to ask from.
                        direct -> "מוואטסאפ אפשר לבקש רק מצ׳אט שהגיעה ממנו הודעה מאז החיבור. מסכמים מחדש את מה שנשמר."
                        else -> "עוברים על ההודעות ומסכמים מחדש. נודיע לך כשנסיים."
                    },
                )
            }
        }.start()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("לסכם מחדש") },
        text = {
            Text(
                "נקרא שוב את ההודעות" +
                    (if (io.github.tpinchasi.perfectspouse.WhatsAppLink.active(context) && whatsApp) ", ישירות מוואטסאפ," else "") +
                    " עם התמונות, הסרטונים וההודעות הקוליות, ונכתוב את הסיכום מחדש. מאיזה זמן?",
            )
        },
        confirmButton = {
            Row {
                TextButton(onClick = { start(io.github.tpinchasi.perfectspouse.CatchUp.Period.TODAY) }) { Text("היום") }
                TextButton(onClick = { start(io.github.tpinchasi.perfectspouse.CatchUp.Period.WEEK) }) { Text("השבוע") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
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
                            n.source == io.github.tpinchasi.perfectspouse.Reminders.MANUAL -> "הוספת ביד " + Dates.day(n.time)
                            else -> "בוואטסאפ " + Dates.day(n.time)
                        },
                    )
                }
            }
            if (notes.size > 6) TextButton(onClick = { all = !all }, Modifier.padding(horizontal = 6.dp)) {
                Text(if (all) "להסתיר" else "להציג הכול (${notes.size})")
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
            }) { Text("שמירה") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

/** What the user wrote about the person, read-only. */
@Composable
private fun AboutView(name: String, p: ContactProfile) {
    val shown = listOf(
        "מי ${Dates.bidi(name)} עבורך" to p.about,
        "אילו אירועים לשמור?" to if (p.noEvents) "בלי" else p.events,
        "אילו משימות לשמור?" to if (p.noTasks) "בלי" else p.tasks,
        "על מה להתריע לך?" to if (p.alertsOn) p.alertAbout else "",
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
            SmallNote("ההודעות עדיין יישמרו ויסוכמו כאן. השתקה בוואטסאפ עצמו עוצרת את ההתראות, ואז אין לנו מה לשמור.")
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
            Text("רלוונטי לרשימת קניות", style = MaterialTheme.typography.titleSmall)
            SmallNote("מה ש-${Dates.bidi(name)} יבקש ממך לקנות ייכנס לרשימת הקניות")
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

/** Their settings' ProfileFields, full screen: "לספר" on their page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(name: String) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val group = remember(name) { Chats.isGroup(context, name) }
    var edit by rememberSaveable(stateSaver = ProfileSaver) { mutableStateOf(Profiles.load(context, name)) }
    // Leaving the screen keeps what was written (back or "שמירה").
    fun saveAndBack() {
        saveProfile(context, name, edit)
        nav.back()
    }
    androidx.activity.compose.BackHandler(onBack = ::saveAndBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (group) Dates.bidi(name) else "על ${Dates.bidi(name)}") },
                navigationIcon = { IconButton(onClick = ::saveAndBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") } },
                actions = { TextButton(onClick = ::saveAndBack) { Text("שמירה") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ProfileFields(name, group, edit) { edit = it }
            if (Models.summaryModelFile(context) == null) SmallNote("הסיכומים יתחילו כשההכנה תסתיים.")
        }
    }
}

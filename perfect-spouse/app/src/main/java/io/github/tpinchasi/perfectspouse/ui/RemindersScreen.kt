package io.github.tpinchasi.perfectspouse.ui

import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.ChatMessage
import io.github.tpinchasi.perfectspouse.SignUps
import io.github.tpinchasi.perfectspouse.GoogleSheets
import io.github.tpinchasi.perfectspouse.GoogleAccess
import io.github.tpinchasi.perfectspouse.CalendarSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Reminders
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

private enum class Bucket(val title: String) {
    OVERDUE("באיחור"), TODAY("היום"), TOMORROW("מחר"), WEEK("השבוע"), LATER("בהמשך"), UNDATED("בלי מועד"), DONE("הושלמו")
}

private fun bucket(t: io.github.tpinchasi.perfectspouse.ChatTask, now: Long): Bucket? {
    if (t.done) return Bucket.DONE
    val whenMs = t.at ?: t.due ?: return Bucket.UNDATED
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val day = Instant.ofEpochMilli(whenMs).atZone(zone).toLocalDate()
    return when {
        // Events archive themselves once they're over; reminders stay until done.
        t.event && day.isBefore(today) -> null
        !t.event && whenMs < now -> Bucket.OVERDUE
        day == today -> Bucket.TODAY
        day == today.plusDays(1) -> Bucket.TOMORROW
        // Hebrew weeks end on Saturday.
        !day.isAfter(today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))) -> Bucket.WEEK
        else -> Bucket.LATER
    }
}

/** אירועים: every event to come, by date (UX review round 3, 27.10.2026: H7;
 *  it was "כל האירועים", a screen of its own, and the home's list by day).
 *  Opened from an event's notification, it points the event out. */
@Composable
fun EventsScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val owner = remember(refresh) { MyVoice.load(context).name }
    val items by loaded(refresh, emptyList<People.Item>()) { People.items(context) }
    var sheet by remember { mutableStateOf<People.Item?>(null) }
    val highlight = nav.highlight.value
    val now = System.currentTimeMillis()
    val groups = items.filter { it.task.event && !it.task.done }.groupBy { bucket(it.task, now) }.filterKeys { it != null }.mapKeys { it.key!! }
    // The list's rows, so that an event's position is known (to scroll to it).
    val rows = buildList<Any> {
        for (b in Bucket.entries) {
            val list = groups[b].orEmpty().sortedBy { it.task.at ?: it.task.due ?: Long.MAX_VALUE }
            if (list.isEmpty()) continue
            add(b)
            addAll(list)
        }
    }
    val listState = rememberLazyListState()
    val currentRows by androidx.compose.runtime.rememberUpdatedState(rows)

    LazyColumn(Modifier.fillMaxSize().padding(padding), state = listState, contentPadding = PaddingValues(bottom = 96.dp)) {  // room for the voice button
        item { TabHeader("אירועים", onSettings = null, search = true) }
        if (rows.isEmpty()) item { EmptyState(Icons.Default.Event, "אין אירועים קרובים", "כשיעלה אירוע בשיחה או בהודעה, הוא יופיע כאן.") }
        items(rows, key = { r -> if (r is People.Item) r.person + "\u0001" + r.task.id else (r as Bucket).name }) { r ->
            when (r) {
                is Bucket -> SectionTitle(r.title, Modifier.padding(horizontal = 16.dp))
                is People.Item -> SwipeItem(r) { ReminderRow(r, owner, { on -> markDone(context, nav, r.person, r.task, on) }, { sheet = r }, highlight = r.task.id == highlight) }
            }
        }
    }
    // Opened from an event's notification: show it, then stop pointing it out.
    LaunchedEffect(highlight, items) {
        if (highlight == null || items.isEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(100)
        val index = currentRows.indexOfFirst { it is People.Item && it.task.id == highlight }
        if (index >= 0) listState.animateScrollToItem(index + 1)
        kotlinx.coroutines.delay(3000)
        nav.highlight.value = null
    }
    sheet?.let { ReminderSheet(it, onDismiss = { sheet = null }) }
}

/** A task or an event changed: said, with "שינוי" (its sheet again, as it is now) and "ביטול" (UX review round 3, 27.10.2026). */
fun Nav.tellItem(context: android.content.Context, message: String, person: String, id: Long, undo: () -> Unit) =
    tellWithEdit(message, edit = { editing.value = People.items(context).firstOrNull { it.person == person && it.task.id == id } }, undo = undo)

/** A reminder's actions: done, later, a new time, its reminders, where it
 *  came from, delete. `askWhen`: opened to add a reminder ("להזכיר לי", from
 *  the notification that told of the task), at "מתי להזכיר?". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderSheet(item: People.Item, askWhen: Boolean = false, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val t = item.task
    var snoozing by remember { mutableStateOf(askWhen && !t.event) }
    var leadPicking by remember { mutableStateOf(false) }
    var sharingTask by remember { mutableStateOf(false) }
    val settings = remember { io.github.tpinchasi.perfectspouse.Settings.load(context) }
    // The heads-up before it: its own, or Settings'.
    val lead = t.lead ?: if (t.event) settings.eventLeadMinutes else settings.taskLeadMinutes
    var repeating by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    // "שינוי מועד לתזכורת": a new time, or none (UX review, 21.10.2026).
    var reminderMenu by remember { mutableStateOf(false) }
    // "שיוך לקבוצת משימות": which group (the shopping list, or one of the user's lists).
    var grouping by remember { mutableStateOf(false) }
    // "מה יצר את האירוע?": its reason and the messages it came from (Chats.withSources).
    var whyOpen by remember { mutableStateOf(false) }
    fun openSource() {
        onDismiss()
        when {
            t.source.startsWith("call:") -> nav.call(t.source.removePrefix("call:"))
            t.source == Reminders.MANUAL -> nav.person(item.person)
            else -> nav.messages(item.person, t.to)
        }
    }
    var converting by remember { mutableStateOf(false) }
    // "עריכה": its words, and whose it is (asked for, 10.11.2026: the model's words were sometimes wrong).
    var editingText by remember { mutableStateOf(false) }
    val inCalendar = remember { CalendarSync.isIn(context, item.person, t) }
    val rule = io.github.tpinchasi.perfectspouse.Repeat.decode(t.repeat)
    val suggested = io.github.tpinchasi.perfectspouse.Repeat.decode(t.repeatSuggested)
    fun changed() {
        Jobs.changes.value++
        onDismiss()
    }
    fun snooze(at: Long, label: String) {
        Chats.setDue(context, item.person, t, at)
        nav.tellItem(context, "נזכיר לך $label", item.person, t.id) { Chats.restoreTask(context, item.person, t); Jobs.changes.value++ }
        changed()
    }
    // Signed up in a sheet by the app (SignUps.Registration): one thing, here and in the sheet (asked for,
    // 24.10.2026). "מחיקה" clears its cell too; "שינוי מועד האירוע" offers the sheet's free rows instead of
    // a date (SignUpSheet with `replacing`: the new cell written, the old one cleared); changed in the sheet
    // by hand, the event follows (Links.refreshSignUps).
    val registration = remember(t.signUp) { SignUps.Registration.decode(t.signUp) }
    var changingSignUp by remember { mutableStateOf<ChatMessage?>(null) }
    val sheetScope = androidx.compose.runtime.rememberCoroutineScope()
    fun changeSignUp() {
        val r = registration ?: return
        val m = Chats.load(context, item.person)?.messages?.lastOrNull { GoogleSheets.id(it.media?.source.orEmpty()) == r.sheetId }
        if (m != null) changingSignUp = m else nav.tell("ההודעה עם הקישור לגיליון כבר לא כאן")
    }
    /** Deleted here; from the sheet too if `cleared` (by `token`). `why`: Google didn't let us try. */
    fun deleted(r: SignUps.Registration, token: String?, cleared: Boolean, why: String? = null) {
        Chats.setTask(context, item.person, t, null)
        nav.tell(
            when {
                cleared -> "נמחק, גם מהגיליון"
                why != null -> "נמחק כאן, לא מהגיליון: " + why.trimEnd('.') + ". כדאי לפתוח את הגיליון ולמחוק בעצמך"
                else -> "נמחק כאן. בגיליון לא מצאנו את הרישום, או שלא הצלחנו למחוק: כדאי לפתוח אותו"
            },
        ) {
            Chats.restoreTask(context, item.person, t)
            if (cleared && token != null) sheetScope.launch {
                withContext(Dispatchers.IO) { runCatching { GoogleSheets.signUp(token, r.sheetId, r.range, r.text) } }
            }
            Jobs.changes.value++
        }
        changed()
    }
    val clearFromSheet = rememberGoogleAuth(
        GoogleAccess.SHARING, onFail = { why -> registration?.let { deleted(it, null, false, why) } }, pickFile = registration?.sheetId, what = "למחוק מהגיליון",
    ) { token ->
        val r = registration ?: return@rememberGoogleAuth
        sheetScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { GoogleSheets.undo(token, r.sheetId, r.range, r.text) }.getOrDefault(false) }
            deleted(r, token, ok)
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        // Scrolls: with "עריכה" and "זו לא משימה" (0.9.49), a task with a reminder had "מחיקה" below the screen (11.11.2026).
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(bottom = 24.dp)) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    taskText(t, MyVoice.load(context).name), style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.clickable(onClickLabel = "עריכה") { editingText = true },
                )
                if (t.cancelled) Text("לא מתקיים", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                Text(Reminders.origin(item.person, t, item.via), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                (t.at ?: t.due)?.let { Text(if (t.at != null && !t.timed) Dates.day(it) else Dates.dayAndTime(it), style = MaterialTheme.typography.bodyMedium) }
                registration?.let {
                    Text(
                        "רשום בגיליון בשם ״${Dates.bidi(it.text)}״ · שינוי מועד או מחיקה כאן יתעדכנו גם בגיליון",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                rule?.takeIf { !t.event }?.let { Text(it.text, style = MaterialTheme.typography.bodyMedium) }
            }
            if (leadPicking) {
                // The heads-up before it: how long before, or none.
                // The designer's words (UX review round 3, 27.10.2026: I14, I15).
                Text("מתי להזכיר לך?", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                (if (t.event) io.github.tpinchasi.perfectspouse.Settings.EVENT_LEADS else io.github.tpinchasi.perfectspouse.Settings.TASK_LEADS).forEach { m ->
                    Action(
                        if (m == lead) Icons.Default.Check else if (m == 0) Icons.Default.NotificationsOff else Icons.Default.NotificationsActive,
                        if (m == 0) "ללא תזכורת" else Reminders.leadText(m) + " לפני",
                    ) {
                        Chats.setLead(context, item.person, t, m)
                        // When it will ring (UX review, 21.10.2026: "ההתראה הוגדרה ל…"; round 3: "התזכורת נקבעה ל-").
                        val at = (t.at ?: t.due)?.let { it - m * 60_000L }
                        nav.tellItem(
                            context, if (m == 0) "ללא תזכורת" else at?.let { "התזכורת נקבעה ל-" + Dates.dayAndTime(it) } ?: ("נזכיר לך " + Reminders.leadText(m) + " לפני"),
                            item.person, t.id,
                        ) { Chats.setLead(context, item.person, t, t.lead); Jobs.changes.value++ }
                        changed()
                    }
                }
            } else if (repeating) {
                // "חוזר": how often, or not.
                Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                    RepeatChips(rule, said = rule ?: suggested) { r ->
                        Chats.setRepeat(context, item.person, t, r)
                        nav.tellItem(context, r?.let { "התזכורת תחזור " + it.text } ?: "התזכורת לא חוזרת", item.person, t.id) {
                            Chats.restoreTask(context, item.person, t); Jobs.changes.value++
                        }
                        changed()
                    }
                }
            } else if (grouping) {
                // The task goes into the group, as summaries put tasks on lists (Lists.fromTasks); "לבטל" brings it back.
                Text("שיוך לקבוצת משימות", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                val from = item.person.takeIf { it != Reminders.SELF }.orEmpty()
                Action(Icons.Default.Checklist, "רשימת הקניות") {
                    val added = io.github.tpinchasi.perfectspouse.Shopping.add(context, listOf(io.github.tpinchasi.perfectspouse.Shopping.Entry(t.what)), from)
                    Chats.setTask(context, item.person, t, null)
                    nav.tell("הועברה לרשימת הקניות") {
                        added.forEach { io.github.tpinchasi.perfectspouse.Shopping.remove(context, it.id) }
                        Chats.restoreTask(context, item.person, t)
                        Jobs.changes.value++
                    }
                    changed()
                }
                remember { io.github.tpinchasi.perfectspouse.Lists.all(context) }.forEach { l ->
                    Action(Icons.Default.Checklist, l.name) {
                        io.github.tpinchasi.perfectspouse.Lists.add(context, l.id, listOf(t.what), from, System.currentTimeMillis())
                        Chats.setTask(context, item.person, t, null)
                        nav.tell("הועברה ל״${l.name}״") {
                            io.github.tpinchasi.perfectspouse.Lists.restore(context, l)
                            Chats.restoreTask(context, item.person, t)
                            Jobs.changes.value++
                        }
                        changed()
                    }
                }
            } else if (reminderMenu) {
                Text("שינוי מועד לתזכורת", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                Action(Icons.Default.EditCalendar, "שינוי מועד לתזכורת") { reminderMenu = false; picking = true }
                Action(Icons.Default.NotificationsOff, "ביטול התזכורת") {
                    Chats.clearDue(context, item.person, t)
                    // Round 3 (SB9): without "והמשימה נשארת במשימות".
                    nav.tellItem(context, "התזכורת בוטלה", item.person, t.id) { Chats.restoreTask(context, item.person, t); Jobs.changes.value++ }
                    changed()
                }
            } else if (!snoozing) {
                // From the messages: "כל יום שלישי". Repeats only once the user says so.
                if (!t.event && rule == null && suggested != null) {
                    Action(Icons.Default.Repeat, "להפוך לתזכורת חוזרת: " + suggested.text) {
                        Chats.setRepeat(context, item.person, t, suggested)
                        nav.tellItem(context, "התזכורת תחזור " + suggested.text, item.person, t.id) { Chats.restoreTask(context, item.person, t); Jobs.changes.value++ }
                        changed()
                    }
                    Action(Icons.Default.Close, "לא חוזרת") {
                        Chats.setRepeat(context, item.person, t, null)
                        changed()
                    }
                }
                // Taken for cancelled by mistake: back.
                if (t.cancelled) Action(Icons.Default.Restore, "מתקיים בכל זאת") {
                    Chats.setTask(context, item.person, t, false)
                    changed()
                }
                if (!t.event && !t.cancelled) Action(Icons.Default.Check, if (t.done) "סימון כלא בוצע" else "סימון כבוצע") {
                    markDone(context, nav, item.person, t, !t.done)
                    changed()
                }
                // First on משימות (UX review, 21.10.2026).
                if (!t.event && !t.done) Action(if (t.favorite) Icons.Default.Star else Icons.Default.StarBorder, if (t.favorite) "הסרה מהמועדפות" else "סימון כמועדפת") {
                    Chats.setFavorite(context, item.person, t, !t.favorite)
                    // The designer's words (UX review round 3, 27.10.2026: SB10).
                    nav.tellItem(context, if (t.favorite) "המשימה הוסרה מהמועדפים" else "המשימה התווספה למועדפים", item.person, t.id) {
                        Chats.setFavorite(context, item.person, t, t.favorite); Jobs.changes.value++
                    }
                    changed()
                }
                if (!t.event && !t.done && rule == null) Action(Icons.Default.Checklist, "שיוך לקבוצת משימות") { grouping = true }
                // A task rings only if it has a reminder: added here; or its time changed, or taken away,
                // from one "שינוי מועד לתזכורת" (UX review, 21.10.2026: it was "להזכיר לי מאוחר יותר" and "להסיר את התזכורת").
                if (!t.event && !t.done) Action(
                    if (t.due == null) Icons.Default.NotificationsActive else Icons.Default.Snooze,
                    if (t.due == null) "להוסיף תזכורת" else "שינוי מועד לתזכורת",
                ) { if (t.due == null) snoozing = true else reminderMenu = true }
                // A heads-up before an event with a time, or a task whose time was said.
                if (!t.done && !t.quiet && t.timed && (t.event || t.due != null)) Action(
                    Icons.Default.NotificationsActive,
                    // Round 3 (I12): "תזכורת:".
                    "תזכורת: " + (if (lead <= 0) "ללא" else Reminders.leadText(lead) + " לפני") + " · לשנות",
                ) { leadPicking = true }
                if (t.event && !t.done) Action(
                    if (t.quiet) Icons.Default.NotificationsActive else Icons.Default.NotificationsOff,
                    // Round 3 (I11): "ביטול תזכורת לאירוע".
                    if (t.quiet) "להחזיר את התזכורת לאירוע" else "ביטול תזכורת לאירוע",
                ) {
                    Chats.setQuiet(context, item.person, t, !t.quiet)
                    nav.tellItem(context, if (t.quiet) "נזכיר לך את האירוע" else "לא נזכיר לך את האירוע", item.person, t.id) {
                        Chats.setQuiet(context, item.person, t, t.quiet); Jobs.changes.value++
                    }
                    changed()
                }
                // With a sharing group (Sharing): picked here, or shared by its rule.
                val groups = remember { io.github.tpinchasi.perfectspouse.Sharing.groups(context) }
                if (groups.isNotEmpty() && !t.done) {
                    val with = remember { io.github.tpinchasi.perfectspouse.Sharing.groupsOf(context, io.github.tpinchasi.perfectspouse.Sharing.taskRef(item.person, t.id)) }
                    Action(Icons.Default.Group, if (with.isEmpty()) "שיתוף" else "משותף עם " + with.joinToString(", ") { "״${it.name}״" } + " · לשנות") { sharingTask = true }
                }
                // A task's time is its reminder's ("שינוי מועד לתזכורת", above).
                // A turn in a sheet: its free rows, not a date (changeSignUp).
                if (t.event) Action(Icons.Default.EditCalendar, "שינוי מועד האירוע") { if (registration != null) changeSignUp() else picking = true }
                if (registration != null && !t.event) Action(Icons.Default.EditCalendar, "לעבור לשורה אחרת בגיליון") { changeSignUp() }
                // What the model made it, the user changes (20.10.2026): an event rung as a task at its
                // time; a task an event at its time, or at one picked when it has none.
                if (!t.done && !t.cancelled) Action(
                    if (t.event) Icons.Default.TaskAlt else Icons.Default.Event, if (t.event) "להפוך למשימה" else "להפוך לאירוע",
                ) {
                    when {
                        t.event -> {
                            Chats.toTask(context, item.person, t)
                            nav.tellItem(context, "עכשיו זו משימה: " + t.what, item.person, t.id) { Chats.restoreTask(context, item.person, t); Jobs.changes.value++ }
                            changed()
                        }
                        t.due != null -> {
                            Chats.toEvent(context, item.person, t)
                            nav.tellItem(context, "עכשיו זה אירוע: " + t.what + " · " + Dates.dayAndTime(t.due), item.person, t.id) { Chats.restoreTask(context, item.person, t); Jobs.changes.value++ }
                            changed()
                        }
                        else -> converting = true
                    }
                }
                // A task's (round 3, I6: it said "אירוע").
                if (!t.event && !t.done) Action(Icons.Default.Repeat, rule?.let { "חוזר " + it.text + " · לשנות" } ?: "יצירת משימה חוזרת") { repeating = true }
                // In the calendar: it follows the event (CalendarSync); taken out, it isn't added again.
                if (t.event && t.at != null && inCalendar) Action(Icons.Default.EventBusy, "להסיר מהיומן") {
                    calendarScope.launch {
                        withContext(Dispatchers.IO) { CalendarSync.remove(context, item.person, t) }
                        nav.tell("הוסר מהיומן")
                    }
                    onDismiss()
                } else if (t.event && t.at != null) Action(Icons.Default.CalendarMonth, "להוסיף ליומן") {
                    val usual = CalendarSync.defaultCalendar(context)?.takeIf { CalendarSync.calendar(context, it) != null }
                    if (usual != null) calendarScope.launch {
                        val ok = withContext(Dispatchers.IO) { CalendarSync.add(context, item.person, t, usual) }
                        nav.tell(if (ok) "נוסף ליומן" else "לא הצלחנו להוסיף ליומן")
                    } else runCatching {
                        // No calendar chosen yet (Settings → יומן): the calendar app's own screen.
                        context.startActivity(
                            Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                                .putExtra(CalendarContract.Events.TITLE, t.what)
                                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, t.at)
                                .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, !t.timed),
                        )
                    }
                    onDismiss()
                }
                Action(Icons.Default.Edit, "עריכה") { editingText = true }
                if (item.person != Reminders.SELF) Action(Icons.AutoMirrored.Filled.OpenInNew, if (t.event) "מה יצר את האירוע?" else "מה יצר את המשימה?") {
                    if (t.why != null || t.sources.isNotEmpty()) whyOpen = true else openSource()
                }
                // A repeating one: this time only, or all of them.
                if (rule != null && !t.event && !t.done) Action(Icons.Default.SkipNext, "לדלג על הפעם הזו") {
                    markDone(context, nav, item.person, t, true)
                    changed()
                }
                // Not a task at all: gone, and not made again from what's summarized later (asked for, 10.11.2026).
                if (item.person != Reminders.SELF && t.source != Reminders.MANUAL && !t.done) Action(Icons.Default.Close, if (t.event) "זה לא אירוע" else "זו לא משימה") {
                    Chats.dismiss(context, item.person, t)
                    nav.tell(if (t.event) "נמחק. לא ניצור אותו שוב" else "נמחקה. לא ניצור אותה שוב") { Chats.restoreTask(context, item.person, t); Jobs.changes.value++ }
                    changed()
                }
                Action(Icons.Default.Delete, if (rule != null && !t.event) "מחיקת כל הפעמים" else "מחיקה") {
                    if (registration != null) clearFromSheet()
                    else {
                        deleteItem(context, nav, item.person, t)
                        changed()
                    }
                }
            } else {
                val now = java.time.ZonedDateTime.now()
                if (t.due == null) Text("מתי להזכיר?", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                Action(Icons.Default.Snooze, "בעוד שעה") { snooze(System.currentTimeMillis() + Reminders.SNOOZE_MS, "בעוד שעה") }
                if (now.hour < 19) Action(Icons.Default.Snooze, "הערב ב-20:00") {
                    snooze(now.withHour(20).withMinute(0).withSecond(0).toInstant().toEpochMilli(), "הערב ב-20:00")
                }
                Action(Icons.Default.Snooze, "מחר ב-9:00") {
                    snooze(now.plusDays(1).withHour(9).withMinute(0).withSecond(0).toInstant().toEpochMilli(), "מחר ב-9:00")
                }
                Action(Icons.Default.EditCalendar, "לבחור מועד…") { picking = true }
            }
        }
    }
    if (editingText) EditTaskDialog(item, onDismiss = { editingText = false }) { what, who ->
        editingText = false
        Chats.setText(context, item.person, t, what, who)
        nav.tellItem(context, "נשמר: " + what.trim(), item.person, t.id) { Chats.restoreTask(context, item.person, t); Jobs.changes.value++ }
        changed()
    }
    if (sharingTask) ShareWithSheet(io.github.tpinchasi.perfectspouse.Sharing.taskRef(item.person, t.id), t.what) { sharingTask = false; onDismiss() }
    changingSignUp?.let { m -> SignUpSheet(item.person, m, replacing = t) { changingSignUp = null; changed() } }
    // A task with no time made an event: when?
    if (converting) {
        DueTimePicker(null, onDismiss = { converting = false }) { at ->
            converting = false
            Chats.toEvent(context, item.person, t, at, timed = true)
            nav.tellItem(context, "עכשיו זה אירוע: " + t.what + " · " + Dates.dayAndTime(at), item.person, t.id) { Chats.restoreTask(context, item.person, t); Jobs.changes.value++ }
            changed()
        }
    }
    if (whyOpen) AlertDialog(
        onDismissRequest = { whyOpen = false },
        title = { Text(if (t.event) "מה יצר את האירוע?" else "מה יצר את המשימה?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                t.why?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (t.sources.isNotEmpty()) {
                    // Said out loud at home (VoiceRequests): not from messages, and no messages to go to.
                    val label = when {
                        t.source.startsWith("call:") -> "מהשיחה:"
                        t.source == Reminders.VOICE -> "נאמר בקול:"
                        else -> "מההודעות:"
                    }
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    t.sources.forEach { Text(io.github.tpinchasi.perfectspouse.Chats.shownSource(it), style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = {
            if (t.source == Reminders.VOICE) TextButton(onClick = { whyOpen = false }) { Text("סגירה") }
            else TextButton(onClick = { whyOpen = false; openSource() }) { Text(if (t.source.startsWith("call:")) "לשיחה" else "לכל ההודעות") }
        },
        dismissButton = { if (t.source != Reminders.VOICE) TextButton(onClick = { whyOpen = false }) { Text("סגירה") } },
    )
    if (picking) {
        DueTimePicker(t.at ?: t.due, onDismiss = { picking = false }) { at ->
            picking = false
            // A task's new time is when it's to be done ("לשנות מועד"): its heads-up comes before.
            Chats.setDue(context, item.person, t, at, ownTime = true)
            val early = if (!t.event && lead > 0) ", ו" + Reminders.leadText(lead) + " לפני" else ""
            nav.tell("נזכיר לך " + Dates.dayAndTime(if (t.event) Chats.eventReminder(at, true) else at) + early)
            changed()
        }
    }
}

@Composable
private fun Action(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) }, leadingContent = { Icon(icon, null) }, modifier = Modifier.clickableRow(onClick),
        colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
    )
}

/** A date, then a time (24-hour), in Hebrew; `onPicked` gets epoch ms. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DueTimePicker(initial: Long?, onDismiss: () -> Unit, onPicked: (Long) -> Unit) {
    val zone = ZoneId.systemDefault()
    val start = initial?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: java.time.ZonedDateTime.now(zone).plusHours(1)
    val dateState = rememberDatePickerState(
        initialSelectedDateMillis = start.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    var date by remember { mutableStateOf<LocalDate?>(null) }
    val timeState = rememberTimePickerState(start.hour, start.minute, is24Hour = true)
    if (date == null) {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = {
                    date = dateState.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                }) { Text("להמשיך") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
        ) { DatePicker(dateState, showModeToggle = false) }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("באיזו שעה?") },
            // The clock's numbers are laid out the usual way, whatever the language.
            text = { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { TimePicker(timeState) } },
            confirmButton = {
                TextButton(onClick = {
                    onPicked(date!!.atTime(LocalTime.of(timeState.hour, timeState.minute)).atZone(zone).toInstant().toEpochMilli())
                }) { Text("שמירה") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
        )
    }
}

/** A reminder the user adds by hand, for `person`. */
@Composable
fun AddReminderDialog(person: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    var what by remember { mutableStateOf("") }
    var due by remember { mutableStateOf<Long?>(null) }
    var picking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("תזכורת חדשה") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    what, { what = it }, Modifier.fillMaxWidth(), label = { Text("על מה להזכיר?") },
                    placeholder = { Text("למשל: להזמין שולחן לסוף השבוע") },
                )
                TextButton(onClick = { picking = true }) { Text(due?.let { "מתי: " + Dates.dayAndTime(it) } ?: "להוסיף מועד") }
            }
        },
        confirmButton = {
            TextButton(enabled = what.isNotBlank(), onClick = {
                val added = Chats.addTask(context, person, what, due)
                Jobs.changes.value++
                // "שינוי" and "ביטול" beside it (UX review round 3, 27.10.2026).
                nav.tellItem(context, "התווספה משימה: " + added.what, person, added.id) {
                    Chats.setTask(context, person, added, null)
                    Jobs.changes.value++
                }
                onDismiss()
            }) { Text("שמירה") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
    if (picking) DueTimePicker(due, onDismiss = { picking = false }) { due = it; picking = false }
}

/** Adding or taking out an event from the calendar outlives the sheet. */
private val calendarScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)

/** "עריכה": a task's or an event's words, and, a task's, whose it is: the user, the person it came
 *  from (a group: everyone in it), or whoever the model said. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun EditTaskDialog(item: People.Item, onDismiss: () -> Unit, onSave: (what: String, who: String) -> Unit) {
    val context = LocalContext.current
    val t = item.task
    var what by remember { mutableStateOf(t.what) }
    val owner = remember { MyVoice.load(context).name }
    val mine = Reminders.isMine(t.who, owner)
    var who by remember { mutableStateOf(if (mine) "אני" else t.who) }
    val group = remember(item.person) { item.person != Reminders.SELF && Chats.isGroup(context, item.person) }
    val choices = remember(t.id) {
        listOfNotNull(
            "אני",
            item.person.takeIf { it != Reminders.SELF && !group },
            Chats.EVERYONE.takeIf { group },
            t.who.trim().takeIf { it.isNotEmpty() && !mine },
        ).distinct()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (t.event) "עריכת האירוע" else "עריכת המשימה") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(what, { what = it }, Modifier.fillMaxWidth(), label = { Text(if (t.event) "מה" else "מה לעשות") })
                if (!t.event && choices.size > 1) {
                    Text("של מי", style = MaterialTheme.typography.labelLarge)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        choices.forEach { c -> FilterChip(selected = who == c, onClick = { who = c }, label = { Text(c) }) }
                    }
                }
                t.original?.let {
                    Text("נוצר במקור: " + it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(enabled = what.isNotBlank(), onClick = { onSave(what, if (t.event) t.who else who) }) { Text("שמירה") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

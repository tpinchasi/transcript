package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tpinchasi.perfectspouse.Links
import io.github.tpinchasi.perfectspouse.ChatMessage
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.CutCalls
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.WhatsAppLink
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Reminders
import io.github.tpinchasi.perfectspouse.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

private const val DAY_MS = 24 * 3600_000L

/** בקרוב's days: what's late, today, tomorrow, the rest of the week. */
private enum class Day(val title: String) { LATE("באיחור"), TODAY("היום"), TOMORROW("מחר"), WEEK("השבוע") }

private data class SoonData(
    val owner: String = "",
    val people: Int = 0,
    val days: Map<Day, List<People.Item>> = emptyMap(),
    /** After this week: in "כל התזכורות". */
    val later: Int = 0,
    /** The user's tasks: no day and time (TasksScreen). */
    val openTasks: Int = 0,
    val missing: List<Health.Item> = emptyList(),
    /** WhatsApp read directly, not linked nor turned down: offered here, it was only in Settings. */
    val offerWhatsApp: Boolean = false,
    /** Calls and chats waiting for the summary model (Backlog). */
    val waitingForModel: Int = 0,
    /** A call has "דובר 1" in it and the app doesn't know the user's voice. */
    val offerVoice: Boolean = false,
    /** Calls of the last 48 hours only partly transcribed (Settings.callMinutes): their rest, offered. */
    val cutCalls: List<CutCalls.Call> = emptyList(),
    /** Invitations to sharing groups, in messages (chat → invitation). */
    val invites: List<Pair<String, io.github.tpinchasi.perfectspouse.Sharing.Invite>> = emptyList(),
    /** Sharing groups their owners closed, waiting for the user's choice. */
    val closedGroups: List<io.github.tpinchasi.perfectspouse.Sharing.Group> = emptyList(),
    /** What sharing groups' rules suggest, waiting for a yes: (group, how many). */
    val suggested: List<Pair<String, Int>> = emptyList(),
    /** Sheets to sign up in, linked in chats lately (Links.offered): chat → the message with the link. */
    val signUps: List<Pair<String, ChatMessage>> = emptyList(),
    val tourSeen: Boolean = true,
    val loaded: Boolean = false,
)

/** When it is: an event's time, else when to be reminded. */
fun whenOf(item: People.Item): Long? = item.task.at ?: item.task.due

private fun load(context: android.content.Context): SoonData {
    val owner = MyVoice.load(context).name
    val now = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    fun start(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    val today = LocalDate.now()
    val items = People.items(context).filter { !it.task.done && Reminders.isMine(it.task, owner) }
    val dated = items.filter { whenOf(it) != null }.sortedBy { whenOf(it) }
    fun dayOf(i: People.Item): Day? {
        val t = whenOf(i)!!
        return when {
            // An event that's over is past, not late; a reminder not done is late.
            t < start(today) -> if (i.task.event) null else Day.LATE
            t < start(today.plusDays(1)) -> if (!i.task.event && t < now) Day.LATE else Day.TODAY
            t < start(today.plusDays(2)) -> Day.TOMORROW
            t < start(today.plusDays(8)) -> Day.WEEK
            else -> null
        }
    }
    val days = dated.groupBy { dayOf(it) }
    val voice = MyVoice.load(context)
    val missing = Health.problems(context, banner = true)
    return SoonData(
        owner = owner,
        people = Settings.load(context).autoContacts.size,
        days = Day.entries.associateWith { days[it].orEmpty() }.filterValues { it.isNotEmpty() },
        // What "כל האירועים" adds: events past the week.
        later = dated.count { it.task.event && whenOf(it)!! >= start(today.plusDays(8)) },
        openTasks = items.count { !it.task.event && it.task.due == null },
        missing = missing,
        waitingForModel = io.github.tpinchasi.perfectspouse.Backlog.waitingChats(context).size + io.github.tpinchasi.perfectspouse.Backlog.waitingCalls(context).size,
        offerWhatsApp = !WhatsAppLink.linked(context) && !WhatsAppLink.declined(context) &&
            listOf("com.whatsapp", "com.whatsapp.w4b").any { runCatching { context.packageManager.getPackageInfo(it, 0) }.isSuccess },
        offerVoice = !voice.hasVoice && !context.getSharedPreferences("onboarding", 0).getBoolean("voiceOfferDismissed", false) &&
            People.news(context, since = now - 7 * DAY_MS).any { it is People.Entry.Call && it.transcript?.speakers?.any { s -> s.startsWith("Speaker ") } == true },
        tourSeen = context.getSharedPreferences("onboarding", 0).getBoolean("tourSeen", false),
        cutCalls = runCatching { CutCalls.offered(context) }.getOrDefault(emptyList()),
        invites = runCatching { io.github.tpinchasi.perfectspouse.Sharing.pendingInvites(context) }.getOrDefault(emptyList()),
        closedGroups = runCatching { io.github.tpinchasi.perfectspouse.Sharing.groups(context).filter { it.closed } }.getOrDefault(emptyList()),
        suggested = runCatching {
            io.github.tpinchasi.perfectspouse.Sharing.groups(context).map { it.name to io.github.tpinchasi.perfectspouse.Sharing.suggestions(context, it.id).size }.filter { it.second > 0 }
        }.getOrDefault(emptyList()),
        signUps = runCatching { Chats.all(context).flatMap { c -> Links.offered(c, now).map { c.name to it } } }.getOrDefault(emptyList()),
        loaded = true,
    )
}

/** "בוקר טוב, תומר", by the hour. */
fun greeting(name: String): String {
    val hello = when (java.time.LocalTime.now().hour) {
        in 5..11 -> "בוקר טוב"
        in 12..16 -> "צהריים טובים"
        in 17..21 -> "ערב טוב"
        else -> "לילה טוב"
    }
    return if (name.isBlank()) hello else "$hello, ${Dates.bidi(name)}"
}

/** The three things first start asks (OnboardingScreen), as one question each. */
private val ASKS = mapOf(
    Health.Item.WHATSAPP to "שננטר הודעות וואטסאפ ו-SMS?",
    Health.Item.RECORDINGS to "שנתחיל לסכם שיחות רלוונטיות?",
    Health.Item.NOTIFICATIONS to "שנשלח לך תזכורות על אירועים?",
    Health.Item.BATTERY to "שהסיכומים יקרו לבד, גם ברקע?",
    Health.Item.FILES to "שנקרא גם הודעות קוליות ותמונות?",
    Health.Item.CALL_START to "שנדע מתי שיחה מתחילה?",
    Health.Item.ALARMS to "שתזכורות יגיעו בדקה המדויקת?",
    Health.Item.SMS to "שנביא גם הודעות SMS קודמות?",
)

/**
 * בקרוב (was היום; the designer's, 17.10.2026): reminders and events with a
 * day and a time, by day: היום, מחר, השבוע; a day with nothing is left out.
 * Tasks without a day are counted in one line that opens משימות. Something
 * missing is one quiet line each. Before anyone is followed, first start's
 * end: the one next step, the download, which permissions are on.
 */
@Composable
fun SoonScreen(padding: PaddingValues, onTour: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val data by loaded(refresh, SoonData(), cache = "soon") { load(context) }
    var status by remember { mutableStateOf<Models.Status?>(null) }
    Ticker(2000) { status = withContext(Dispatchers.IO) { Models.status(context) } }
    val running by Jobs.running.collectAsState()
    val queue by Jobs.queue.collectAsState()
    val chats by Jobs.chats.collectAsState()
    var sheet by remember { mutableStateOf<People.Item?>(null) }
    var recordVoice by remember { mutableStateOf(false) }
    var cutOpen by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf<io.github.tpinchasi.perfectspouse.Sharing.Invite?>(null) }
    var suggesting by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf<io.github.tpinchasi.perfectspouse.Sharing.Group?>(null) }
    /** A linked sheet of turns, to sign up in (SignUpSheet): its chat and the message. */
    var signingUp by remember { mutableStateOf<Pair<String, ChatMessage>?>(null) }
    // The sign-up sheets linked lately, as they are now (read again if older than two minutes): the offer comes and goes with them.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { Links.refreshAllSignUps(context, Links.OPENED) } }
    }
    // On their way already: not offered.
    val cutCalls = data.cutCalls.filter { it.recording.id !in queue && running?.recordingId != it.recording.id }
    val first = data.loaded && data.people == 0
    fun fix(item: Health.Item) = nav.fix(SetupStep.of(item))
    fun tour() {
        context.getSharedPreferences("onboarding", 0).edit().putBoolean("tourSeen", true).apply()
        onTour()
    }
    // "מי ומה" asks first (UX review, 21.10.2026).
    var askTour by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().padding(padding),
        // At the bottom, room for the voice button.
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item {
            TabHeader(
                if (first) (if (data.owner.isBlank()) "הי, טוב שבאת!" else "הי ${Dates.bidi(data.owner)}, טוב שבאת!") else greeting(data.owner),
                onSettings = { nav.settings() }, date = true, search = true,
                // Always there (UX review, 21.10.2026: it had gone once the tour was seen).
                extra = { Pill("מי ומה", { askTour = true }) },
            )
        }
        if (!data.loaded) return@LazyColumn
        if (first) {
            item { FirstSteps(data, status) }
            return@LazyColumn
        }

        // Something missing: one line each, the three first start asks
        // first. What stopped working (auto-record off, WhatsApp unlinked)
        // says so, with "לאפשר" (WhatsApp unlinked: "לחבר").
        val lines = data.missing.sortedBy { if (it in ASKS.keys.take(3)) 0 else 1 }.take(3)
        if (lines.isNotEmpty() || data.offerWhatsApp) item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                lines.forEach { m ->
                    ASKS[m]?.let { QuietLine(it, "לאפשר", { fix(m) }) }
                        ?: QuietLine(Health.problem(context, m), if (m == Health.Item.WHATSAPP_LINK) "לחבר" else "לאפשר", { fix(m) })
                }
                // Its screen says what it gives and risks; "לדלג" there turns it down.
                if (data.offerWhatsApp) QuietLine("שנקרא גם את מה שענית בוואטסאפ, וצ׳אטים מושתקים?", "לחבר", { nav.fix(SetupStep.WHATSAPP_LINK) })
            }
        }
        status?.takeIf { !it.ready }?.let { s -> item { DownloadLine(s, Modifier.padding(horizontal = 20.dp)) { Models.allowMobileData(context) } } }
        // What asked for meanwhile waits for it, and says so.
        if (data.waitingForModel > 0 && status?.ready != true) item {
            QuietLine(
                Dates.plural(data.waitingForModel, "סיכום אחד מחכה להורדה", "2 סיכומים מחכים להורדה", "{n} סיכומים מחכים להורדה"),
                "לפרטים", { nav.work() }, Modifier.padding(horizontal = 20.dp),
            )
        }
        // Someone invited the user to share (a link in their message).
        data.invites.firstOrNull()?.let { (chat, invite) ->
            item {
                QuietLine(
                    Dates.bidi(chat) + " הזמין/ה אותך לרשימה המשותפת ״${invite.name.ifBlank { "שיתוף" }}״",
                    "להצטרף", { joining = invite }, Modifier.padding(horizontal = 20.dp),
                )
            }
        }
        // A sheet to sign up in, linked in a chat lately (Links.offered; the same line on the chat's page). Asked
        // for, 24.10.2026: it was only there. "להתעלם" drops it from both.
        data.signUps.forEach { (chat, m) ->
            item {
                QuietLine(
                    Links.offer(m, chat), "להירשם", { signingUp = chat to m }, Modifier.padding(horizontal = 20.dp),
                    second = "להתעלם" to {
                        Chats.updateMessage(context, chat, m) { it.copy(media = it.media?.copy(ignored = true)) }
                        Jobs.changes.value++
                        nav.tell("לא נציע להירשם בגיליון הזה") {
                            Chats.updateMessage(context, chat, m) { it.copy(media = it.media?.copy(ignored = false)) }
                            Jobs.changes.value++
                        }
                    },
                )
            }
        }
        // A sharing group its owner closed: what to do with what came from it.
        data.closedGroups.firstOrNull()?.let { g ->
            item {
                QuietLine(
                    "״${g.name}״ נסגרה" + (if (g.closedBy.isNotBlank()) " על ידי ${Dates.bidi(g.closedBy)}" else ""),
                    "לבחור", { settling = g }, Modifier.padding(horizontal = 20.dp),
                )
            }
        }
        // What a sharing group's rule found: shared only with a yes (SuggestionsSheet).
        if (data.suggested.isNotEmpty()) item {
            val n = data.suggested.sumOf { it.second }
            QuietLine(
                Dates.plural(n, "משימה או אירוע אחד מתאים לשיתוף", "2 משימות ואירועים מתאימים לשיתוף", "{n} משימות ואירועים מתאימים לשיתוף") +
                    (data.suggested.singleOrNull()?.let { " עם ״${it.first}״" } ?: ""),
                "לבחור", { suggesting = true }, Modifier.padding(horizontal = 20.dp),
            )
        }
        if (cutCalls.isNotEmpty()) item {
            QuietLine(
                Dates.plural(cutCalls.size, "שיחה אחת תומללה רק בחלקה", "2 שיחות תומללו רק בחלקן", "{n} שיחות תומללו רק בחלקן"),
                "לבחור", { cutOpen = true }, Modifier.padding(horizontal = 20.dp),
            )
        }
        running?.takeIf { it.recordingId != Jobs.LIVE_CALL }?.let { job ->
            item {
                WorkLine(Jobs.title(job), job.fraction, queue.count { it != Jobs.LIVE_CALL } + chats.size, Modifier.padding(horizontal = 20.dp)) { nav.work() }
            }
        }

        if (data.openTasks > 0) item {
            WhiteCard(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp).fillMaxWidth().tourTarget(TourSpot.OPEN_TASKS), onClick = { nav.home(Tab.TASKS) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Checklist, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(10.dp))
                    Text(Dates.plural(data.openTasks, "משימה פתוחה אחת", "2 משימות פתוחות", "{n} משימות פתוחות"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, tint = MaterialTheme.colorScheme.outline)
                }
            }
        }

        if (data.days.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp).tourTarget(TourSpot.SOON_LIST), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.EventNote, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.outline)
                    Text("עוד אין כאן משימות או תזכורות", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    Text(
                        "בינתיים אפשר להוסיף תזכורת בקול, בכפתור המיקרופון.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            // One block, so the tour can light all of it (a week's worth: short).
            item {
                Column(Modifier.padding(horizontal = 20.dp).tourTarget(TourSpot.SOON_LIST)) {
                    data.days.forEach { (day, list) ->
                        DayTitle(day.title)
                        list.forEach { item -> SoonRow(item, day, data.owner) { sheet = item } }
                    }
                }
            }
        }
        item {
            Text(
                if (data.later > 0) "עוד ${data.later} בהמשך · כל האירועים" else "כל האירועים",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().clickable { nav.reminders() }.padding(horizontal = 20.dp, vertical = 16.dp),
            )
        }
        if (data.offerVoice) item {
            WhiteCard(Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.RecordVoiceOver, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(10.dp))
                    Text("נלמד לזהות את הקול שלך?", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                }
                Text(
                    "בשיחות כתוב עכשיו ״דובר 1״. הקלטה של 30 שניות, ובמקומו יופיע " + (if (data.owner.isNotEmpty()) Dates.bidi(data.owner) else "השם שלך") + ".",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                )
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("להקליט", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.clickable { recordVoice = true }.padding(vertical = 8.dp))
                    Text("לא עכשיו", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, modifier = Modifier.clickable {
                        context.getSharedPreferences("onboarding", 0).edit().putBoolean("voiceOfferDismissed", true).apply()
                        Jobs.changes.value++
                    }.padding(vertical = 8.dp))
                }
            }
        }
    }
    sheet?.let { ReminderSheet(it, onDismiss = { sheet = null }) }
    if (recordVoice) VoiceRecordDialog { recordVoice = false }
    joining?.let { JoinSheet(it) { joining = null; Jobs.changes.value++ } }
    if (suggesting) SuggestionsSheet(null) { suggesting = false; Jobs.changes.value++ }
    settling?.let { ClosedGroupDialog(it) { settling = null; Jobs.changes.value++ } }
    signingUp?.let { (chat, m) -> SignUpSheet(chat, m) { signingUp = null; Jobs.changes.value++ } }
    if (cutOpen) WholeCallsDialog(cutCalls, onDismiss = { cutOpen = false })
    if (askTour) androidx.compose.material3.AlertDialog(
        onDismissRequest = { askTour = false },
        text = { Text("רוצה שנראה לך מה אפשר לעשות כאן ואיפה נמצא כל דבר?", style = MaterialTheme.typography.bodyLarge) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { askTour = false; tour() }) { Text("תראו לי") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { askTour = false }) { Text("לא עכשיו") } },
    )
}

/**
 * A reminder or an event in בקרוב: its time on the side (an event this week:
 * its day's block, the time at the end), what, what goes with it, and where
 * it came from as an icon. Opens its sheet (done, change, delete).
 */
@Composable
private fun SoonRow(item: People.Item, day: Day, owner: String, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val t = item.task
    val ms = whenOf(item)!!
    val timed = t.at == null || t.timed
    val late = day == Day.LATE
    val parts = item.parts.filter { !it.done }
    val label = listOfNotNull(
        taskText(t, owner), parts.joinToString(", ") { it.what }.ifEmpty { null },
        if (timed) Dates.dayAndTime(ms) else Dates.day(ms), if (late) "באיחור" else null,
        Reminders.origin(item.person, t, item.via),
    ).joinToString(". ")
    Column(modifier.clickable(onClickLabel = "לפתוח", onClick = onOpen).semantics(mergeDescendants = true) { contentDescription = label }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 11.dp), verticalAlignment = Alignment.Top) {
            if (day == Day.WEEK) DateBlock(ms)
            else Text(
                when {
                    late -> Dates.day(ms).removePrefix("ב-").let { d -> if (timed) Dates.time(ms) + "\n" + d else d }
                    timed -> Dates.time(ms)
                    else -> "כל היום"
                },
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
                color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.width(52.dp).padding(top = 2.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(taskText(t, owner), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp))
                if (parts.isNotEmpty()) Text(
                    parts.joinToString(", ") { it.what }, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                )
            }
            // No icon of where it came from (UX review, 21.10.2026): its sheet says.
            if (day == Day.WEEK && timed) Text(
                Dates.time(ms), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp, top = 3.dp),
            )
        }
        Hairline()
    }
}

/** The download, while it's going: how far, and what's holding it. */
@Composable
fun DownloadLine(s: Models.Status, modifier: Modifier = Modifier, onMobileData: () -> Unit) {
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Download, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Text(
                when {
                    s.missingBytes > 0 -> "אין מספיק מקום: צריך לפנות עוד ${gb(s.missingBytes)} ג׳יגה"
                    s.waitingForWifi -> "ההורדה ממתינה ל-Wi-Fi"
                    s.waitingForNetwork -> "ההורדה ממתינה לאינטרנט"
                    else -> "מכינים את האפליקציה · ${(s.fraction * 100).toInt()}%"
                },
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (s.waitingForWifi) Text(
                "להוריד עכשיו", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onMobileData).padding(vertical = 8.dp),
            )
        }
        if (!s.waitingForWifi && !s.waitingForNetwork && s.missingBytes == 0L) LinearProgressIndicator(
            progress = { s.fraction }, Modifier.fillMaxWidth().padding(top = 6.dp),
            color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

/** What the app is busy with, as one line ("מה קורה עכשיו"). */
@Composable
private fun WorkLine(title: String, fraction: Float, more: Int, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    Column(modifier.fillMaxWidth().clickable(onClickLabel = "לפרטים ולעצירה", onClick = onOpen).padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Sync, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Text(title + "…" + (if (more > 0) " ועוד $more" else ""), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("לפרטים", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary)
        }
        if (fraction > 0f) LinearProgressIndicator(
            progress = { fraction }, Modifier.fillMaxWidth().padding(top = 6.dp),
            color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

/** בקרוב before anyone is followed (TodayFirst): the next step, the download, what's on. */
@Composable
private fun FirstSteps(data: SoonData, status: Models.Status?) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val skipped = remember(refresh) { context.getSharedPreferences("onboarding", 0) }
    Column(Modifier.padding(horizontal = 20.dp)) {
        Column(
            Modifier.padding(top = 12.dp).fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(18.dp)).padding(16.dp),
        ) {
            Text("מה כדאי לעשות עכשיו?", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary)
            Text("להגדיר אנשי קשר רלוונטיים", style = MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold), modifier = Modifier.padding(top = 4.dp))
            Text(
                "אנשי קשר, קבוצות וואטסאפ, כתובות מייל שחשוב לך שננטר",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
            )
            PrimaryButton("להגדיר עכשיו", { nav.choosePeople() }, Modifier.padding(top = 14.dp))
        }
        Spacer(Modifier.size(12.dp))
        status?.takeIf { !it.ready }?.let { s -> DownloadLine(s) { Models.allowMobileData(context) } }
        listOf(
            Triple(Health.Item.WHATSAPP, Icons.Default.Forum, "הודעות וואטסאפ, SMS ומייל"),
            Triple(Health.Item.RECORDINGS, Icons.Default.Call, "שיחות מוקלטות"),
            Triple(Health.Item.NOTIFICATIONS, Icons.Default.Notifications, "תזכורות"),
        ).forEach { (item, icon, title) ->
            val on = remember(refresh) { Health.ok(context, item) }
            StatusRow(icon, title, on, skipped = !on && skipped.getBoolean("skipped:${item.name}", false)) { nav.fix(SetupStep.of(item)) }
        }
        Column(Modifier.fillMaxWidth().padding(top = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.EventNote, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.outline)
            Text("משימות ואירועים יופיעו כאן", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            Text(
                "בינתיים אין כאן כלום...\nתכל׳ס, אנחנו מקנאים בך", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** A permission's line on first start's end: on, or "לאפשר". */
@Composable
private fun StatusRow(icon: ImageVector, title: String, on: Boolean, skipped: Boolean, onFix: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                if (skipped) Text("דילגת על זה", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (on) Text("פעיל", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Text(
                "לאפשר", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onFix).padding(vertical = 8.dp),
            )
        }
        Hairline()
    }
}

fun openEntry(nav: Nav, e: People.Entry) = when (e) {
    is People.Entry.Call -> nav.call(e.recording.fileName)
    is People.Entry.Messages -> nav.messages(e.person, e.summary.to)
}

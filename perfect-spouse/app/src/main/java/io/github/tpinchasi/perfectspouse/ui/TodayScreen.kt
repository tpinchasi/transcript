package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Reminders
import io.github.tpinchasi.perfectspouse.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

private const val DAY_MS = 24 * 3600_000L

/** What Today shows, loaded together off the main thread. */
private data class TodayData(
    val owner: String = "",
    val people: Int = 0,
    val overdue: List<People.Item> = emptyList(),
    val today: List<People.Item> = emptyList(),
    /** The user's new reminders without a date ("לקנות חלב בדרך"): from the last two days. */
    val fresh: List<People.Item> = emptyList(),
    val soon: List<People.Item> = emptyList(),
    val feed: List<People.Entry> = emptyList(),
    val problem: Health.Item? = null,
    /** A call has "דובר 1" in it and the app doesn't know the user's voice. */
    val offerVoice: Boolean = false,
    val loaded: Boolean = false,
)

/** When a reminder was made: its id is the time of the summary that made it (×100). */
private fun created(t: io.github.tpinchasi.perfectspouse.ChatTask): Long =
    (t.id / 100).takeIf { it in 1_600_000_000_000L..System.currentTimeMillis() } ?: t.to

private fun load(context: android.content.Context): TodayData {
    val owner = MyVoice.load(context).name
    val now = System.currentTimeMillis()
    val endOfToday = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val items = People.items(context)
    val mine = items.filter { !it.task.done && !it.task.event && Reminders.isMine(it.task, owner) && it.task.due != null }
    val feed = People.feed(context, null, since = now - 7 * DAY_MS)
    val voice = MyVoice.load(context)
    return TodayData(
        owner = owner,
        people = Settings.load(context).autoContacts.size,
        overdue = mine.filter { it.task.due!! < now }.sortedBy { it.task.due },
        today = mine.filter { it.task.due!! in now until endOfToday }.sortedBy { it.task.due },
        fresh = items.filter {
            !it.task.done && !it.task.event && it.task.due == null && Reminders.isMine(it.task, owner) && now - created(it.task) < 2 * DAY_MS
        }.sortedByDescending { created(it.task) },
        soon = items.filter { it.task.event && !it.task.done && it.task.at != null && it.task.at in (now - 3 * 3600_000L)..(now + 7 * DAY_MS) }
            .sortedBy { it.task.at },
        feed = feed,
        problem = Health.problems(context, banner = true).firstOrNull(),
        offerVoice = !voice.hasVoice && !context.getSharedPreferences("onboarding", 0).getBoolean("voiceOfferDismissed", false) &&
            feed.any { it is People.Entry.Call && it.transcript?.speakers?.any { s -> s.startsWith("Speaker ") } == true },
        loaded = true,
    )
}

@Composable
fun TodayScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val data by loaded(refresh, TodayData()) { load(context) }
    var status by remember { mutableStateOf<Models.Status?>(null) }
    Ticker(2000) { status = withContext(Dispatchers.IO) { Models.status(context) } }
    val running by Jobs.running.collectAsState()
    val queue by Jobs.queue.collectAsState()
    val chats by Jobs.chats.collectAsState()
    var recordVoice by remember { mutableStateOf(false) }

    fun done(item: People.Item, on: Boolean) = markDone(context, nav, item.person, item.task, on)
    var sheet by remember { mutableStateOf<People.Item?>(null) }
    var adding by remember { mutableStateOf(false) }
    var askRelationship by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        data.problem?.let { p ->
            item {
                HealthBanner(p, onFix = { nav.fix(SetupStep.of(p)) }, onLater = {
                    Health.postpone(context, p)
                    Jobs.changes.value++
                })
            }
        }
        status?.takeIf { !it.ready }?.let { s -> item { PreparingCard(s) { Models.allowMobileData(context) } } }
        running?.let { job -> item { WorkCard(job, queue.size + chats.size) } }

        if (!data.loaded) return@LazyColumn
        val nothing = data.overdue.isEmpty() && data.today.isEmpty() && data.fresh.isEmpty() && data.soon.isEmpty() && data.feed.isEmpty()
        if (nothing) {
            item {
                if (data.people == 0) EmptyState(
                    Icons.Default.Favorite, "עוד לא בחרת אף אחד",
                    "להוסיף את האנשים שחשוב לך לא לפספס מה שהם מבקשים.",
                    "להוסיף" to { adding = true },
                ) else EmptyState(
                    Icons.Default.Favorite, "עוד אין כאן כלום",
                    "אחרי השיחה או ההודעה הבאה עם האנשים שבחרת, הסיכום והתזכורות יופיעו כאן.",
                )
            }
            return@LazyColumn
        }

        if (data.overdue.isNotEmpty() || data.today.isNotEmpty()) {
            val shown = (data.overdue + data.today).take(5)
            if (data.overdue.isNotEmpty()) item { SectionTitle("באיחור") }
            items(shown.filter { it in data.overdue }, key = { "o${it.person}\u0001${it.task.id}" }) { ReminderRow(it, data.owner, { on -> done(it, on) }, { sheet = it }) }
            if (shown.any { it in data.today }) item { SectionTitle("לעשות היום") }
            items(shown.filter { it in data.today }, key = { "t${it.person}\u0001${it.task.id}" }) { ReminderRow(it, data.owner, { on -> done(it, on) }, { sheet = it }) }
            val more = data.overdue.size + data.today.size - shown.size
            if (more > 0) item { TextButton(onClick = { nav.home(Tab.REMINDERS) }) { Text("ועוד $more") } }
        } else if (data.fresh.isEmpty() && data.feed.isNotEmpty()) {
            item { Text("אין משימות להיום. יום רגוע.", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 8.dp)) }
        }

        if (data.fresh.isNotEmpty()) {
            item { SectionTitle("חדש") }
            items(data.fresh.take(5), key = { "f${it.person}\u0001${it.task.id}" }) { ReminderRow(it, data.owner, { on -> done(it, on) }, { sheet = it }) }
            if (data.fresh.size > 5) item { TextButton(onClick = { nav.home(Tab.REMINDERS) }) { Text("ועוד ${data.fresh.size - 5}") } }
        }

        if (data.soon.isNotEmpty()) {
            item { SectionTitle("בקרוב") }
            items(data.soon, key = { "s${it.person}\u0001${it.task.id}" }) { ReminderRow(it, data.owner, {}, { sheet = it }) }
        }

        if (data.offerVoice) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigIcon(Icons.Default.RecordVoiceOver)
                    Text("נלמד לזהות את הקול שלך?", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "כרגע בשיחות כתוב ״דובר 1״. הקלטה של 30 שניות — ובמקומו יופיע " +
                            (if (data.owner.isNotEmpty()) io.github.tpinchasi.perfectspouse.Dates.bidi(data.owner) else "השם שלך") + ".",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { recordVoice = true }) { Text("להקליט") }
                        TextButton(onClick = {
                            context.getSharedPreferences("onboarding", 0).edit().putBoolean("voiceOfferDismissed", true).apply()
                            Jobs.changes.value++
                        }) { Text("לא עכשיו") }
                    }
                }
            }
        }

        if (data.feed.isNotEmpty()) {
            item { SectionTitle("מה חדש") }
            items(data.feed, key = { it.key }) { e ->
                FeedCard(e, showPerson = true, preparing = status?.ready == false) { openEntry(nav, e) }
            }
        }
    }
    sheet?.let { ReminderSheet(it, onDismiss = { sheet = null }) }
    if (recordVoice) VoiceRecordDialog { recordVoice = false }
    if (adding) AddPersonSheet(onDismiss = { adding = false }) { name, isPerson ->
        adding = false
        if (isPerson) askRelationship = name
    }
    askRelationship?.let { RelationshipSheet(it) { askRelationship = null; Jobs.changes.value++ } }
}

fun openEntry(nav: Nav, e: People.Entry) = when (e) {
    is People.Entry.Call -> nav.call(e.recording.fileName)
    is People.Entry.Messages -> nav.messages(e.person, e.summary.to)
}

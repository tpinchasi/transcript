package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.FixedList
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Lists
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Reminders
import io.github.tpinchasi.perfectspouse.Shopping
import io.github.tpinchasi.perfectspouse.ShoppingItem

private data class TasksData(
    val owner: String = "",
    val shopping: List<ShoppingItem> = emptyList(),
    val lists: List<FixedList> = emptyList(),
    /** Marked as favourites, any time or none: first (UX review, 21.10.2026). */
    val favorites: List<People.Item> = emptyList(),
    /** Open, with a day: by their day. */
    val dated: List<People.Item> = emptyList(),
    /** Open, without a day: newest first. */
    val open: List<People.Item> = emptyList(),
    val done: Int = 0,
    /** "לבדיקה": made, but the last check wasn't sure (RealTask); for the user to keep or not. */
    val review: List<People.Item> = emptyList(),
    val loaded: Boolean = false,
)

/** The user's tasks, with a day or without; not events (those are in אירועים). */
private fun tasks(context: android.content.Context, owner: String) =
    People.items(context).filter { !it.task.event && Reminders.isMine(it.task, owner) }

/** When a task was made: its id is the time of the summary that made it (×100). */
private fun created(t: io.github.tpinchasi.perfectspouse.ChatTask): Long =
    (t.id / 100).takeIf { it in 1_600_000_000_000L..System.currentTimeMillis() } ?: t.to

private fun load(context: android.content.Context): TasksData {
    val owner = MyVoice.load(context).name
    val all = tasks(context, owner)
    val favorites = People.items(context).filter { !it.task.event && !it.task.done && it.task.favorite && Reminders.isMine(it.task, owner) }
    return TasksData(
        owner = owner,
        shopping = Shopping.load(context),
        lists = Lists.all(context),
        favorites = favorites.sortedByDescending { created(it.task) },
        dated = all.filter { !it.task.done && !it.task.favorite && it.task.due != null }.sortedBy { it.task.due },
        open = all.filter { !it.task.done && !it.task.favorite && it.task.due == null }.sortedByDescending { created(it.task) },
        done = all.count { it.task.done },
        review = io.github.tpinchasi.perfectspouse.Chats.toReview(context).map { (person, t) -> People.Item(person, t) },
        loaded = true,
    )
}

/**
 * משימות (was קניות; the designer's, 17.10.2026): the favourites — the
 * shopping list first, then the tasks marked so — then each task group the
 * user made, under its own heading with what's open in it, then "+ קבוצת
 * משימות חדשה", then what there is to do with a day, by its day, and without
 * one, newest first. Done ones are one line away. The ones with a day since
 * 30.10.2026: בית has had only today's and late ones since UX review round 3,
 * so a task for tomorrow or later was on no tab until its day. UX review
 * round 2, 24.10.2026 (B7): the shopping list among the favourites, no
 * "קבוצות משימות" of cards; more than five groups, each closed until tapped.
 */
@Composable
fun TasksScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val data by loaded(refresh, TasksData(), cache = "tasks") { load(context) }
    var sheet by remember { mutableStateOf<People.Item?>(null) }
    var newList by remember { mutableStateOf(false) }
    // More than five groups: closed, and opened one by one (the designer's accordion).
    val folded = data.lists.size > FOLD_AFTER
    var opened by remember { mutableStateOf(emptySet<Long>()) }

    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
        item { TabHeader("משימות", onSettings = null, search = true) }
        if (!data.loaded) return@LazyColumn
        // First: what's waiting for the user's word (asked for, 10.11.2026). Not notified, no reminder, until kept.
        if (data.review.isNotEmpty()) {
            item(key = "caption\u0001review") {
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Caption("לבדיקה · ${data.review.size}")
                    Text(
                        // An event among them (Wanted, 0.9.55): said too (UX capture of 0.9.55: B13).
                        if (data.review.none { it.task.event }) "לא היינו בטוחים שאלה משימות שלך. מה שתשאיר יקבל תזכורת כמו כל משימה."
                        else "לא היינו בטוחים שאת אלה רצית לשמור. מה שתשאיר יקבל תזכורת כמו כל משימה ואירוע.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            items(data.review, key = { "review\u0001${it.person}\u0001${it.task.id}" }) { item ->
                ReviewRow(item, data.owner, Modifier.padding(horizontal = 20.dp)) { keep ->
                    val c = io.github.tpinchasi.perfectspouse.Chats
                    if (keep) c.keepReview(context, item.person, item.task) else c.dismiss(context, item.person, item.task)
                    Jobs.changes.value++
                    nav.tell(
                        when {
                            item.task.event -> if (keep) "נוסף לאירועים: " + item.task.what else "לא נשמר. לא ניצור אותו שוב"
                            else -> if (keep) "נוספה למשימות: " + item.task.what else "לא משימה. לא ניצור אותה שוב"
                        },
                    ) {
                        c.backToReview(context, item.person, item.task); Jobs.changes.value++
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp).tourTarget(TourSpot.TASKS_LIST)) {
                Caption("משימות מועדפות")
                val shopping = data.shopping.filter { it.bought == null }
                WhiteCard(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), onClick = { nav.shopping() }) {
                    Text("רשימת קניות", style = MaterialTheme.typography.titleSmall)
                    Text(summary(shopping.map { it.text.replace("*", "") }), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
                }
                if (data.favorites.isEmpty()) Text(
                    "משימה שסימנת כמועדפת תופיע כאן.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
        items(data.favorites, key = { "fav\u0001${it.person}\u0001${it.task.id}" }) { item ->
            SwipeItem(item) { TaskRow(item, data.owner, Modifier.padding(horizontal = 20.dp), onDone = { on -> markDone(context, nav, item.person, item.task, on) }) { sheet = item } }
        }
        // Each task group: its heading (opens it, to add and change), and what's open in it, to tick off here.
        data.lists.forEach { l ->
            val open = !folded || l.id in opened
            item(key = "list\u0001${l.id}") {
                GroupHeading(
                    l, folded, open,
                    onToggle = { opened = if (l.id in opened) opened - l.id else opened + l.id },
                    onOpen = { nav.list(l.id) },
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
            if (open) {
                items(l.open, key = { "item\u0001${l.id}\u0001${it.id}" }) { li ->
                    GroupItemRow(li.text, li.from, Modifier.padding(horizontal = 20.dp)) {
                        val before = Lists.get(context, l.id)
                        Lists.setDone(context, l.id, li.id, true)
                        Jobs.changes.value++
                        nav.tell("סומן: " + li.text) { before?.let { Lists.restore(context, it) }; Jobs.changes.value++ }
                    }
                }
                if (l.open.isEmpty()) item(key = "empty\u0001${l.id}") {
                    Text(
                        "אין כאן משימות פתוחות.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                // A button, as the designer has it (it was a line of text).
                OutlinedButton(onClick = { newList = true }, Modifier.padding(top = 16.dp)) {
                    Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("קבוצת משימות חדשה")
                }
            }
        }
        // With a day ("עם מועד") above, by their day; then those without. One heading, "משימות", while none has a day.
        if (data.dated.isNotEmpty()) {
            item(key = "caption\u0001dated") { Caption("עם מועד", Modifier.padding(horizontal = 20.dp)) }
            items(data.dated, key = { "${it.person}\u0001${it.task.id}" }) { item ->
                SwipeItem(item) { TaskRow(item, data.owner, Modifier.padding(horizontal = 20.dp), onDone = { on -> markDone(context, nav, item.person, item.task, on) }) { sheet = item } }
            }
        }
        if (data.dated.isEmpty() || data.open.isNotEmpty()) item(key = "caption\u0001open") {
            Caption(if (data.dated.isEmpty()) "משימות" else "בלי מועד", Modifier.padding(horizontal = 20.dp))
        }
        if (data.open.isEmpty() && data.dated.isEmpty()) item {
            Text(
                "אין משימות פתוחות. מה שיבקשו ממך יגיע לכאן, ואפשר גם להוסיף בקול.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
        items(data.open, key = { "${it.person}\u0001${it.task.id}" }) { item ->
            SwipeItem(item) { TaskRow(item, data.owner, Modifier.padding(horizontal = 20.dp), onDone = { on -> markDone(context, nav, item.person, item.task, on) }) { sheet = item } }
        }
        if (data.done > 0) item {
            Text(
                "${data.done} הושלמו ›", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().clickable { nav.doneTasks() }.padding(horizontal = 20.dp, vertical = 14.dp),
            )
        }
    }
    sheet?.let { ReminderSheet(it, onDismiss = { sheet = null }) }
    if (newList) ListDialog("יצירת קבוצת משימות חדשה", "", "", "אישור", create = true, onDismiss = { newList = false }) { name, about ->
        newList = false
        Lists.create(context, name, about)
        Jobs.changes.value++
        // On this screen now, under its own heading; what goes in it is added there.
        nav.tell("נוספה קבוצת משימות: $name")
    }
}

/** A task in "לבדיקה": its words, why it's waiting, where it came from, and the two answers. Tapped, what
 *  made it (its reason and messages), before it's kept (UX capture of 0.9.59: B15 said nothing of why, and
 *  its "מה יצר" was out of reach). */
@Composable
private fun ReviewRow(item: People.Item, owner: String, modifier: Modifier = Modifier, onAnswer: (keep: Boolean) -> Unit) {
    val t = item.task
    var open by remember(t.id) { mutableStateOf(false) }
    val made = t.why != null || t.sources.isNotEmpty()
    Column(modifier) {
        Column(
            Modifier.fillMaxWidth().padding(top = 10.dp)
                .then(if (made) Modifier.clickable(onClickLabel = if (open) "להסתיר מה יצר" else "מה יצר") { open = !open } else Modifier),
        ) {
            Text(taskText(item.task, owner), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp))
            // "מה יצר?" in the link colour, to be seen as tapped (0.9.60's capture: B16, grey as the rest).
            val link = MaterialTheme.colorScheme.primary
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    append(
                        when {
                            t.sources.isNotEmpty() && t.sources.all(io.github.tpinchasi.perfectspouse.Chats::fromForwarded) -> "מהודעה שהועברה: לא ביקשו ממך במפורש"
                            t.event -> "לא בטוח שרצית לשמור את האירוע"
                            else -> "לא בטוח שזו משימה שלך"
                        },
                    )
                    if (made) {
                        append(" · ")
                        withStyle(androidx.compose.ui.text.SpanStyle(color = link)) { append(if (open) "להסתיר" else "מה יצר?") }
                    }
                },
                Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Its day (an event's, B13 of 0.9.55's capture, showed none) on a line of its own: beside where
            // it's from ("מיכל · היום"), two times on one line read as if the event were today (0.9.56's).
            whenLine(item.task, System.currentTimeMillis())?.let { w ->
                // As ReminderRow's: an event's in tertiary, a task's plain; the brick red there is lateness (0.9.57's capture).
                Text(
                    w, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelMedium,
                    color = if (item.task.event) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                Reminders.origin(item.person, item.task, item.via),
                Modifier.padding(top = 2.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Last, under where it's from: before it, "מיכל · היום" read as the quote's (0.9.60's capture: B16).
            if (open) Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                t.why?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                t.sources.forEach { Text(io.github.tpinchasi.perfectspouse.Chats.shownSource(it), style = MaterialTheme.typography.bodySmall) }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            androidx.compose.material3.TextButton(onClick = { onAnswer(true) }) { Text("להשאיר") }
            androidx.compose.material3.TextButton(onClick = { onAnswer(false) }) { Text(if (item.task.event) "לא לשמור" else "לא משימה") }
        }
        Hairline()
    }
}

/** More than this many task groups: each closed until tapped. */
private const val FOLD_AFTER = 5

/** A task group's heading: its name and how much is open; closed (`folded`), tapping opens it here, else opens its screen. */
@Composable
private fun GroupHeading(l: FixedList, folded: Boolean, open: Boolean, onToggle: () -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(onClickLabel = if (!folded) "לפתוח" else if (open) "לסגור" else "להציג") { if (folded) onToggle() else onOpen() }
                .padding(top = 16.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                l.name, Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (l.open.isEmpty()) "ריקה" else Dates.plural(l.open.size, "אחת פתוחה", "2 פתוחות", "{n} פתוחות"),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (folded) {
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.padding(start = 4.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                // Open, the way to its screen too (to add, rename, share).
                if (open) IconButton(onClick = onOpen) { Icon(Icons.Default.MoreVert, "לפתוח את ״${l.name}״", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, Modifier.padding(start = 4.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (folded && !open) Hairline()
    }
}

/** A task group's item on משימות: its tick box (ticked, it's done there) and what. */
@Composable
private fun GroupItemRow(text: String, from: String, modifier: Modifier = Modifier, onDone: () -> Unit) {
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClickLabel = "סימון כבוצע", onClick = onDone).padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TickBox(false)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp))
                if (from.isNotEmpty()) Text("מ-${Dates.bidi(from)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Hairline()
    }
}

/** "5 פריטים · חלב, ביצים, בקבוק יין". */
private fun summary(open: List<String>): String =
    if (open.isEmpty()) "ריקה" else Dates.plural(open.size, "פריט אחד", "2 פריטים", "{n} פריטים") + " · " + open.take(3).joinToString(", ")

/** A task: its tick box, what, and where it came from ("אמא · בשיחה היום"). */
@Composable
fun TaskRow(item: People.Item, owner: String, modifier: Modifier = Modifier, onDone: (Boolean) -> Unit, onOpen: () -> Unit) {
    val t = item.task
    // Added by voice: said so (the designer's "הוספת בקול").
    val origin = if (sourceOf(item) == Source.VOICE) "הוספת בקול" else Reminders.origin(item.person, t, item.via)
    // Its day, as a reminder's row has it: red, and said, when it's late.
    val now = System.currentTimeMillis()
    val whenText = whenLine(t, now)
    val late = !t.done && Reminders.late(t, now)
    Column(
        modifier.clickable(onClickLabel = "לפתוח", onClick = onOpen).semantics(mergeDescendants = true) {
            contentDescription = listOfNotNull(taskText(t, owner), origin, whenText, if (t.done) "בוצע" else "לא בוצע").joinToString(". ")
        },
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TickBox(t.done, Modifier.clickable(onClickLabel = if (t.done) "סימון כלא בוצע" else "סימון כבוצע") { onDone(!t.done) })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    taskText(t, owner), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
                    textDecoration = if (t.done) TextDecoration.LineThrough else null,
                    color = if (t.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                // Where it came from, in words; not its icon (UX review, 21.10.2026: the item's sheet has it all).
                Text(
                    listOfNotNull(origin, whenText).joinToString("  ·  "), Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelSmall,
                    color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (late) FontWeight.Medium else null,
                )
            }
        }
        Hairline()
    }
}

/** A screen on top of a tab: the back arrow, and its content. */
@Composable
fun BackScreen(
    title: String?,
    actions: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val nav = LocalNav.current
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") }
                    Spacer(Modifier.weight(1f))
                    actions()
                }
                title?.let {
                    Text(
                        it, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 20.dp),
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        content = content,
    )
}

/** Tasks ticked off: to see, or untick. */
@Composable
fun DoneTasksScreen() {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val owner = remember { MyVoice.load(context).name }
    val done by loaded(refresh, emptyList<People.Item>()) {
        tasks(context, owner).filter { it.task.done }.sortedByDescending { created(it.task) }
    }
    var sheet by remember { mutableStateOf<People.Item?>(null) }
    BackScreen("הושלמו") { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp)) {
            items(done, key = { "${it.person}\u0001${it.task.id}" }) { item ->
                SwipeItem(item) { TaskRow(item, owner, Modifier.padding(horizontal = 20.dp), onDone = { on -> markDone(context, nav, item.person, item.task, on) }) { sheet = item } }
            }
        }
    }
    sheet?.let { ReminderSheet(it, onDismiss = { sheet = null }) }
}

/** One of the user's fixed lists: tick, add, start over, delete. */
@Composable
fun ListScreen(id: Long) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val list by loaded(refresh, null as FixedList?) { Lists.get(context, id) }
    var adding by rememberSaveable { mutableStateOf("") }
    var renaming by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    fun changed() { Jobs.changes.value++ }
    val l = list ?: run {
        BackScreen(null) { }
        return
    }
    var sharingList by remember { mutableStateOf(false) }
    fun add() {
        val lines = adding.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return
        Lists.add(context, id, lines)
        adding = ""
        changed()
    }
    if (sharingList) ShareWithSheet(io.github.tpinchasi.perfectspouse.Sharing.listRef(l.id), l.name) { sharingList = false }
    BackScreen(l.name, actions = {
        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "עוד") }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text("שינוי שם והגדרות הרשימה") }, onClick = { menu = false; renaming = true })
            DropdownMenuItem(text = { Text("שיתוף") }, onClick = { menu = false; sharingList = true })
        }
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                // What fills it, as the shopping list says its own (ShoppingScreen).
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 10.dp)) {
                    Text(
                        if (l.about.isBlank()) "רשימה קבועה: מה שסימנת נשאר מסומן, עד שמתחילים אותה מחדש. מתמלאת רק ממה שמוסיפים כאן."
                        else "רשימה קבועה. מתמלאת לבד ממשימות שביקשו ממך על: ״${l.about}״, ומה שסימנת נשאר מסומן עד שמתחילים אותה מחדש.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (l.about.isBlank()) "מה להכניס לרשימה?" else "לשנות מה נכנס אליה",
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { renaming = true }.padding(vertical = 8.dp),
                    )
                }
            }
            items(l.items, key = { it.id }) { item ->
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = if (item.done) "לבטל את הסימון" else "לסמן") {
                            Lists.setDone(context, id, item.id, !item.done)
                            changed()
                        }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TickBox(item.done)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
                                textDecoration = if (item.done) TextDecoration.LineThrough else null,
                                color = if (item.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            )
                            // Put there by a summary: from whom.
                            if (item.from.isNotEmpty()) Text("מ-${Dates.bidi(item.from)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = {
                            Lists.remove(context, id, item.id)
                            changed()
                            nav.tell("הוסר: " + item.text) {
                                Lists.restore(context, l)
                                changed()
                            }
                        }) { Icon(Icons.Default.Close, "להסיר את " + item.text, tint = MaterialTheme.colorScheme.outline) }
                    }
                    Hairline()
                }
            }
            item {
                OutlinedTextField(
                    adding, { adding = it }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    placeholder = { Text("להוסיף פריט") }, singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Add, null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                )
            }
            item {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton("מחיקה", {
                        Lists.delete(context, id)
                        changed()
                        nav.back()
                        nav.tell("הרשימה ״${l.name}״ נמחקה") {
                            Lists.restore(context, l)
                            changed()
                        }
                    })
                }
            }
        }
    }
    if (renaming) ListDialog(l.name, l.name, l.about, "שמירה", onDismiss = { renaming = false }) { name, about ->
        renaming = false
        Lists.rename(context, id, name)
        Lists.setAbout(context, id, about)
        changed()
    }
}

/** A list's name, and what goes on it (FixedList.about): a new one (`create`: "יצירת קבוצת משימות חדשה"), or changing one. */
@Composable
fun ListDialog(title: String, initialName: String, initialAbout: String, confirm: String, create: Boolean = false, onDismiss: () -> Unit, onDone: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var about by rememberSaveable { mutableStateOf(initialAbout) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(if (create) "שם הקבוצה" else "שם") }, placeholder = { Text("למשל: לפני שבת") },
                )
                OutlinedTextField(
                    about, { about = it }, Modifier.fillMaxWidth(), minLines = 2,
                    label = { Text("מה ייכנס לרשימה?") },
                    placeholder = { Text("למשל: מה שצריך להכין או לקנות לשבת: פרחים, חלה, יין") },
                    supportingText = {
                        Text(if (create) "נזהה משימות רלוונטיות לפי מה שייכתב כאן ונשייך אותן לקבוצה" else "כאן כותבים דוגמאות למשימות שיכולות להיכנס לרשימה")
                    },
                )
            }
        },
        confirmButton = { TextButton(onClick = { onDone(name, about) }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

package io.github.tpinchasi.perfectspouse.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.foundation.clickable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.CalendarSync
import io.github.tpinchasi.perfectspouse.ContactProfile
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Family
import io.github.tpinchasi.perfectspouse.Kinds
import io.github.tpinchasi.perfectspouse.Profiles
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.Watch

/** A profile being edited, kept across rotation. */
internal val ProfileSaver = Saver<ContactProfile, String>({ Profiles.json(it) }, { Profiles.parse(it) })

/** Saves what these fields edit, over what's saved now (the family links, say, are saved elsewhere). */
internal fun saveProfile(context: Context, name: String, edit: ContactProfile) {
    val now = Profiles.load(context, name)
    val next = now.copy(
        relationship = edit.relationship, about = edit.about, focus = edit.focus, remind = edit.remind,
        show = edit.show, shopping = edit.shopping, calendar = edit.calendar, email = edit.email.trim(),
        noTasks = edit.noTasks, noEvents = edit.noEvents, onlyMine = edit.onlyMine, noNewAlerts = edit.noNewAlerts, noTopicAlerts = edit.noTopicAlerts, topics = edit.topics.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        nicknames = edit.nicknames.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
    )
    if (next != now) {
        Profiles.save(context, name, next)
        Jobs.changes.value++
        // Into the calendar now: their events from today on.
        if (next.calendar != now.calendar) io.github.tpinchasi.perfectspouse.CalendarSync.later(context, name)
    }
}

/**
 * How the app treats someone, in one place (their settings sheet, and "על
 * X" from "לספר"): what they are to the user, which sets the rest by
 * default (Kinds); who they are, in the user's words; what to show; what
 * matters and what to be reminded of; and, as it's chosen and written, what
 * will come of it ("מה יגיע אליך"). Each field says what it changes and
 * nothing changes anything else unseen: "רק התראה על…" written is
 * suggested as the choice, not made it (17.10.2026).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProfileFields(name: String, group: Boolean, p: ContactProfile, onChange: (ContactProfile) -> Unit) {
    val context = LocalContext.current
    val notifySummaries = remember { Settings.load(context).notifySummaries }
    val kind = Kinds.of(p.relationship)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.spot("person:kind"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (group) "איזו קבוצה זו?" else "איך נגדיר את ${Dates.bidi(name)}?", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (if (group) Kinds.GROUPS else Kinds.PEOPLE).forEach { k ->
                    FilterChip(selected = kind == k, onClick = { if (kind != k) onChange(Family.withName(Kinds.apply(p, k), name)) }, label = { Text(k.label) })
                }
            }
        }
        // Before a kind is picked, why to pick one; after, nothing (UX review, 21.10.2026: "מיותר").
        if (kind == null) SmallNote(
            if (group) "לפי הבחירה נגדיר מה לסכם, ועל מה ומתי להזכיר. אפשר לשנות הכול כאן."
            else "כדי שנוכל להבין יותר את נושאי השיחות וההודעות ביניכם, לדוגמה אם תדברו יותר על בית הספר, על אירועים בעבודה או על משימות לבית",
        )
        if (kind != null && Kinds.changed(p, kind)) TextButton(onClick = { onChange(Kinds.reset(p, kind)) }) {
            Text("להחזיר את ההגדרות של ׳${kind.label}׳")
        }

        OutlinedTextField(
            p.about, { onChange(p.copy(about = it)) }, Modifier.fillMaxWidth().spot("person:about"), minLines = 2,
            label = { Text(if (group) "על מה הקבוצה" else "אפשר גם לכתוב מי איש הקשר עבורך") },
            placeholder = { Text(if (group) "קבוצת ההורים של כיתה ג׳2" else "אשתי. עובדת בהייטק, ויש לנו שני ילדים: נועה ואיתי") },
        )

        // Family: what they're called, to find in groups and sheets (Family; the contact's name often isn't it).
        if (!group && kind?.family == true) {
            var names by remember(name) { mutableStateOf(p.nicknames.joinToString(", ")) }
            // The question above, so that the hint shows in the empty field (a label takes its place there).
            Text("איך קוראים לאיש הקשר?", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                names, { text -> names = text; onChange(p.copy(nicknames = text.split(',', '،').map { it.trim() }.filter { it.isNotEmpty() })) },
                Modifier.fillMaxWidth().spot("person:nicknames"), singleLine = true,
                // The designer's words (UX review round 2, 24.10.2026: E3); what it's for (groups, sheets) went unsaid.
                placeholder = { Text("רלוונטי רק אם איש הקשר שמור אצלך בכינוי (ולא בשם שלו)", style = MaterialTheme.typography.bodySmall) },
            )
        }

        // Which events, which tasks, and what to alert of (TopicAlerts; asked for, 10.11.2026): all on, each
        // turned off here on its own (11.11.2026), and said under their name when it is.
        Box(Modifier.spot("person:mode")) { ModeChoice(name, group, p, notifySummaries, onChange) }

        // Everyone shows everything otherwise: no choice of what to show, a contact's (the user, 28.10.2026) or a
        // group's (UX review round 3, 27.10.2026: E9b). What comes of a group's, or of alerts only, said.
        if (group || p.custom) Outcome(Kinds.outcome(p, group, notifySummaries))

        // The rest (UX review round 2, 24.10.2026: E6), in a drawer, closed until its title is
        // tapped (round 3, 27.10.2026: E7); open while a guide shows what's in it.
        var advancedOpen by remember(name) { mutableStateOf(false) }
        val advanced = advancedOpen || LocalNav.current.guide.value != null
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp).clickable(onClickLabel = if (advanced) "לסגור" else "לפתוח") { advancedOpen = !advancedOpen },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("הגדרות מתקדמות", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Icon(if (advanced) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (advanced) {
        OutlinedTextField(
            p.focus, { onChange(p.copy(focus = it)) }, Modifier.fillMaxWidth().spot("person:focus"), minLines = 2,
            label = {
                Text(
                    // Round 3 (E9b): "במידה" in the note, read as "במיוחד".
                    if (group) "נושאים שחשוב שנשים לב אליהם במיוחד בהתכתבויות הקבוצה"
                    else "נושאים שחשוב שנשים לב אליהם בתקשורת שלך עם איש הקשר",
                )
            },
            placeholder = { Text("למשל: הבית, הילדים וקניות") },
        )

        // "על מה להזכיר לך" went (UX review, 21.10.2026: "מיותר"); a kind's own (עמית/ה לעבודה) still applies, as "מה יגיע אליך" says.

        if (!group) Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).spot("person:shopping").toggleable(p.shopping, role = Role.Switch) { onChange(p.copy(shopping = it)) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("איש קשר רלוונטי לרשימת קניות", style = MaterialTheme.typography.bodyLarge)
                Text("מה שאיש הקשר הזה יבקש ממך לקנות ייכנס לרשימת הקניות", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = p.shopping, onCheckedChange = null)
        }

        Box(Modifier.spot("person:calendar")) { CalendarRow(p.calendar, group) { onChange(p.copy(calendar = it)) } }

        // Just the address (UX review round 2, 24.10.2026: E6 — no note, no "בחירה מאנשי הקשר").
        if (!group) GoogleAddressField(
            p.email, { onChange(p.copy(email = it)) }, Modifier.spot("person:email"), label = "כתובת Gmail של איש הקשר", pick = false,
        )
        }
    }
}

/**
 * Three questions, in the user's words (11.11.2026): "אילו אירועים לשמור?",
 * "אילו משימות לשמור?", "על מה להתריע לך?". Everything on by default, each
 * off on its own. Under the last, the new ones (unless none are kept), and
 * topics: the user's own, and, asked for ("להציע נושאים"), the ones their
 * messages are about (TopicAlerts.suggest, by the service: the model, so not
 * for every contact opened).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModeChoice(name: String, group: Boolean, p: ContactProfile, notifySummaries: Boolean, onChange: (ContactProfile) -> Unit) {
    val context = LocalContext.current
    val refresh = rememberRefresh()
    @Composable
    fun switchRow(title: String, note: String, on: Boolean, set: (Boolean) -> Unit) = Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Switch) { set(it) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = null)
    }
    @Composable
    fun choice(question: String, options: List<Pair<String, Boolean>>, pick: (Int) -> Unit) {
        Text(question, style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { i, (label, on) -> FilterChip(selected = on, onClick = { pick(i) }, label = { Text(label) }) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        choice("אילו אירועים לשמור?", listOf("הכול" to !p.noEvents, "בלי" to p.noEvents)) { onChange(p.copy(noEvents = it == 1)) }
        choice(
            "אילו משימות לשמור?",
            listOf("הכול" to (!p.noTasks && !p.onlyMine), "רק שלי" to (!p.noTasks && p.onlyMine), "בלי" to p.noTasks),
        ) { onChange(p.copy(noTasks = it == 2, onlyMine = it == 1)) }
        if (!p.noTasks && p.onlyMine) SmallNote("רק מה שעליך לעשות, לא מה ש${if (group) "אחרים בקבוצה" else Dates.bidi(name)} יעשו")
        Text("על מה להתריע לך?", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
        if (!(p.noTasks && p.noEvents)) {
            switchRow(
                when { p.noEvents -> "משימות חדשות"; p.noTasks -> "אירועים חדשים"; else -> "משימות ואירועים חדשים" },
                if (notifySummaries) "בכל פעם שנוספים כאלה מ${if (group) "הקבוצה" else Dates.bidi(name)}" else "כבוי לכולם בהגדרות",
                !p.noNewAlerts,
            ) { onChange(p.copy(noNewAlerts = !it)) }
        }
        switchRow("נושאים", "התראה קופצת כשמדברים על נושא שבחרת", !p.noTopicAlerts) { onChange(p.copy(noTopicAlerts = !it)) }
        if (p.noTopicAlerts) return@Column
        val suggested = remember(refresh) { io.github.tpinchasi.perfectspouse.TopicAlerts.suggested(context, name) }
        var asked by remember(name) { mutableStateOf(false) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (p.topics + suggested.orEmpty().filter { s -> p.topics.none { it.equals(s, ignoreCase = true) } }).forEach { t ->
                val on = t in p.topics
                FilterChip(selected = on, onClick = { onChange(p.copy(topics = if (on) p.topics - t else p.topics + t)) }, label = { Text(t) })
            }
        }
        when {
            suggested == null && asked -> SmallNote("מחפשים נושאים בהודעות…")
            suggested == null -> TextButton(onClick = {
                asked = true
                runCatching { io.github.tpinchasi.perfectspouse.TranscribeService.suggestTopics(context, name) }
            }) { Text("להציע נושאים מההודעות") }
            suggested.isEmpty() && p.topics.isEmpty() -> SmallNote("לא מצאנו נושאים בהודעות האחרונות. אפשר לכתוב נושא משלך.")
        }
        var own by remember(name) { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                own, { own = it }, Modifier.weight(1f), singleLine = true,
                label = { Text("נושא משלך") }, placeholder = { Text("למשל: מניות, הסעות, SanDisk") },
            )
            TextButton(enabled = own.isNotBlank(), onClick = {
                val t = own.trim()
                if (p.topics.none { it.equals(t, ignoreCase = true) }) onChange(p.copy(topics = p.topics + t))
                own = ""
            }) { Text("להוסיף") }
        }
        if (p.topics.isEmpty()) SmallNote("בלי נושא, לא יגיעו התראות על נושאים.")
    }
}

/**
 * Their events into a calendar: on, the calendar picked last (or the only
 * one), else which; the calendar shown, to change. Android's permission
 * first, the first time.
 */
@Composable
private fun CalendarRow(selected: Long?, group: Boolean, onChange: (Long?) -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    var picking by remember { mutableStateOf(false) }
    val cal = remember(selected) { CalendarSync.calendar(context, selected) }
    val ask = rememberCalendarAccess { ok ->
        if (!ok) {
            nav.tell("אין לנו גישה ליומן. אפשר לתת לנו גישה בהגדרות המכשיר")
            return@rememberCalendarAccess
        }
        val all = CalendarSync.calendars(context)
        val usual = all.firstOrNull { it.id == CalendarSync.defaultCalendar(context) } ?: all.singleOrNull()
        if (usual != null) onChange(usual.id) else picking = true
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(selected != null, role = Role.Switch) { on -> if (on) ask() else onChange(null) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("לסנכרן עם יומן Google", style = MaterialTheme.typography.bodyLarge)
            Text(
                when {
                    // The designer's words (UX review round 2, 24.10.2026: E6): tasks with a day go too since round 3.
                    selected == null -> if (group) "אירועים ומשימות שיגיעו מהקבוצה הזו יסונכרנו גם עם היומן שלך" else "אירועים ומשימות שיגיעו מאיש הקשר הזה יסונכרנו גם עם היומן שלך"
                    cal == null -> "היומן שנבחר לא נמצא בטלפון."
                    else -> "ליומן " + calendarName(cal) + ". מתעדכן ונמחק שם כשמשתנה כאן."
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = selected != null, onCheckedChange = null)
    }
    if (selected != null) TextButton(onClick = { picking = true }) { Text("לבחור יומן אחר") }
    if (picking) CalendarPicker(selected, onDismiss = { picking = false }) { c ->
        CalendarSync.setDefault(context, c.id)
        onChange(c.id)
        picking = false
    }
}

/** "מה יגיע אליך": Kinds.outcome, a line each for summaries, reminders and notifications. */
@Composable
private fun Outcome(lines: List<Pair<Kinds.Line, String>>) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("מה יגיע אליך", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold))
            lines.forEach { (line, text) ->
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        when (line) {
                            Kinds.Line.SUMMARY -> Icons.Default.Forum
                            Kinds.Line.REMINDERS -> Icons.Default.Checklist
                            Kinds.Line.NOTIFY -> Icons.Default.Notifications
                            Kinds.Line.CALENDAR -> Icons.Default.CalendarMonth
                        },
                        null, Modifier.padding(top = 2.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

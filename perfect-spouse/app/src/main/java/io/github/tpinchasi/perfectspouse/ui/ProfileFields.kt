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
import io.github.tpinchasi.perfectspouse.ContactProfile.Show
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
            if (group) "לפי הבחירה נגדיר מה לסכם, על מה להזכיר ומתי להתריע. אפשר לשנות הכול כאן."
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

        // What to show, and what will come of it: a WhatsApp group's choice, not a contact's (UX review round 2,
        // 24.10.2026: E2–E4). A contact goes by its kind; one set to "רק מה שביקשתי לדעת" before can go back.
        if (!group && p.show == Show.ALERT) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("מוגדר: רק מה שביקשת לדעת", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { onChange(p.copy(show = kind?.let { Kinds.apply(p, it).show } ?: Show.ALL)) }) { Text("להראות הכול") }
        }
        if (group) Column(Modifier.spot("person:show"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("מה להראות לך מהקבוצה", style = MaterialTheme.typography.titleSmall)
        listOf(
            Show.ALL to "הכול", Show.MINE to "רק מה שקשור אליי",
            Show.SUMMARIES to "רק סיכומים", Show.ALERT to "רק מה שביקשתי לדעת",
        ).chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (v, label) ->
                    val on = p.show == v
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = androidx.compose.foundation.BorderStroke(if (on) 1.5.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp).selectable(on, role = Role.RadioButton) { onChange(p.copy(show = v)) },
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(10.dp)) {
                            Text(label, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
        }
        if (group) Outcome(Kinds.outcome(p, group, notifySummaries))

        // The rest (UX review round 2, 24.10.2026: E6).
        Text("הגדרות מתקדמות", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        val alert = p.show == Show.ALERT
        OutlinedTextField(
            p.focus, { onChange(p.copy(focus = it)) }, Modifier.fillMaxWidth().spot("person:focus"), minLines = 2,
            label = {
                Text(
                    if (alert) "מה חשוב לך לדעת?" else if (group) "נושאים שחשוב שנשים לב אליהם בתקשורת שלך עם הקבוצה"
                    else "נושאים שחשוב שנשים לב אליהם בתקשורת שלך עם איש הקשר",
                )
            },
            placeholder = { Text(if (alert) "למשל: שיח אלים, מי מוכר אופניים" else "למשל: הבית, הילדים וקניות") },
            isError = alert && p.focus.isBlank(),
            supportingText = if (alert) { { Text("רק מה שנאמר על זה יישמר כאן, בלי משימות ואירועים ובלי התראות.") } } else null,
        )
        if (group && !alert && Watch.asksForAlert(p.focus)) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("רצית רק את מה שנאמר על זה?", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { onChange(p.copy(show = Show.ALERT)) }) { Text("לבחור ׳רק מה שביקשתי לדעת׳") }
        }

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
            nav.tell("בלי גישה ליומן אי אפשר להוסיף אליו. אפשר לאפשר אותה בהגדרות הטלפון.")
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
                    // The designer's words, but events only: tasks don't go to the calendar (UX review round 2, 24.10.2026).
                    selected == null -> if (group) "אירועים שיגיעו מהקבוצה הזו יסונכרנו גם עם היומן שלך" else "אירועים שיגיעו מאיש הקשר הזה יסונכרנו גם עם היומן שלך"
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

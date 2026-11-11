package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Badge
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Profiles
import io.github.tpinchasi.perfectspouse.Reminders
import io.github.tpinchasi.perfectspouse.Settings

private data class PersonRow(
    val name: String, val relationship: String, val group: Boolean, val last: Long,
    /** "2 משימות · אסיפת הורים מחר": what's open with them, and what's next. */
    val next: String,
    /** Family without a phone (Family.kept): their page is Family's. */
    val phoneless: Boolean = false,
    /** What's not as for everyone ("בלי משימות ואירועים · התראות: מניות"; alertsBadge), on a line of its own:
     *  beside the name, it pushed the name out of the row (UX capture of 0.9.52). */
    val badge: String? = null,
)

/** What's open with `name`, and the next thing with a day. */
private fun nextWith(name: String, items: List<People.Item>, owner: String): String {
    val now = System.currentTimeMillis()
    val mine = items.filter { it.person == name && !it.task.done && Reminders.isMine(it.task, owner) }
    val open = mine.count { !it.task.event && it.task.due == null }
    val next = mine.filter { (whenOf(it) ?: 0) >= now }.minByOrNull { whenOf(it)!! }
    return listOfNotNull(
        if (open > 0) Dates.plural(open, "משימה אחת", "2 משימות", "{n} משימות") else null,
        next?.let { taskText(it.task, owner) + " " + Dates.day(whenOf(it)!!) },
    ).joinToString(" · ")
}

/**
 * אנשים (the designer's, 17.10.2026): the people and WhatsApp groups
 * followed, each with who they are and what's next with them, and family
 * without a phone ("הבת שלי · בלי טלפון"; family with one are contacts,
 * marked so); "+ להוסיף" at the top. Below: those no longer followed,
 * services that send appointments by SMS, and callers to perhaps add.
 */
@Composable
fun PeopleScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    var adding by remember { mutableStateOf(false) }
    /** Just added from the suggestions: on to who they are, and what was said before. */
    var added by remember { mutableStateOf<String?>(null) }
    val rows by loaded(refresh, Triple(emptyList<PersonRow>(), emptyList<PersonRow>(), emptyList<PersonRow>()), cache = "people") {
        val s = Settings.load(context)
        val owner = MyVoice.load(context).name
        val last = People.lastActivity(context, s)
        val items = People.items(context)
        fun row(name: String) = PersonRow(
            name, shownRelationship(Profiles.load(context, name)),
            Chats.isGroup(context, name), last[name] ?: 0, nextWith(name, items, owner), badge = alertsBadge(Profiles.load(context, name)),
        )
        // Followed, by when something last happened (a call counts too); the
        // ones no longer followed; services that sent appointments by SMS.
        val services = People.services(context).map { it.name }.toSet()
        val phoneless = io.github.tpinchasi.perfectspouse.Family.kept(context).map { m ->
            val groups = io.github.tpinchasi.perfectspouse.Family.groupsOf(context, m.name).size
            PersonRow(
                m.name, listOf(m.about.lineSequence().firstOrNull()?.trim().orEmpty().ifEmpty { "משפחה" }, if (m.contact.isBlank()) "בלי טלפון" else "").filter { it.isNotEmpty() }.joinToString(" · "),
                false, 0, if (groups > 0) Dates.plural(groups, "קבוצה אחת", "2 קבוצות", "{n} קבוצות") else "", phoneless = true,
            )
        }
        Triple(
            s.autoContacts.keys.filter { it !in services }.map(::row).sortedByDescending { it.last } + phoneless,
            People.unfollowed(context, s).map(::row),
            services.map(::row).sortedByDescending { it.last },
        )
    }
    var showUnfollowed by remember { mutableStateOf(false) }
    val suggestions by loaded(refresh, emptyList<Pair<String, Int>>(), cache = "people:suggestions") { People.frequentCallers(context, Settings.load(context), days = 7).take(3) }

    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
        item { TabHeader("אנשי קשר", onSettings = null, extra = { Box(Modifier.spot("people:add")) { Pill("להוסיף", { adding = true }, Icons.Default.Add) } }) }
        item {
            Text(
                "נסכם את התקשורת שלך עם כל מי שמופיע כאן", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
        // One block, so the tour can light all of it.
        item {
            Column(Modifier.padding(top = 6.dp).tourTarget(TourSpot.PEOPLE_LIST)) {
                if (rows.first.isEmpty()) Text(
                    "עוד לא בחרת אף אחד. ״להוסיף״ למעלה: אנשי קשר, או קבוצת וואטסאפ.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                )
                rows.first.filter { !it.group }.forEach { p -> PersonListRow(p) { if (p.phoneless) nav.family(p.name) else nav.person(p.name) } }
            }
        }
        // WhatsApp groups under a heading of their own, below the contacts (UX review round 3, 27.10.2026: E20).
        rows.first.filter { it.group }.takeIf { it.isNotEmpty() }?.let { groups ->
            item { Caption("קבוצות", Modifier.padding(horizontal = 20.dp)) }
            items(groups, key = { "g:" + it.name }) { p -> PersonListRow(p) { nav.person(p.name) } }
        }
        if (rows.second.isNotEmpty()) {
            item {
                Text(
                    (if (showUnfollowed) "להסתיר" else "להציג") + " את מי שכבר לא במעקב (${rows.second.size})",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().clickable { showUnfollowed = !showUnfollowed }.padding(horizontal = 20.dp, vertical = 14.dp),
                )
            }
            if (showUnfollowed) items(rows.second, key = { "u:" + it.name }) { p -> PersonListRow(p) { nav.person(p.name) } }
        }
        item { Caption("ארגונים ונותני שירותים", Modifier.padding(horizontal = 20.dp)) }
        item {
            Box(Modifier.padding(horizontal = 20.dp)) {
                SmallNote(
                    if (rows.third.isNotEmpty()) "קופת חולים, בנק, עירייה וחברת האשראי. אנחנו מנטרים הודעות SMS שמגיעות אליך ויוצרים מהן משימות ואירועים. אפשר להפסיק לעקוב אחרי נותני שירות לפי הצורך."
                    else if (!remember(refresh) { Settings.load(context).smsReminders }) "תזכורות מהודעות SMS כבויות (בהגדרות)."
                    else "כשתגיע הודעת SMS עם תור, תשלום או משלוח (מקופת החולים, מהבנק, מהעירייה), היא תופיע כאן ותהפוך לתזכורת.",
                )
            }
        }
        items(rows.third, key = { "svc:" + it.name }) { p -> PersonListRow(p) { nav.person(p.name) } }
        if (suggestions.isNotEmpty()) {
            item { Caption("אולי גם…", Modifier.padding(horizontal = 20.dp)) }
            items(suggestions, key = { "s:" + it.first }) { (name, n) ->
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(name, size = 40)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.bodyLarge)
                            Text(Dates.plural(n, "שיחה אחת השבוע", "2 שיחות השבוע", "{n} שיחות השבוע"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            "להוסיף", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable {
                                follow(context, name)
                                added = name
                                io.github.tpinchasi.perfectspouse.Jobs.changes.value++
                            }.padding(8.dp),
                        )
                    }
                    Hairline()
                }
            }
        }
    }
    if (adding || added != null) AddPersonFlow(added) {
        adding = false
        added = null
        io.github.tpinchasi.perfectspouse.Jobs.changes.value++
    }
}

/** A person in the list: who they are to the user, and what's next with them. */
@Composable
private fun PersonListRow(p: PersonRow, onOpen: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(p.name, group = p.group)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(p.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    val who = if (p.group) "קבוצת וואטסאפ" else p.relationship
                    if (who.isNotEmpty()) Text(" · $who", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                p.badge?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                val sub = p.next.ifEmpty { if (p.last > 0) Dates.ago(p.last) else "" }
                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, tint = MaterialTheme.colorScheme.outline)
        }
        Hairline()
    }
}

@Composable
fun SmallNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

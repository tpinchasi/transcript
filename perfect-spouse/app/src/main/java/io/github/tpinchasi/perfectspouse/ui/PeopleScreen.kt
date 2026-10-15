package io.github.tpinchasi.perfectspouse.ui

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

private data class PersonRow(val name: String, val relationship: String, val group: Boolean, val last: Long, val open: Int)

/** The people followed, and suggestions of others to add. */
@Composable
fun PeopleScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    var adding by remember { mutableStateOf(false) }
    /** Just added from the suggestions: on to who they are, and what was said before. */
    var added by remember { mutableStateOf<String?>(null) }
    val rows by loaded(refresh, Triple(emptyList<PersonRow>(), emptyList<PersonRow>(), emptyList<PersonRow>())) {
        val s = Settings.load(context)
        val owner = MyVoice.load(context).name
        val last = People.lastActivity(context, s)
        fun row(name: String): PersonRow {
            val chat = Chats.load(context, name)
            return PersonRow(
                name, shownRelationship(Profiles.load(context, name)), Chats.isGroup(context, name), last[name] ?: 0,
                chat?.tasks?.let { all -> all.count { !it.done && !it.event && Reminders.isMine(it, owner) && Chats.eventOf(it, all) == null } } ?: 0,
            )
        }
        // Followed, by when something last happened (a call counts too); the
        // ones no longer followed; services that sent appointments by SMS.
        val services = People.services(context).map { it.name }.toSet()
        Triple(
            s.autoContacts.keys.filter { it !in services }.map(::row).sortedByDescending { it.last },
            People.unfollowed(context, s).map(::row),
            services.map(::row).sortedByDescending { it.last },
        )
    }
    var showUnfollowed by remember { mutableStateOf(false) }
    // The family, with how many groups each is linked to.
    val family by loaded(refresh, emptyList<Pair<io.github.tpinchasi.perfectspouse.FamilyMember, Int>>()) {
        io.github.tpinchasi.perfectspouse.Family.all(context).map { it to io.github.tpinchasi.perfectspouse.Family.groupsOf(context, it.name).size }
    }
    val suggestions by loaded(refresh, emptyList<Pair<String, Int>>()) { People.frequentCallers(context, Settings.load(context), days = 7).take(3) }

    Box(Modifier.fillMaxSize().padding(padding)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            if (rows.first.isEmpty()) item {
                EmptyState(
                    Icons.Default.Groups, "עוד לא בחרת אף אחד",
                    "להוסיף את האנשים שחשוב לך לא לפספס מה שהם מבקשים.",
                )
            }
            items(rows.first, key = { it.name }) { p -> PersonListRow(p) { nav.person(p.name) } }
            if (rows.second.isNotEmpty()) {
                item {
                    TextButton(onClick = { showUnfollowed = !showUnfollowed }, Modifier.padding(horizontal = 8.dp)) {
                        Text((if (showUnfollowed) "להסתיר" else "להציג") + " את מי שכבר לא במעקב (${rows.second.size})")
                    }
                }
                if (showUnfollowed) items(rows.second, key = { "u:" + it.name }) { p -> PersonListRow(p) { nav.person(p.name) } }
            }
            item { FamilyList(family) }
            item { SectionTitle("שירותים", Modifier.padding(horizontal = 16.dp)) }
            item {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    SmallNote(
                        if (rows.third.isNotEmpty()) "קופת חולים, בנק, עירייה: תורים ומועדים מהודעות ה-SMS שלהם."
                        else if (!remember(refresh) { Settings.load(context).smsReminders }) "תזכורות מהודעות SMS כבויות (בהגדרות)."
                        else "כשתגיע הודעת SMS עם תור, בדיקה או תשלום (מקופת החולים, מהבנק, מהעירייה), היא תופיע כאן ותהפוך לתזכורת. " +
                            "שולח SMS שאינו איש קשר אפשר גם להוסיף מ״להוסיף״ — ואז נשמרות כל ההודעות שלו.",
                    )
                }
            }
            items(rows.third, key = { "svc:" + it.name }) { p -> PersonListRow(p) { nav.person(p.name) } }
            if (suggestions.isNotEmpty()) {
                item { SectionTitle("אולי גם…", Modifier.padding(horizontal = 16.dp)) }
                items(suggestions, key = { "s:" + it.first }) { (name, n) ->
                    ListItem(
                        headlineContent = { Text(name) },
                        supportingContent = { Text(Dates.plural(n, "שיחה אחת השבוע", "2 שיחות השבוע", "{n} שיחות השבוע")) },
                        leadingContent = { Avatar(name) },
                        trailingContent = {
                            TextButton(onClick = {
                                follow(context, name)
                                added = name
                                io.github.tpinchasi.perfectspouse.Jobs.changes.value++
                            }) { Text("להוסיף") }
                        },
                    )
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
        ExtendedFloatingActionButton(
            onClick = { adding = true },
            icon = { Icon(Icons.Default.Add, null) },
            text = { Text("להוסיף") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }
    if (adding || added != null) AddPersonFlow(added) {
        adding = false
        added = null
        io.github.tpinchasi.perfectspouse.Jobs.changes.value++
    }
}

/** A person in the list: who they are to the user, when something last
 *  happened, and how many of the user's reminders are open. */
@Composable
private fun PersonListRow(p: PersonRow, onOpen: () -> Unit) {
    ListItem(
        headlineContent = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            val parts = listOfNotNull(p.relationship.ifEmpty { null }, if (p.last > 0) Dates.ago(p.last) else null)
            if (parts.isNotEmpty()) Text(parts.joinToString(" · "))
        },
        leadingContent = { Avatar(p.name, group = p.group) },
        trailingContent = if (p.open > 0) {
            {
                Badge(Modifier.semantics { contentDescription = Dates.plural(p.open, "תזכורת פתוחה", "2 תזכורות פתוחות", "{n} תזכורות פתוחות") }) {
                    Text("${p.open}")
                }
            }
        } else null,
        modifier = Modifier.clickableRow(onOpen),
    )
}

@Composable
fun SmallNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

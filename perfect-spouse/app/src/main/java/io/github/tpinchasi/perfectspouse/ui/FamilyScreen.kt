package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Family
import io.github.tpinchasi.perfectspouse.FamilyMember
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Profiles
import io.github.tpinchasi.perfectspouse.Settings

/** The groups the user follows, to link to a family member. */
private fun groups(context: android.content.Context): List<String> =
    Settings.load(context).autoContacts.keys.filter { Chats.isGroup(context, it) }.sorted()

/** "המשפחה" on the People tab: the family members, and adding one. */
@Composable
fun FamilyList(members: List<Pair<FamilyMember, Int>>) {
    val nav = LocalNav.current
    var adding by remember { mutableStateOf(false) }
    Column {
        SectionTitle("המשפחה", Modifier.padding(horizontal = 16.dp).spot("people:family")) {
            TextButton(onClick = { adding = true }, Modifier.padding(end = 8.dp)) { Text("להוסיף") }
        }
        if (members.isEmpty()) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                SmallNote("הילדים (גם בלי טלפון) ובני משפחה: אפשר לקשר אליהם קבוצות, למשל קבוצת ההורים בכיתה — ומה שנוגע להם שם יגיע אליך כתזכורת.")
            }
        }
        for ((m, groups) in members) {
            ListItem(
                headlineContent = { Text(m.name) },
                supportingContent = {
                    val parts = listOfNotNull(m.about.ifBlank { null }, if (groups > 0) Dates.plural(groups, "קבוצה אחת", "2 קבוצות", "{n} קבוצות") else null)
                    if (parts.isNotEmpty()) Text(parts.joinToString(" · "))
                },
                leadingContent = { Avatar(m.name) },
                modifier = Modifier.clickableRow { nav.family(m.name) },
            )
        }
    }
    if (adding) FamilyDialog(null) { adding = false }
}

/** A group's page: which family members it's about. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroupFamilyRow(group: String) {
    val context = LocalContext.current
    val refresh = rememberRefresh()
    val members by loaded(refresh to group, emptyList<FamilyMember>()) { Family.all(context) }
    val linked by loaded(refresh to group, emptyList<String>()) { Family.of(context, group).map { it.name } }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("הקבוצה קשורה ל…", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            members.forEach { m ->
                FilterChip(selected = m.name in linked, onClick = {
                    Family.link(context, group, m.name, m.name !in linked)
                    Jobs.changes.value++
                }, label = { Text(Dates.bidi(m.name)) })
            }
            AssistChip(onClick = { adding = true }, label = { Text(if (members.isEmpty()) "להוסיף ילד או בן משפחה" else "מישהו אחר") }, leadingIcon = { Icon(Icons.Default.Add, null) })
        }
        SmallNote(
            if (linked.isEmpty()) "למשל קבוצת ההורים בכיתה של הבת שלך: מה שנוגע לה בקבוצה — בשם או בכינוי — יגיע אליך כתזכורת."
            else "מה שנוגע ל" + linked.joinToString(" ול") { Dates.bidi(it) } + " בקבוצה — בשם או בכינוי — יגיע אליך כתזכורת. בקשות לכל הכיתה נשארות של ״כולם״.",
        )
    }
    if (adding) FamilyDialog(null, group = group) { adding = false }
}

/** Adding a family member (`member` null) or changing one; `group`: opened
 *  from that group's page, linked from the start. Their contact is optional:
 *  not every child has a phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FamilyDialog(member: FamilyMember?, group: String? = null, onDone: () -> Unit) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(member?.name.orEmpty()) }
    var about by rememberSaveable { mutableStateOf(member?.about.orEmpty()) }
    var nicknames by rememberSaveable { mutableStateOf(member?.nicknames?.joinToString(", ").orEmpty()) }
    var contact by rememberSaveable { mutableStateOf(member?.contact.orEmpty()) }
    var contactPhone by rememberSaveable { mutableStateOf<String?>(null) }
    // The people followed (not groups), to pick their contact from.
    val people = remember { Settings.load(context).autoContacts.keys.filter { !Chats.isGroup(context, it) }.sorted() }
    var followThem by rememberSaveable { mutableStateOf(true) }
    val pick = rememberContactPicker { n, phone -> contact = n; contactPhone = phone }
    val all = remember { groups(context) }
    val linkedBefore = remember { member?.let { Family.groupsOf(context, it.name) }.orEmpty() }
    var chosen by remember { mutableStateOf((linkedBefore + listOfNotNull(group)).toSet()) }
    val taken = remember { Family.all(context).map { it.name }.toSet() - setOfNotNull(member?.name) }
    val ok = name.isNotBlank() && name.trim() !in taken
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (member == null) "בן או בת משפחה" else "לערוך") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("שם") }, placeholder = { Text("נועה") })
                OutlinedTextField(about, { about = it }, Modifier.fillMaxWidth(), label = { Text("מי זה?") }, placeholder = { Text("הבת שלי, כיתה ג׳2") })
                OutlinedTextField(
                    nicknames, { nicknames = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("כינויים (לא חובה)") }, placeholder = { Text("נועל׳ה, נוני") },
                )
                if (name.trim() in taken) SmallNote("כבר יש בן משפחה בשם הזה.")
                Text("איש קשר בטלפון (לא חובה)", style = MaterialTheme.typography.titleSmall)
                if (contact.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(contact, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        TextButton(onClick = { contact = ""; contactPhone = null }) { Text("להסיר") }
                    }
                    if (contact !in people) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickableRow { followThem = !followThem }) {
                            Checkbox(checked = followThem, onCheckedChange = { followThem = it })
                            Text("לסכם גם את השיחות וההודעות איתו או איתה", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else {
                    // Followed already, and named like them: one tap.
                    val first = name.trim().substringBefore(' ')
                    val likely = people.filter { first.length >= 2 && it.startsWith(first) }
                    if (likely.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        likely.forEach { p -> AssistChip(onClick = { contact = p }, label = { Text(Dates.bidi(p)) }) }
                    }
                    TextButton(onClick = pick) { Text("לבחור מאנשי הקשר") }
                    SmallNote("אם יש לו או לה טלפון: השיחות וההודעות איתם, ומה שהם כותבים בקבוצות, יקבלו את ההקשר.")
                }
                if (all.isNotEmpty()) {
                    Text("קבוצות שקשורות אליו או אליה", style = MaterialTheme.typography.titleSmall)
                    all.forEach { g ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickableRow { chosen = if (g in chosen) chosen - g else chosen + g }) {
                            Checkbox(checked = g in chosen, onCheckedChange = { on -> chosen = if (on) chosen + g else chosen - g })
                            Text(g, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else {
                    SmallNote("עוד אין קבוצות במעקב. אחרי שמוסיפים קבוצה (למשל קבוצת ההורים בכיתה), אפשר לקשר אותה מהדף שלה.")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = {
                val m = FamilyMember(name.trim(), about.trim(), nicknames.split(',', '،').map { it.trim() }.filter { it.isNotEmpty() }, contact.trim())
                Family.save(context, m, member?.name)
                if (m.contact.isNotEmpty()) {
                    if (m.contact !in people && followThem) follow(context, m.contact, contactPhone)
                    // Who they are, for their own calls' and messages' summaries.
                    val p = Profiles.load(context, m.contact)
                    if (p.about.isBlank() && m.about.isNotBlank()) Profiles.save(context, m.contact, p.copy(about = m.about))
                }
                for (g in all) Family.link(context, g, m.name, g in chosen)
                Jobs.changes.value++
                onDone()
            }) { Text("שמירה") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("ביטול") } },
    )
}

/** A family member's page: their groups, and what's open that names them, from everywhere. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyScreen(name: String) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val member by loaded(refresh to name, null as FamilyMember?) { Family.get(context, name) }
    val linked by loaded(refresh to name, emptyList<String>()) { Family.groupsOf(context, name) }
    val owner = remember(refresh) { MyVoice.load(context).name }
    val now = System.currentTimeMillis()
    val items by loaded(refresh to name, emptyList<People.Item>()) {
        val m = Family.get(context, name) ?: return@loaded emptyList()
        // What names them, from everywhere; and what's open with them, from their own calls and messages.
        People.items(context).filter { i ->
            !i.task.done && (Family.mentions(i.task.what, m) || Family.mentions(i.task.who, m) || (m.contact.isNotBlank() && i.person == m.contact)) &&
                (!i.task.event || (i.task.at ?: 0) > now - 6 * 3600_000L)
        }.sortedBy { it.task.at ?: it.task.due ?: Long.MAX_VALUE }
    }
    val following = remember(refresh, member) { member?.contact?.let { it.isNotBlank() && it in Settings.load(context).autoContacts } == true }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<People.Item?>(null) }
    var linking by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1) },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") } },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "עוד") }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("לערוך") }, onClick = { menu = false; editing = true })
                        DropdownMenuItem(text = { Text("להסיר מהמשפחה") }, onClick = { menu = false; confirm = true })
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
                    Avatar(name, 64)
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(name, style = MaterialTheme.typography.headlineSmall)
                        member?.about?.takeIf { it.isNotBlank() }?.let { SmallNote(it) }
                        member?.nicknames?.takeIf { it.isNotEmpty() }?.let { SmallNote("כינויים: " + it.joinToString(", ")) }
                    }
                }
            }
            member?.contact?.takeIf { it.isNotBlank() }?.let { c ->
                item {
                    ListItem(
                        headlineContent = { Text(c) },
                        supportingContent = { Text(if (following) "איש קשר · השיחות וההודעות מסוכמות" else "איש קשר") },
                        leadingContent = { Avatar(c) },
                        trailingContent = if (following) null else {
                            { TextButton(onClick = { follow(context, c); Jobs.changes.value++ }) { Text("לסכם גם אותם") } }
                        },
                        modifier = if (following) Modifier.clickableRow { nav.person(c) } else Modifier,
                    )
                }
            }
            item { SectionTitle("קבוצות") { TextButton(onClick = { linking = true }) { Text("לבחור") } } }
            if (linked.isEmpty()) item {
                Pending("עוד אין קבוצות. קבוצה שקשורה ל${Dates.bidi(name)} — למשל קבוצת ההורים בכיתה — מה שנוגע ל${Dates.bidi(name)} בה יגיע אליך.")
            }
            items(linked, key = { "g$it" }) { g ->
                ListItem(headlineContent = { Text(g) }, leadingContent = { Avatar(g, group = true) }, modifier = Modifier.clickableRow { nav.person(g) })
            }
            item { SectionTitle("מה פתוח") }
            if (items.isEmpty()) item { Pending("אין משהו פתוח שנוגע ל${Dates.bidi(name)}.") }
            items(items, key = { it.person + "\u0001" + it.task.id }) { i ->
                ReminderRow(i, owner, { on -> markDone(context, nav, i.person, i.task, on) }, { sheet = i })
            }
        }
    }
    sheet?.let { ReminderSheet(it) { sheet = null } }
    if (editing) member?.let { m ->
        FamilyDialog(m) {
            editing = false
            // Renamed: this page is under the old name.
            if (Family.get(context, name) == null) nav.back()
        }
    }
    if (linking) member?.let { m -> FamilyDialog(m) { linking = false } }
    if (confirm) ConfirmDialog(
        "להסיר את ${Dates.bidi(name)}?",
        "הקבוצות לא יהיו קשורות יותר ל${Dates.bidi(name)}. התזכורות שכבר נשמרו נשארות.",
        "להסיר", onDismiss = { confirm = false },
    ) {
        Family.delete(context, name)
        Jobs.changes.value++
        nav.back()
    }
}

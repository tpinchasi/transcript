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
import io.github.tpinchasi.perfectspouse.Settings

/** The groups the user follows, to link to a family member. */
private fun groups(context: android.content.Context): List<String> =
    Settings.load(context).autoContacts.keys.filter { Chats.isGroup(context, it) }.sorted()

/** A family contact's settings: the groups about them ("הורי כיתה ח׳3" is עופרי's class), as a group's page links them (GroupFamilyRow). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FamilyGroupsRow(name: String) {
    val context = LocalContext.current
    val refresh = rememberRefresh()
    val all = remember { groups(context) }
    val linked by loaded(refresh to name, emptyList<String>()) { Family.groupsOf(context, name) }
    Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("קבוצות שקשורות ל${Dates.bidi(name)}", style = MaterialTheme.typography.titleSmall)
        if (all.isEmpty()) SmallNote("עוד אין קבוצות במעקב. אחרי שמוסיפים קבוצה (למשל קבוצת ההורים בכיתה), אפשר לקשר אותה כאן.")
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            all.forEach { g ->
                FilterChip(selected = g in linked, onClick = {
                    Family.link(context, g, name, g !in linked)
                    Jobs.changes.value++
                }, label = { Text(Dates.bidi(g)) })
            }
        }
        if (all.isNotEmpty()) SmallNote("מה שנוגע ל${Dates.bidi(name)} בקבוצות שבחרת — בשם או בכינוי — יגיע אליך כתזכורת.")
    }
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
            AssistChip(onClick = { adding = true }, label = { Text("ילד בלי טלפון") }, leadingIcon = { Icon(Icons.Default.Add, null) })
        }
        if (members.isEmpty()) SmallNote("בני המשפחה הם אנשי הקשר שהגדרת כ׳הבת שלי׳, ׳אשתי׳ וכו׳ — וילדים בלי טלפון, שאפשר להוסיף כאן.")
        SmallNote(
            if (linked.isEmpty()) "למשל קבוצת ההורים בכיתה של הבת שלך: מה שנוגע לה בקבוצה — בשם או בכינוי — יגיע אליך כתזכורת."
            else "מה שנוגע ל" + linked.joinToString(" ול") { Dates.bidi(it) } + " בקבוצה — בשם או בכינוי — יגיע אליך כתזכורת. בקשות לכל הכיתה נשארות של ״כולם״.",
        )
    }
    if (adding) FamilyDialog(null, group = group) { adding = false }
}

/** Adding a family member without a phone (`member` null), or changing one;
 *  `group`: opened from that group's page, linked from the start. One with
 *  a phone is a contact, marked as family on their page (Kinds). One kept
 *  from before with a contact keeps it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FamilyDialog(member: FamilyMember?, group: String? = null, onDone: () -> Unit) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(member?.name.orEmpty()) }
    var about by rememberSaveable { mutableStateOf(member?.about.orEmpty()) }
    var nicknames by rememberSaveable { mutableStateOf(member?.nicknames?.joinToString(", ").orEmpty()) }
    val all = remember { groups(context) }
    val linkedBefore = remember { member?.let { Family.groupsOf(context, it.name) }.orEmpty() }
    var chosen by remember { mutableStateOf((linkedBefore + listOfNotNull(group)).toSet()) }
    val taken = remember { Family.all(context).map { it.name }.toSet() - setOfNotNull(member?.name) }
    val ok = name.isNotBlank() && name.trim() !in taken
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (member == null) "בן או בת משפחה בלי טלפון" else "לערוך") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("שם") }, placeholder = { Text("נועה") })
                OutlinedTextField(about, { about = it }, Modifier.fillMaxWidth(), label = { Text("מי זה?") }, placeholder = { Text("הבת שלי, כיתה ג׳2") })
                OutlinedTextField(
                    nicknames, { nicknames = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("כינויים (לא חובה)") }, placeholder = { Text("נועל׳ה, נוני") },
                )
                if (name.trim() in taken) SmallNote("כבר יש בן משפחה בשם הזה.")
                if (member == null) SmallNote("יש לו או לה טלפון? אפשר להוסיף אותם כאיש קשר ולבחור ׳הבת שלי׳ או ׳הבן שלי׳.")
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
                val m = FamilyMember(name.trim(), about.trim(), nicknames.split(',', '،').map { it.trim() }.filter { it.isNotEmpty() }, member?.contact.orEmpty())
                Family.save(context, m, member?.name)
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
                        DropdownMenuItem(text = { Text("למחוק") }, onClick = { menu = false; confirm = true })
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

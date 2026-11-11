package io.github.tpinchasi.perfectspouse.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Kinds
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Profiles
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.WhatsAppLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What someone is to the user, under their name: the chip chosen; or, in
 *  the user's own words, what "who are they" (ContactProfile.about, which
 *  starts as those words) says now — edited there, the name's line kept the
 *  words it was added with ("הכיתה של זוהר" for אריאל's class, 14.10.2026). */
fun shownRelationship(p: io.github.tpinchasi.perfectspouse.ContactProfile): String =
    if (p.relationship.isEmpty() || p.about.isBlank() || io.github.tpinchasi.perfectspouse.Kinds.of(p.relationship) != null) p.relationship
    else p.about.lineSequence().first().trim()

/** Under their name, what's not as for everyone: "בלי אירועים", "רק משימות שלי", "התראות: מניות, SanDisk"
 *  (TopicAlerts). Never quiet unseen. */
fun alertsBadge(p: io.github.tpinchasi.perfectspouse.ContactProfile): String? =
    listOfNotNull(
        when {
            p.noTasks && p.noEvents -> "בלי משימות ואירועים"
            p.noEvents -> "בלי אירועים"
            else -> null
        },
        when {
            p.noTasks && !p.noEvents -> "בלי משימות"
            p.onlyMine && !p.noTasks -> "רק משימות שלי"
            else -> null
        },
        if (p.noNewAlerts && !(p.noTasks && p.noEvents)) "בלי התראה על חדשים" else null,
        if (p.alertsOn) "התראות: " + p.topics.joinToString(", ") else null,
    ).joinToString(" · ").ifEmpty { null }

/** Follows `name` (calls, WhatsApp and SMS), with their number if picked
 *  from the contacts; their messages still showing are read right away. */
fun follow(context: Context, name: String, phone: String? = null) {
    Settings.update(context) { it.withContact(name, true, phone) }
    io.github.tpinchasi.perfectspouse.MessageListener.rescan()
}

/** Saves the relationship, and puts it in "who are they" if that's still empty. */
fun setRelationship(context: Context, name: String, relationship: String, about: String) {
    val p = Profiles.load(context, name)
    Profiles.save(context, name, p.copy(relationship = relationship, about = p.about.ifBlank { about }))
}

/**
 * The phone's contact picker, without the contacts permission: Android lets
 * the app read only the one contact picked. Its name is the one Samsung's
 * recordings and WhatsApp's notifications use; the number covers the rest.
 */
@Composable
fun rememberContactPicker(onPicked: (name: String, phone: String?) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data?.takeIf { r.resultCode == Activity.RESULT_OK } ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) to c.getString(1) else null }
        }.getOrNull()?.let { (name, phone) -> if (!name.isNullOrBlank()) onPicked(name.trim(), phone) }
    }
    return { launcher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }
}

/** "מי X בשבילך?" (a group: "איזו קבוצה זו?"): a kind, which sets their
 *  settings by default (Kinds), or one's own words. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RelationshipSheet(name: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val group = remember(name) { Chats.isGroup(context, name) }
    var other by remember { mutableStateOf<String?>(null) }
    // Open all the way: half open, "לדלג" was below the screen's edge (17.10.2026).
    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (group) "איזו קבוצה זו?" else "איך נגדיר את ${Dates.bidi(name)}?", style = MaterialTheme.typography.titleLarge)
            Text(
                if (group) "לפי זה נגדיר מה לסכם, ועל מה ומתי להזכיר. אפשר לשנות הכול בהגדרות של ${Dates.bidi(name)}."
                else "כדי שנוכל להבין יותר את נושאי השיחות וההודעות ביניכם, לדוגמה אם תדברו יותר על בית הספר, על אירועים בעבודה או על משימות לבית",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (if (group) Kinds.GROUPS else Kinds.PEOPLE).forEach { k ->
                    FilterChip(selected = false, onClick = {
                        Profiles.save(context, name, io.github.tpinchasi.perfectspouse.Family.withName(Kinds.apply(Profiles.load(context, name), k), name))
                        onDone()
                    }, label = { Text(k.label) })
                }
                FilterChip(selected = other != null, onClick = { other = "" }, label = { Text("אחר…") })
            }
            other?.let { text ->
                OutlinedTextField(
                    text, { other = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("במילים שלך") }, placeholder = { Text(if (group) "למשל: ועד הגן" else "למשל: השכנה, מנהלת הגן") },
                )
                Button(enabled = text.isNotBlank(), onClick = { setRelationship(context, name, text.trim(), text.trim()); onDone() }) { Text("שמירה") }
            }
            TextButton(onClick = onDone) { Text("לדלג") }
        }
    }
}

/**
 * "להוסיף": from the contacts, a WhatsApp group (from its notifications),
 * or someone called lately. With WhatsApp read directly, also anyone (and
 * any group) of WhatsApp's (WhatsAppContactsSheet).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddPersonSheet(onDismiss: () -> Unit, onAdded: (name: String, person: Boolean) -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings.load(context) }
    val picker = rememberContactPicker { name, phone ->
        follow(context, name, phone)
        onAdded(name, true)
    }
    val whatsApp = remember { WhatsAppLink.active(context) }
    var fromWhatsApp by remember { mutableStateOf(false) }
    if (fromWhatsApp) {
        WhatsAppContactsSheet(onDismiss = { fromWhatsApp = false }) { c ->
            // By the name on the phone, and the number: calls and SMS are theirs too.
            follow(context, c.name, c.phone?.let { "+$it" })
            if (c.group) Chats.saw(context, c.name, group = true)
            onAdded(c.name, true)
        }
        return
    }
    val groups by loaded(Unit, emptyList<String>()) {
        Chats.seen(context).filter { Chats.isGroup(context, it) && settings.contactFor(it) == null }
    }
    val recentChats by loaded(Unit, emptyList<String>()) {
        Chats.seen(context).filter { !Chats.isGroup(context, it) && settings.contactFor(it) == null }.take(5)
    }
    val callers by loaded(Unit, emptyList<Pair<String, Int>>()) { People.frequentCallers(context, settings).take(5) }
    val smsSenders by loaded(Unit, emptyList<Pair<String, Boolean>>()) {
        Chats.smsSeen(context).filter { settings.contactFor(it.first) == null }.take(8)
    }
    val emailSenders by loaded(Unit, emptyList<String>()) {
        Chats.emailSeen(context).filter { settings.contactFor(it) == null }.take(8)
    }
    var byEmailName by remember { mutableStateOf(false) }
    var phoneless by remember { mutableStateOf(false) }
    if (phoneless) {
        FamilyDialog(null) { phoneless = false; onDismiss() }
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Text("להוסיף", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            ListItem(
                headlineContent = { Text("מאנשי הקשר") },
                leadingContent = { Icon(Icons.Default.Contacts, null) },
                modifier = Modifier.clickableRow { picker() },
                colors = SHEET_ROW,
            )
            if (whatsApp) ListItem(
                headlineContent = { Text("מוואטסאפ") },
                supportingContent = { Text("אנשי קשר וקבוצות") },
                leadingContent = { Icon(Icons.Default.Forum, null) },
                modifier = Modifier.clickableRow { fromWhatsApp = true },
                colors = SHEET_ROW,
            )
            // A child without a phone: a family member of their own, for the groups about them (Family).
            ListItem(
                headlineContent = { Text("בן או בת משפחה בלי מספר טלפון") },
                supportingContent = { Text("נוכל לנטר משימות ואירועים בקבוצות שרלוונטיות לאיש הקשר") },
                leadingContent = { Icon(Icons.Default.ChildCare, null) },
                modifier = Modifier.clickableRow { phoneless = true },
                colors = SHEET_ROW,
            )
            if (callers.isNotEmpty() || recentChats.isNotEmpty()) {
                SubHeader("מהשיחות וההודעות האחרונות")
                callers.forEach { (name, n) ->
                    ListItem(
                        headlineContent = { Text(name) },
                        supportingContent = { Text(Dates.plural(n, "שיחה אחת לאחרונה", "2 שיחות לאחרונה", "{n} שיחות לאחרונה")) },
                        leadingContent = { Icon(Icons.Default.Call, null) },
                        modifier = Modifier.clickableRow { follow(context, name); onAdded(name, true) },
                        colors = SHEET_ROW,
                    )
                }
                recentChats.filter { c -> callers.none { it.first == c } }.forEach { name ->
                    ListItem(
                        headlineContent = { Text(name) },
                        supportingContent = { Text("וואטסאפ") },
                        leadingContent = { Avatar(name, 36) },
                        modifier = Modifier.clickableRow { follow(context, name); onAdded(name, true) },
                        colors = SHEET_ROW,
                    )
                }
            }
            if (smsSenders.isNotEmpty()) {
                SubHeader("מהודעות SMS")
                smsSenders.forEach { (name, service) ->
                    ListItem(
                        headlineContent = { Text(name) },
                        supportingContent = { Text(if (service) "לשמור ולסכם את כל ההודעות" else "מאנשי הקשר") },
                        leadingContent = { Icon(Icons.Default.Sms, null) },
                        modifier = Modifier.clickableRow {
                            follow(context, name)
                            // A service: everything it sends, kept as a service's.
                            if (service) Chats.update(context, name) { it.copy(service = true) }
                            onAdded(name, !service)
                        },
                        colors = SHEET_ROW,
                    )
                }
            }
            // Email: by the sender's name, as Gmail shows it (its notifications have no address).
            SubHeader("ממיילים")
            emailSenders.forEach { name ->
                ListItem(
                    headlineContent = { Text(name) },
                    supportingContent = { Text("מייל לאחרונה") },
                    leadingContent = { Icon(Icons.Default.Email, null) },
                    modifier = Modifier.clickableRow { follow(context, name); onAdded(name, true) },
                    colors = SHEET_ROW,
                )
            }
            ListItem(
                headlineContent = { Text("לפי שם השולח") },
                supportingContent = { Text("כמו שהוא מופיע ב-Gmail") },
                leadingContent = { Icon(Icons.Default.Email, null) },
                modifier = Modifier.clickableRow { byEmailName = true },
                colors = SHEET_ROW,
            )
            SubHeader("קבוצת וואטסאפ")
            groups.forEach { name ->
                ListItem(
                    headlineContent = { Text(name) },
                    leadingContent = { Icon(Icons.Default.Groups, null) },
                    modifier = Modifier.clickableRow { follow(context, name); onAdded(name, true) },
                    colors = SHEET_ROW,
                )
            }
            Text(
                if (whatsApp) "כל הקבוצות נמצאות ב״מוואטסאפ״ למעלה."
                else "קבוצה מופיעה כאן אחרי שמגיעה ממנה הודעה. מקבוצה מושתקת בוואטסאפ לא מגיעות התראות, אז אין לנו מה לשמור.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
        }
    }
    if (byEmailName) EmailSenderDialog(onDismiss = { byEmailName = false }) { name ->
        byEmailName = false
        follow(context, name)
        onAdded(name, true)
    }
}

/** Following someone by the name their emails come from: Gmail's
 *  notifications show the name, not the address. */
@Composable
private fun EmailSenderDialog(onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("לעקוב אחרי מיילים") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "השם של השולח, בדיוק כמו שהוא מופיע ב-Gmail. מיילים ממנו יסוכמו כמו הודעות, ויגיעו מכאן והלאה.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("שם השולח") }, placeholder = { Text("למשל: בית ספר אורט") },
                )
            }
        },
        confirmButton = { TextButton(onClick = { onDone(name.trim()) }, enabled = name.isNotBlank()) { Text("להוסיף") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

/**
 * Adding someone, start to end: "להוסיף" (or `added`, someone just added
 * elsewhere), who they are to the user (people, not services), and what was
 * already said with them, from as far back as the user chooses (CatchUp).
 */
@Composable
fun AddPersonFlow(added: String? = null, onClose: () -> Unit) {
    var picking by remember { mutableStateOf(added == null) }
    var relationship by remember { mutableStateOf(added) }
    var catchUp by remember { mutableStateOf<String?>(null) }
    if (picking) AddPersonSheet(onDismiss = onClose) { name, person ->
        picking = false
        if (person) relationship = name else catchUp = name
        io.github.tpinchasi.perfectspouse.Jobs.changes.value++
    }
    relationship?.let { name ->
        RelationshipSheet(name) {
            relationship = null
            catchUp = name
            io.github.tpinchasi.perfectspouse.Jobs.changes.value++
        }
    }
    catchUp?.let { name -> CatchUpSheet(name) { catchUp = null; onClose() } }
}

/** "מוואטסאפ": the linked WhatsApp's people and groups, the most recently
 *  active first, without those followed already; searched by name or number. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsAppContactsSheet(onDismiss: () -> Unit, onPicked: (WhatsAppLink.Contact) -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings.load(context) }
    var query by rememberSaveable { mutableStateOf("") }
    val contacts by produceState<List<WhatsAppLink.Contact>?>(null) {
        value = withContext(Dispatchers.IO) { WhatsAppLink.contacts(context) }
            .filter { WhatsAppLink.followed(settings, it.name, it.phone) == null }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Text("מוואטסאפ", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 24.dp), singleLine = true,
                label = { Text("שם או מספר") }, leadingIcon = { Icon(Icons.Default.Search, null) },
            )
            val list = contacts
            if (list == null) {
                Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("טוענים את אנשי הקשר מוואטסאפ…", style = MaterialTheme.typography.bodyMedium)
                }
                return@Column
            }
            val q = query.trim()
            // Numbers are international ("972501234567"): "050-123" is "50123" in them.
            val digits = q.filter { it.isDigit() }.trimStart('0')
            val shown = list.filter { c ->
                q.isEmpty() || c.name.contains(q, ignoreCase = true) || (digits.length >= 3 && c.phone?.contains(digits) == true)
            }
            if (shown.isEmpty()) {
                Text(
                    if (list.isEmpty()) "לא הצלחנו לטעון את אנשי הקשר מוואטסאפ. כדאי לבדוק שיש אינטרנט." else "לא נמצא",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(24.dp),
                )
            }
            LazyColumn(Modifier.heightIn(max = 520.dp)) {
                items(shown.take(MAX_SHOWN), key = { it.chat }) { c ->
                    ListItem(
                        headlineContent = { Text(c.name) },
                        supportingContent = {
                            Text(if (c.group) "קבוצה" else c.phone?.let { Dates.bidi(WhatsAppLink.display(it)) }.orEmpty())
                        },
                        leadingContent = { Avatar(c.name, 36, group = c.group) },
                        modifier = Modifier.clickableRow { onPicked(c) },
                        colors = SHEET_ROW,
                    )
                }
            }
        }
    }
}

/** Rows shown at once in WhatsAppContactsSheet (the rest by searching). */
private const val MAX_SHOWN = 300

@Composable
private fun SubHeader(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp),
    )
}

fun Modifier.clickableRow(onClick: () -> Unit): Modifier = this.clickable(onClick = onClick)

/** List rows in a bottom sheet take the sheet's colour. */
private val SHEET_ROW
    @Composable get() = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent)

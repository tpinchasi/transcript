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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Profiles
import io.github.tpinchasi.perfectspouse.Settings

/** Chosen relationship → what goes into the person's "who are they" (ContactProfile.about). */
val RELATIONSHIPS = listOf(
    "אשתי" to "אשתי", "בעלי" to "בעלי", "בת הזוג שלי" to "בת הזוג שלי", "בן הזוג שלי" to "בן הזוג שלי",
    "אמא" to "אמא שלי", "אבא" to "אבא שלי", "הבת שלי" to "הבת שלי", "הבן שלי" to "הבן שלי",
    "חבר" to "חבר קרוב", "חברה" to "חברה קרובה", "עמית/ה לעבודה" to "מישהו מהעבודה",
)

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

/** "מי X בשבילך?": chips, or one's own words. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RelationshipSheet(name: String, onDone: () -> Unit) {
    val context = LocalContext.current
    var other by remember { mutableStateOf<String?>(null) }
    fun choose(relationship: String, about: String) {
        setRelationship(context, name, relationship, about)
        onDone()
    }
    ModalBottomSheet(onDismissRequest = onDone) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("מי ${Dates.bidi(name)} בשבילך?", style = MaterialTheme.typography.titleLarge)
            Text("זה עוזר לנו להבין מי ביקש מה.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RELATIONSHIPS.forEach { (label, about) ->
                    FilterChip(selected = false, onClick = { choose(label, about) }, label = { Text(label) })
                }
                FilterChip(selected = other != null, onClick = { other = "" }, label = { Text("אחר…") })
            }
            other?.let { text ->
                OutlinedTextField(
                    text, { other = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("במילים שלך") }, placeholder = { Text("למשל: השכנה, מנהלת הגן") },
                )
                Button(enabled = text.isNotBlank(), onClick = { choose(text.trim(), text.trim()) }) { Text("לשמור") }
            }
            TextButton(onClick = onDone) { Text("לדלג") }
        }
    }
}

/**
 * "להוסיף": from the contacts, a WhatsApp group (from its notifications —
 * the app can't list WhatsApp's chats), or someone called lately.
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
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Text("להוסיף", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            ListItem(
                headlineContent = { Text("מאנשי הקשר") },
                leadingContent = { Icon(Icons.Default.Contacts, null) },
                modifier = Modifier.clickableRow { picker() },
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
                        supportingContent = { Text(if (service) "לשמור ולסכם את כל ההודעות שלהם" else "מאנשי הקשר") },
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
                "קבוצה מופיעה כאן אחרי שמגיעה ממנה הודעה. מקבוצה מושתקת בוואטסאפ לא מגיעות התראות, אז אין לנו מה לשמור.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
        }
    }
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

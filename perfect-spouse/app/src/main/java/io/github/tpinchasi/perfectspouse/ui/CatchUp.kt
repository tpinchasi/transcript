package io.github.tpinchasi.perfectspouse.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.CatchUp
import io.github.tpinchasi.perfectspouse.ChatImport
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Recent
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.SmsInbox
import io.github.tpinchasi.perfectspouse.WhatsAppExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "להביא מה שכבר היה עם X?", right after X was added (or from their page). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatchUpSheet(name: String, onDone: () -> Unit) {
    val nav = LocalNav.current
    ModalBottomSheet(onDismissRequest = onDone) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            CatchUpContent(listOf(name), onStarted = { nav.tell(it); onDone() }, onSkip = onDone)
        }
    }
}

/**
 * How far back to go (chips), what there is from then — recorded calls,
 * WhatsApp messages kept from before (Recent), SMS — and a button that
 * brings it in to be transcribed and summarized (CatchUp). Asks for what's
 * missing on the way: reading SMS, a number to find them by.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CatchUpContent(names: List<String>, onStarted: (String) -> Unit, onSkip: () -> Unit, skipLabel: String = "לא עכשיו") {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var period by rememberSaveable { mutableStateOf(CatchUp.Period.WEEK) }
    // Bumped when something that changes what's found was allowed or picked.
    var tick by remember { mutableIntStateOf(0) }
    // WhatsApp's history may be coming in (just linked): count again as it does.
    val historyComing by io.github.tpinchasi.perfectspouse.WhatsAppLink.historyProgress.collectAsState()
    val found by produceState<CatchUp.Found?>(null, period, tick, historyComing) {
        value = null
        value = withContext(Dispatchers.IO) { CatchUp.find(context, names, period.since()) }
    }
    val smsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    var numberFor by remember { mutableStateOf<String?>(null) }
    val picker = rememberContactPicker { _, phone ->
        val who = numberFor
        if (who != null && !phone.isNullOrBlank()) Settings.update(context) { it.copy(phones = it.phones + (who to phone)) }
        tick++
    }
    var exportHelp by remember { mutableStateOf(false) }
    val one = names.singleOrNull()
    val people = found?.people.orEmpty()
    val service = people.isNotEmpty() && people.all { it.service }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            when {
                one == null -> "להביא גם מה שכבר היה?"
                service -> "להביא הודעות קודמות מ-${Dates.bidi(one)}?"
                else -> "להביא מה שכבר היה עם ${Dates.bidi(one)}?"
            },
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            (if (service) "נסכם את ההודעות מהתקופה שבחרת" else "נתמלל ונסכם שיחות והודעות מהתקופה שבחרת") +
                ", ונוסיף מהן תזכורות. הכול על הטלפון, ברקע.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CatchUp.Period.entries.forEach { p ->
                FilterChip(selected = p == period, onClick = { period = p }, label = { Text(p.label) })
            }
        }
        val f = found
        if (f == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("מחפשים…", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            if (people.any { !it.group && !it.service }) {
                FoundRow(
                    Icons.Default.Call,
                    if (f.calls == 0) "אין שיחות מוקלטות שעוד לא סוכמו"
                    else Dates.plural(f.calls, "שיחה מוקלטת אחת", "2 שיחות מוקלטות", "{n} שיחות מוקלטות") + " · " + Dates.length(f.callMs / 1000.0),
                )
            }
            if (people.any { !it.service }) {
                val keptFrom = keptFrom(context)
                FoundRow(
                    Icons.Default.Forum,
                    if (f.whatsApp == 0) "אין הודעות וואטסאפ שמורות מהתקופה הזו"
                    else Dates.plural(f.whatsApp, "הודעת וואטסאפ אחת", "2 הודעות וואטסאפ", "{n} הודעות וואטסאפ"),
                    note = if (f.since < keptFrom) "מוואטסאפ נשמרות אצלנו הודעות רק ${fromDay(keptFrom)}. ישנות יותר אפשר להביא בייצוא של הצ׳אט." else null,
                ) {
                    if (f.since < keptFrom) TextButton(onClick = { exportHelp = !exportHelp }) { Text(if (exportHelp) "להסתיר" else "איך מייצאים?") }
                }
                if (exportHelp) ExportHelp(one)
            }
            if (people.any { !it.group }) {
                val noNumber = people.firstOrNull { it.noNumber }
                when {
                    !SmsInbox.canRead(context) -> FoundRow(
                        Icons.Default.Sms,
                        if (f.sms == 0) "כדי להביא הודעות SMS צריך אישור לקרוא אותן"
                        else Dates.plural(f.sms, "הודעת SMS אחת", "2 הודעות SMS", "{n} הודעות SMS") + " מהחודש האחרון",
                        note = "עם אישור נביא גם הודעות ישנות יותר, וגם את מה שענית.",
                    ) { TextButton(onClick = { smsPermission.launch(Manifest.permission.READ_SMS) }) { Text("לאפשר") } }
                    noNumber != null -> FoundRow(
                        Icons.Default.Sms,
                        if (f.sms == 0) "אין הודעות SMS שמורות" else Dates.plural(f.sms, "הודעת SMS אחת", "2 הודעות SMS", "{n} הודעות SMS"),
                        note = "כדי למצוא את כל ה-SMS של ${Dates.bidi(noNumber.name)} צריך לבחור אותו מאנשי הקשר.",
                    ) { TextButton(onClick = { numberFor = noNumber.name; picker() }) { Text("לבחור") } }
                    else -> FoundRow(
                        Icons.Default.Sms,
                        if (f.sms == 0) "אין הודעות SMS מהתקופה הזו" else Dates.plural(f.sms, "הודעת SMS אחת", "2 הודעות SMS", "{n} הודעות SMS"),
                    )
                }
            }
        }
        Button(
            enabled = f != null && !f.nothing,
            onClick = {
                val what = f ?: return@Button
                scope.launch { withContext(Dispatchers.IO) { runCatching { CatchUp.run(context, what) } } }
                onStarted("מביאים " + CatchUp.describe(what) + ". נודיע כשהסיכום מוכן.")
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("להביא ולסכם") }
        TextButton(onClick = onSkip, Modifier.align(Alignment.CenterHorizontally)) { Text(skipLabel) }
    }
}

/** "מהיום", "מאתמול", "מיום שלישי", "מ-15.10". */
private fun fromDay(ms: Long): String = Dates.dayTitle(ms).let { if (it.first().isDigit()) "מ-$it" else "מ$it" }

/** Since when WhatsApp messages are kept (Recent): this version's install,
 *  at most a month back, or WhatsApp's history while it's kept. */
private fun keptFrom(context: Context): Long = Recent.keptFrom(context)

@Composable
private fun FoundRow(icon: ImageVector, text: String, note: String? = null, action: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge)
            note?.let { SmallNote(it) }
            action?.invoke()
        }
    }
}

/** How to export a chat from WhatsApp into the app. */
@Composable
fun ExportHelp(name: String?) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "1. לפתוח את הצ׳אט" + (name?.let { " עם ${Dates.bidi(it)}" } ?: "") + " בוואטסאפ\n" +
                "2. ⋮ ← עוד ← ייצוא צ׳אט\n" +
                "3. ״לצרף מדיה״ — כדי שנשמע גם הודעות קוליות\n" +
                "4. בחלון השיתוף: ״שמתי לב״",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedButton(onClick = { openWhatsApp(context, name) }) { Text("לפתוח את וואטסאפ") }
    }
}

/** WhatsApp, at `name`'s chat if their number is known. */
private fun openWhatsApp(context: Context, name: String?) {
    val digits = name?.let { Settings.load(context).phones[it] }?.filter { it.isDigit() }
    val international = digits?.let { if (it.startsWith("0")) "972" + it.drop(1) else it }
    val chat = international?.let { Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$it")).setPackage("com.whatsapp") }
    val app = context.packageManager.getLaunchIntentForPackage("com.whatsapp")
    for (intent in listOfNotNull(chat, app)) {
        if (runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}

/**
 * A chat exported from WhatsApp, shared into the app: whose it is (as
 * WhatsApp named it, or picked), from how far back, and how much that is.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ImportSheet(intent: Intent, onDone: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(true) }
    var person by rememberSaveable { mutableStateOf<String?>(null) }
    val export by produceState<ChatImport.Export?>(null, intent) {
        value = withContext(Dispatchers.IO) { runCatching { ChatImport.read(context, intent) }.getOrNull() }
        // As followed, if they are (a number may be written differently).
        if (person == null) person = value?.name?.let { Settings.load(context).contactFor(it) ?: it }
        reading = false
    }
    val followed = remember { Settings.load(context).autoContacts.keys.sorted() }
    var period by rememberSaveable { mutableStateOf(CatchUp.Period.MONTH) }
    fun close() {
        ChatImport.discard(context)
        onDone()
    }
    ModalBottomSheet(onDismissRequest = ::close) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val e = export
            when {
                reading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("קוראים את הצ׳אט…", style = MaterialTheme.typography.bodyLarge)
                }
                e == null -> {
                    Text("זה לא נראה כמו צ׳אט שיוצא מוואטסאפ", style = MaterialTheme.typography.titleLarge)
                    ExportHelp(null)
                    TextButton(onClick = ::close) { Text("סגירה") }
                }
                else -> {
                    val who = person.orEmpty()
                    Text("להביא צ׳אט מוואטסאפ", style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(
                        who, { person = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(if (e.group) "שם הקבוצה" else "עם מי הצ׳אט") },
                    )
                    val others = followed.filter { it != who }.take(8)
                    if (e.name == null && others.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        others.forEach { n -> FilterChip(selected = false, onClick = { person = n }, label = { Text(n) }) }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CatchUp.Period.entries.forEach { p ->
                            FilterChip(selected = p == period, onClick = { period = p }, label = { Text(p.label) })
                        }
                    }
                    val since = period.since()
                    val n = ChatImport.count(e, since)
                    val voice = e.lines.count { l -> l.sender != null && e.time(l) >= since && l.attachment?.let(WhatsAppExport::kindOf) == "voice" && e.files.isNotEmpty() }
                    Text(
                        if (n == 0) "אין הודעות מהתקופה הזו" + (e.first?.let { " (הראשונה ${Dates.day(it)})" } ?: "")
                        else Dates.plural(n, "הודעה אחת", "2 הודעות", "{n} הודעות") +
                            (if (voice > 0) ", מתוכן " + Dates.plural(voice, "הודעה קולית אחת", "2 הודעות קוליות", "{n} הודעות קוליות") else ""),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (e.files.isEmpty()) SmallNote("הצ׳אט יוצא בלי מדיה: הודעות קוליות ותמונות לא ייכללו.")
                    Button(
                        enabled = n > 0 && who.isNotBlank(),
                        onClick = {
                            val name = who.trim()
                            scope.launch {
                                val added = withContext(Dispatchers.IO) { runCatching { ChatImport.save(context, e, name, since) }.getOrDefault(0) }
                                nav.tell(
                                    if (added == 0) "כל ההודעות האלה כבר שמורות"
                                    else "נוספו " + Dates.plural(added, "הודעה אחת", "2 הודעות", "{n} הודעות") + ". נודיע כשהסיכום מוכן.",
                                )
                                nav.home(Tab.PEOPLE)
                                nav.person(name)
                                onDone()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("להביא ולסכם") }
                    TextButton(onClick = ::close, Modifier.align(Alignment.CenterHorizontally)) { Text("ביטול") }
                }
            }
        }
    }
}

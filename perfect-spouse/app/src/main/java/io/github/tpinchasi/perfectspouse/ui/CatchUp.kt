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
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.SharedFiles
import io.github.tpinchasi.perfectspouse.SmsInbox
import io.github.tpinchasi.perfectspouse.WhatsAppLink
import io.github.tpinchasi.perfectspouse.WhatsAppExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "להביא מה שכבר היה עם X?", right after X was added (or from their page). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatchUpSheet(name: String, onDone: () -> Unit) {
    val nav = LocalNav.current
    // Open all the way: half open, "להביא ולסכם" was below the screen's edge (17.10.2026).
    ModalBottomSheet(onDismissRequest = onDone, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            CatchUpContent(listOf(name), onStarted = { nav.tell(it); onDone() }, onSkip = onDone)
        }
    }
}

/**
 * How far back to go (chips), what there is from then — recorded calls,
 * SMS, and whether WhatsApp's can be asked for (read directly) — and a button
 * that brings it in to be transcribed and summarized (CatchUp). Asks for
 * what's missing on the way: reading SMS, a number to find them by.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CatchUpContent(names: List<String>, onStarted: (String) -> Unit, onSkip: () -> Unit, skipLabel: String = "לא עכשיו") {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var period by rememberSaveable { mutableStateOf(CatchUp.Period.WEEK) }
    // Bumped when something that changes what's found was allowed or picked.
    var tick by remember { mutableIntStateOf(0) }
    val found by produceState<CatchUp.Found?>(null, period, tick) {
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
                one == null -> "לסכם גם שיחות והודעות קודמות?"
                service -> "לסכם הודעות קודמות מ-${Dates.bidi(one)}?"
                else -> "לסכם שיחות והודעות קודמות עם ${Dates.bidi(one)}?"
            },
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            (if (service) "נסכם את ההודעות מהתקופה שבחרת" else "נתמלל ונסכם שיחות והודעות מהתקופה שבחרת") +
                ", ונאסוף מתוכן אירועים ומשימות.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Asked above the choice (UX review round 2, 24.10.2026: A15).
        Text(
            if (service || people.isNotEmpty() && people.none { !it.group && !it.service }) "מאיזו תקופה לסכם הודעות קודמות?"
            else "מאיזו תקופה לסכם שיחות והודעות קודמות?",
            style = MaterialTheme.typography.titleSmall,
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
                // Read directly: asked of WhatsApp. From notifications: an export.
                val direct = WhatsAppLink.active(context)
                FoundRow(
                    Icons.Default.Forum,
                    when {
                        f.whatsApp > 0 -> "הודעות וואטסאפ מהתקופה הזו — נבקש אותן מוואטסאפ"
                        f.whatsAppLater > 0 -> "הודעות וואטסאפ מהתקופה הזו — נבקש אותן מוואטסאפ כשהצ׳אט יגיע"
                        direct -> "לא מצאנו את הצ׳אט בוואטסאפ"
                        else -> "אפשר לייצא לכאן הודעות וואטסאפ קודמות"
                    },
                    note = when {
                        f.whatsApp > 0 -> null
                        f.whatsAppLater > 0 -> "וואטסאפ שולח את הצ׳אטים כמה דקות אחרי החיבור, או כשמגיעה מהם הודעה. אם זה לא קורה, אפשר לייצא את הצ׳אט."
                        direct -> "אפשר להביא אותן בייצוא של הצ׳אט."
                        // The designer's words, in the text's own size (UX review round 2, 24.10.2026: E19).
                        else -> "אנחנו לא מחוברים לוואטסאפ שלך ולא יכולים לקרוא התכתבויות קודמות " +
                            (if (one != null && people.singleOrNull()?.group == true) "עם הקבוצה" else "עם איש הקשר") +
                            ". כדי שנוכל לסכם את ההתכתבות שלך" + (one?.let { " עם ${Dates.bidi(it)}" } ?: "") +
                            ", צריך לייצא את ההתכתבות לכאן, או לחבר את וואטסאפ."
                    },
                    bigNote = f.whatsApp == 0 && f.whatsAppLater == 0 && !direct,
                ) {
                    if (f.whatsApp == 0) Column {
                        TextButton(onClick = { exportHelp = !exportHelp }) { Text(if (exportHelp) "להסתיר" else "איך מייצאים?") }
                        // Linking, right here: it was "בהגדרות" (17.10.2026).
                        if (!direct) TextButton(onClick = { onSkip(); nav.fix(SetupStep.WHATSAPP_LINK) }) { Text("לחבר את וואטסאפ") }
                    }
                }
                if (exportHelp) ExportHelp(one)
            }
            // Google Play's version doesn't read the SMS inbox (PLAY.md).
            if (people.any { !it.group } && !io.github.tpinchasi.perfectspouse.BuildConfig.PLAY) {
                val noNumber = people.firstOrNull { it.noNumber }
                when {
                    !SmsInbox.canRead(context) -> FoundRow(
                        Icons.Default.Sms,
                        "כדי להביא הודעות SMS צריך אישור לקרוא אותן",
                        note = "נקרא אותן רק כשמבקשים להביא, וגם את מה שענית.",
                    ) { TextButton(onClick = { smsPermission.launch(Manifest.permission.READ_SMS) }) { Text("לאפשר") } }
                    noNumber != null -> FoundRow(
                        Icons.Default.Sms,
                        if (f.sms == 0) "לא מצאנו הודעות SMS" else Dates.plural(f.sms, "הודעת SMS אחת", "2 הודעות SMS", "{n} הודעות SMS"),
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
                onStarted(
                    "מביאים " + CatchUp.describe(what) + ". " +
                        if (io.github.tpinchasi.perfectspouse.Models.summaryModelFile(context) == null) "נסכם כשההורדה תסתיים, ובינתיים זה מחכה ב״מה קורה עכשיו״."
                        else "זה ייקח זמן: עובדים לאט, כדי שהטלפון לא יתחמם.",
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("להמשיך") }
        TextButton(onClick = onSkip, Modifier.align(Alignment.CenterHorizontally)) { Text(skipLabel) }
    }
}

@Composable
private fun FoundRow(icon: ImageVector, text: String, note: String? = null, bigNote: Boolean = false, action: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge)
            note?.let { if (bigNote) Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) else SmallNote(it) }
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
                "4. בחלון השיתוף: IFocus",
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
fun ImportSheet(intent: Intent, onOther: () -> Unit = {}, onDone: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(true) }
    var person by rememberSaveable { mutableStateOf<String?>(null) }
    val export by produceState<ChatImport.Export?>(null, intent) {
        value = withContext(Dispatchers.IO) { runCatching { ChatImport.read(context, intent) }.getOrNull() }
        // Something else, the app reads (a link, text, pictures): SharedFileSheet.
        if (value == null && withContext(Dispatchers.IO) { runCatching { SharedFiles.items(context, intent).any { it.kind != null } }.getOrDefault(false) }) {
            ChatImport.discard(context)
            onOther()
            return@produceState
        }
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

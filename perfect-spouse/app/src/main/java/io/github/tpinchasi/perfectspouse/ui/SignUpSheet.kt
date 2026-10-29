package io.github.tpinchasi.perfectspouse.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.google.android.gms.common.api.ApiException
import io.github.tpinchasi.perfectspouse.ChatMessage
import io.github.tpinchasi.perfectspouse.ChatTask
import io.github.tpinchasi.perfectspouse.Chats
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Documents
import io.github.tpinchasi.perfectspouse.Family
import io.github.tpinchasi.perfectspouse.GoogleAccess
import io.github.tpinchasi.perfectspouse.GoogleSheets
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Links
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.Reminders
import io.github.tpinchasi.perfectspouse.SignUps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** A sign-up sheet, read now: its name, its free rows, the user's, and what else they have on each free day. */
private class Turns(val title: String?, val found: SignUps.Found, val busyDays: Map<LocalDate, List<String>>)

/** Undoing a sign-up outlives the sheet it was made in. */
private val undoScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/**
 * Signing up in a sheet linked in `chat` (`message`'s): its free rows as the
 * sheet is now — a turn on a date, something to bring, a role — each with
 * who else is down on it, and, on a date, what the user already has that
 * day; what will be written, and where; then, on "לרשום", the user's Google
 * permission (asked the first time, on Google's screens) and the name
 * written, only into an empty cell (GoogleSheets). A turn on a date becomes
 * an event, reminded of the evening before; anything else, a task; either
 * remembers its cell (ChatTask.signUp). Without the permission, the sheet
 * opens with the name copied, to paste. With `replacing` (the event of a
 * turn taken here, on "שינוי מועד האירוע": the sheet's free rows are its
 * dates), once the new cell is written the one before is cleared from the
 * sheet, and the event moves (SignUps.moved).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignUpSheet(chat: String, message: ChatMessage, replacing: ChatTask? = null, onDone: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val url = message.media?.source.orEmpty()
    val family = remember { Family.of(context, chat).ifEmpty { Family.all(context) } }
    var reload by remember { mutableIntStateOf(0) }
    var turns by remember { mutableStateOf<Turns?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(reload) {
        failed = null
        withContext(Dispatchers.IO) {
            runCatching {
                val (f, title) = Links.fetchSheet(context, url)
                try {
                    val today = LocalDate.now()
                    val found = SignUps.find(Documents.grids(f), today, Links.names(context, family), Links.lastName(context))
                    Turns(title ?: message.media?.name, found, busyDays(context, found.free.mapNotNull { it.date }.toSet()))
                } finally {
                    f.delete()
                }
            }
        }.onSuccess { turns = it }.onFailure { failed = (it as? Links.NotOpened)?.message ?: "לא הצלחנו לפתוח את הגיליון (אין אינטרנט?)" }
    }
    var picked by remember { mutableStateOf<SignUps.Slot?>(null) }
    // The name to write: as it was written for the turn being moved, or the family's.
    var text by rememberSaveable {
        mutableStateOf(replacing?.let { SignUps.Registration.decode(it.signUp)?.text } ?: SignUps.nameToWrite(MyVoice.load(context).name, family))
    }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    /** All the free rows, not only the first: "עוד". */
    var all by remember { mutableStateOf(false) }
    val account = remember { GoogleAccess.account(context) }

    /** Written: a turn on a date as an event, anything else as a task; the card gone; and "לבטל" for a while. */
    suspend fun signedUp(slot: SignUps.Slot, written: String, token: String) {
        val title = turns?.title ?: message.media?.name ?: "הגיליון"
        val now = System.currentTimeMillis()
        val id = GoogleSheets.id(url)!!
        // Where it went, kept on the event: one thing, here and in the sheet (SignUps.Registration).
        val registration = SignUps.Registration(id, slot.tab, slot.row, slot.column, written)
        // A change of turn ("שינוי מועד האירוע"): the same event, moved; the turn before is cleared from the sheet.
        val event = if (replacing != null) SignUps.moved(replacing, registration, slot) else SignUps.made(title, registration, slot, now)
        val old = replacing?.let { SignUps.Registration.decode(it.signUp) }
        val oldCleared = withContext(Dispatchers.IO) {
            // New, or the one it replaces as it is now (restoreTask puts back by id).
            Chats.restoreTask(context, chat, event)
            // Signed up: not offered again, until the sheet says otherwise (Links.refreshSignUps).
            Chats.updateMessage(context, chat, message) { m ->
                m.copy(media = m.media?.copy(
                    free = maxOf(0, (m.media.free ?: 1) - 1), checked = now,
                    mine = listOfNotNull(m.media.mine, "${written.trim()} — ${slot.label}").joinToString("; "),
                ))
            }
            old?.let { o -> runCatching { GoogleSheets.undo(token, o.sheetId, o.range, o.text) }.getOrDefault(false) }
        }
        Jobs.changes.value++
        val range = SignUps.a1(slot)
        val moved = when {
            replacing == null -> null
            replacing.event -> "המועד שונה: ${slot.label}"
            else -> "הרישום הועבר: ${slot.label}"
        }
        if (old != null && oldCleared != true) nav.tell("$moved. התור הקודם לא נמחק מהגיליון: כדאי לפתוח אותו ולמחוק בעצמך")
        else nav.tell(moved?.let { "$it, גם בגיליון" } ?: "נרשמת: ${slot.label}", undo = {
            undoScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val fresh = GoogleAccess.authorize(context).accessToken ?: error("no token")
                        GoogleSheets.undo(fresh, id, range, written).also {
                            // The turn before, back in the sheet too.
                            if (old != null) GoogleSheets.signUp(fresh, old.sheetId, old.range, old.text)
                        }
                    }.getOrDefault(false)
                }
                withContext(Dispatchers.IO) {
                    if (replacing != null) Chats.restoreTask(context, chat, replacing) else Chats.setTask(context, chat, event, null)
                    Chats.updateMessage(context, chat, message) { it.copy(media = message.media) }
                }
                Jobs.changes.value++
                if (!ok) nav.tell("לא הצלחנו למחוק מהגיליון: כדאי לפתוח אותו ולמחוק בעצמך")
            }
        })
        onDone()
    }

    suspend fun write(token: String, again: Boolean = true) {
        val slot = picked ?: return
        val written = text.trim()
        val id = GoogleSheets.id(url)
        if (id == null) {
            problem = "את הגיליון הזה אי אפשר לערוך מכאן."
            busy = false
            return
        }
        val outcome = withContext(Dispatchers.IO) { runCatching { GoogleSheets.signUp(token, id, SignUps.a1(slot), written) } }
        outcome.onSuccess { o ->
            when (o) {
                GoogleSheets.Outcome.Done -> signedUp(slot, written, token)
                is GoogleSheets.Outcome.Taken -> {
                    problem = "מישהו כבר רשום שם (״${o.by}״). אפשר לבחור משהו אחר."
                    picked = null
                    reload++
                }
                GoogleSheets.Outcome.NotKept -> problem = "הגיליון לא שמר את השם. אפשר לפתוח אותו ולכתוב בעצמך."
            }
        }.onFailure { e ->
            when {
                e is GoogleSheets.Expired && again -> {
                    GoogleAccess.forget(context, token)
                    val r = runCatching { GoogleAccess.authorize(context) }.getOrNull()
                    val fresh = r?.accessToken
                    if (fresh != null && !r.hasResolution()) return write(fresh, again = false)
                    problem = "Google ביקש אישור מחדש. אפשר ללחוץ שוב על ״לרשום״."
                }
                e is GoogleSheets.NotAllowed -> {
                    // The per-file permission doesn't cover this sheet (any more): Google's picker again on the next "לרשום".
                    GoogleAccess.ungrant(context, id)
                    problem = "Google לא מאפשר ל${account?.let { "חשבון $it" } ?: "חשבון שלך"} לערוך את הגיליון הזה. " +
                        "אפשר ללחוץ שוב על ״לרשום״ ולבחור את הגיליון במסך של Google, או לפתוח אותו ולכתוב בעצמך."
                }
                else -> problem = "לא הצלחנו לכתוב בגיליון (אין אינטרנט?)."
            }
        }
        busy = false
    }

    /** The sheet being picked on Google's screen (GoogleAccess.pick): the first time with this sheet. */
    var pickingId by remember { mutableStateOf<String?>(null) }

    // Google's screens: the first time with this sheet, its picker showing the sheet to pick (that's what
    // lets the app write in it); later, only if the permission lapsed (the 7 days of testing).
    val asked = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val result = runCatching { GoogleAccess.fromIntent(context, r.data) }.getOrNull()
        val token = result?.accessToken
        val wanted = pickingId
        if (result == null || token == null) {
            busy = false
            problem = "בלי אישור של Google אי אפשר לרשום מכאן. אפשר לפתוח את הגיליון ולכתוב בעצמך."
        } else if (wanted != null && wanted !in GoogleAccess.picked(result)) {
            busy = false
            problem = "הגיליון לא נבחר במסך של Google, אז אי אפשר לכתוב בו מכאן. אפשר לנסות שוב, או לפתוח אותו ולכתוב בעצמך."
        } else {
            if (wanted != null) GoogleAccess.grant(context, wanted)
            GoogleAccess.given(context, result)
            scope.launch { write(token) }
        }
    }

    fun signUp() {
        busy = true
        problem = null
        scope.launch {
            val id = GoogleSheets.id(url)
            pickingId = id?.takeIf { !GoogleAccess.granted(context, it) }
            val r = runCatching { pickingId?.let { GoogleAccess.pick(context, it) } ?: GoogleAccess.authorize(context) }.getOrElse { e ->
                busy = false
                problem = "לא הצלחנו לקבל אישור מ-Google" + ((e as? ApiException)?.statusCode?.let { " ($it)" } ?: "") +
                    ". אפשר לפתוח את הגיליון ולכתוב בעצמך."
                return@launch
            }
            val pending = r.pendingIntent
            if (r.hasResolution() && pending != null) {
                asked.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                return@launch
            }
            GoogleAccess.given(context, r)
            r.accessToken?.let { write(it) } ?: run {
                busy = false
                problem = "Google לא נתן אישור. אפשר לפתוח את הגיליון ולכתוב בעצמך."
            }
        }
    }

    /** Without the permission: the sheet, with the name to paste. */
    fun openSheet() {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("שם", text.trim()))
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        nav.tell("השם הועתק" + (picked?.let { ". להדביק בשורה של ״${it.label}״" } ?: ""))
        onDone()
    }

    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val t = turns
            Text(
                when {
                    // The designer's words (UX review round 3, 27.10.2026: H10, H11).
                    replacing == null -> "אפשרויות הרשמה"
                    replacing.event -> "שינוי מועד האירוע"
                    else -> "לעבור לשורה אחרת בגיליון"
                },
                style = MaterialTheme.typography.titleLarge,
            )
            (t?.title ?: message.media?.name)?.let { Text("״$it״", style = MaterialTheme.typography.bodyLarge) }
            if (replacing != null) SmallNote("מה שפנוי בגיליון. הרישום הנוכחי יימחק ממנו עם המעבר")
            when {
                failed != null -> {
                    Pending(failed!!, error = true)
                    TextButton(onClick = { reload++ }) { Text("לנסות שוב") }
                }
                t == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("בודקים מה פנוי…", style = MaterialTheme.typography.bodyLarge)
                }
                else -> {
                    if (t.found.mine.isNotEmpty()) SmallNote("כבר רשומים: " + t.found.mine.joinToString("; "))
                    // A row once, in its first free cell.
                    val days = SignUps.rows(t.found)
                    if (days.isEmpty()) {
                        Pending(
                            if (t.found.mine.isEmpty()) "לא מצאנו בגיליון מקום פנוי להירשם אליו. אפשר לפתוח אותו ולבדוק."
                            else "אין עוד מקומות פנויים.",
                        )
                    } else {
                        SectionTitle("מה פנוי")
                        // The first few, so "לרשום" stays near; the rest on asking (the picked one always).
                        days.filterIndexed { i, slot -> all || i < SHOWN || picked?.let { it.tab == slot.tab && it.row == slot.row } == true }.forEach { slot ->
                            val on = picked?.let { it.tab == slot.tab && it.row == slot.row } == true
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(on, role = Role.RadioButton) { picked = slot; problem = null },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = on, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(slot.label, style = MaterialTheme.typography.bodyLarge)
                                    val with = slot.others.takeIf { it.isNotEmpty() }?.let { "עם " + it.joinToString(", ") }
                                    val clash = slot.date?.let { t.busyDays[it] }?.let { "יש לך באותו יום: " + it.joinToString(", ") }
                                    listOfNotNull(with, clash).forEach {
                                        Text(
                                            it, style = MaterialTheme.typography.bodySmall,
                                            color = if (it == clash) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                        if (!all && days.size > SHOWN) TextButton(onClick = { all = true }) { Text("עוד ${days.size - SHOWN}") }
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("מה לכתוב") })
                        picked?.let {
                            // A list with no headings (SignUps.shaped): its row alone.
                            SmallNote("נכתוב ״${text.trim()}״ " + (if (it.heading.isBlank()) "" else "בעמודה ״${it.heading}״, ") + "בשורה של ״${it.label}״ — רק אם האפשרות עדיין קיימת.")
                        }
                    }
                    problem?.let { Pending(it, error = true) }
                    if (days.isNotEmpty()) Button(
                        enabled = picked != null && text.isNotBlank() && !busy,
                        onClick = ::signUp,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (busy) "רושמים…" else "אישור") }
                    TextButton(onClick = ::openSheet, Modifier.align(Alignment.CenterHorizontally)) {
                        Text(if (days.isEmpty()) "לפתוח את הגיליון" else "לפתוח את הגיליון ולכתוב בעצמי")
                    }
                    SmallNote(
                        account?.let { "נרשם מחשבון Google ‏${Dates.bidi(it)}." }
                            ?: "בפעם הראשונה בכל גיליון, Google יבקש לאשר גישה לגיליון הזה בלבד: בוחרים אותו במסך של Google. האפליקציה כותבת רק כשלוחצים ״לרשום״, ורק בתא ריק.",
                    )
                }
            }
        }
    }
}

/** Free rows shown before "עוד". */
private const val SHOWN = 6

/** What the user already has on these days: their open events and reminders, from all chats. */
private fun busyDays(context: android.content.Context, days: Set<LocalDate>): Map<LocalDate, List<String>> {
    if (days.isEmpty()) return emptyMap()
    val owner = MyVoice.load(context).name
    val zone = ZoneId.systemDefault()
    return Chats.all(context).flatMap { c -> c.tasks.filter { !it.done && Reminders.isMine(it, owner) } }
        .mapNotNull { t -> (t.at ?: t.due)?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }?.takeIf { it in days }?.let { it to t.what } }
        .groupBy({ it.first }, { it.second })
}

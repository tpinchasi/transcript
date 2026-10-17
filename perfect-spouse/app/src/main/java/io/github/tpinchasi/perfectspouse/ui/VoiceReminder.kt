package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Surface
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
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
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Repeat
import io.github.tpinchasi.perfectspouse.Shopping
import io.github.tpinchasi.perfectspouse.Mic
import io.github.tpinchasi.perfectspouse.PcmFile
import io.github.tpinchasi.perfectspouse.VoiceReminder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class Stage { RECORDING, WRITING, READING, CHOOSE, TASK, WHEN, ASK_TASKS, CONFIRM_LIST, FAILED, NO_MIC }

/** Nothing to lose: a tap beside the sheet may close it. */
private val CLOSABLE = setOf(Stage.FAILED, Stage.NO_MIC)

/** What was said for the shopping list: the things, and the words heard. */
private class ForList(val things: List<String>, val heard: String)

/** Saved as a task (no day) or a reminder (with one). */
private enum class Kind { TASK, REMINDER }

/**
 * The voice button (the designer's, 17.10.2026). It records what the user
 * says, writes it down and reads it (VoiceReminder); then:
 *  - from בקרוב: while listening, "מה ליצור?" — a task or a reminder, if
 *    the user picks; a day and a time said: a reminder, saved at once, with
 *    "לבטל"; else, if not picked: "איך לשמור את זה?" — a task (shown once
 *    more before saving) or a reminder ("מתי להזכיר?");
 *  - from משימות (`fromTasks`): no date said, a task at once; a date said:
 *    a task, or a reminder at that time?
 * Also from the home screen's widget (VoiceReminderWidget), recording at
 * once. `list`: from the shopping list: what's said is things to buy;
 * elsewhere too, if it says so ("תוסיף לרשימה חלב").
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VoiceReminderSheet(list: Boolean = false, fromTasks: Boolean = false, onDone: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf(Stage.RECORDING) }
    var elapsed by remember { mutableFloatStateOf(0f) }
    var level by remember { mutableFloatStateOf(0f) }
    var stop by remember { mutableStateOf(false) }
    var gone by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    // Picked while listening ("משימה" / "תזכורת").
    var wanted by remember { mutableStateOf<Kind?>(null) }
    // The draft, as fixed by the user.
    var draft by remember { mutableStateOf<VoiceReminder.Draft?>(null) }
    var what by remember { mutableStateOf("") }
    var due by remember { mutableStateOf<Long?>(null) }
    var picking by remember { mutableStateOf(false) }
    // For the shopping list: one thing per line, as fixed by the user.
    var things by remember { mutableStateOf("") }
    var heardForList by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { gone = true; stop = true } }

    /** Saves it as a task or a reminder, says so with "לבטל", and closes. */
    fun save(kind: Kind, at: Long? = due) {
        val d = draft ?: return
        val now = System.currentTimeMillis()
        val saved = if (kind == Kind.TASK) d.copy(what = what.trim(), due = null, repeat = null)
        else d.copy(what = what.trim(), timed = true, due = d.repeat?.first(at ?: Repeat.defaultFrom(now), now) ?: at)
        val (where, task) = VoiceReminder.save(context, saved)
        nav.tell(
            if (kind == Kind.TASK) "נוספה משימה: ${saved.what}"
            else "נוצרה תזכורת: ${saved.what}" + (VoiceReminder.whenText(saved)?.let { " · $it" } ?: ""),
        ) {
            io.github.tpinchasi.perfectspouse.Chats.setTask(context, where, task, null)
            Jobs.changes.value++
        }
        onDone()
    }

    fun start() {
        stage = Stage.RECORDING
        stop = false
        elapsed = 0f
        wanted = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(context.cacheDir, "voice-reminder.pcm").apply { delete() }
                    try {
                        PcmFile(file).use { pcm ->
                            Mic.record(
                                pcm, VoiceReminder.MAX_SECONDS, onProgress = { s, l -> elapsed = s; level = l }, shouldStop = { stop },
                                source = MediaRecorder.AudioSource.VOICE_RECOGNITION,
                            )
                            if (gone) return@runCatching null
                            if (pcm.seconds < VoiceReminder.MIN_SECONDS) error("short")
                            stage = Stage.WRITING
                            val heard = VoiceReminder.transcribe(context, pcm)
                            if (heard.isBlank()) error("silent")
                            if (gone) return@runCatching null
                            stage = Stage.READING
                            if (list || VoiceReminder.forList(heard)) ForList(VoiceReminder.shoppingItems(context, heard), heard)
                            else VoiceReminder.understand(context, heard)
                        }
                    } finally {
                        file.delete()
                    }
                }
            }
            if (gone) return@launch
            result.onSuccess { r ->
                if (r is ForList) {
                    things = r.things.joinToString("\n")
                    heardForList = r.heard
                    stage = Stage.CONFIRM_LIST
                    return@onSuccess
                }
                val d = r as? VoiceReminder.Draft ?: return@onSuccess
                draft = d
                what = d.what
                due = d.due
                // A day and a time said (or "כל יום שלישי ב-…"): a reminder.
                val dated = d.due != null && (d.timed || d.repeat != null)
                stage = when {
                    fromTasks -> if (d.due == null) { save(Kind.TASK); return@onSuccess } else Stage.ASK_TASKS
                    wanted == Kind.TASK -> Stage.TASK
                    wanted == Kind.REMINDER -> if (dated) { save(Kind.REMINDER); return@onSuccess } else Stage.WHEN
                    dated -> { save(Kind.REMINDER); return@onSuccess }
                    else -> Stage.CHOOSE
                }
            }.onFailure {
                problem = when (it.message) {
                    "short", "silent" -> "לא שמענו מה אמרת. אפשר לנסות שוב, קרוב יותר לטלפון."
                    else -> "לא הצלחנו לרשום את מה שאמרת. אפשר לנסות שוב."
                }
                stage = Stage.FAILED
            }
        }
    }

    // Settings only once Android no longer asks: a dialog dismissed, or
    // refused once, is asked again (17.10.2026).
    var micForGood by remember { mutableStateOf(false) }
    var askedAt by remember { mutableStateOf(0L) }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) start() else { micForGood = refusedWithoutAsking(askedAt, listOf(ok)); stage = Stage.NO_MIC }
    }
    fun askMic() {
        askedAt = android.os.SystemClock.elapsedRealtime()
        mic.launch(Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
        else askMic()
    }

    // Only its own buttons close it while it records, writes down, reads or
    // shows what it understood: a tap beside it closed it, and the recording
    // was lost (15.10.2026).
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || stage in CLOSABLE })
    ModalBottomSheet(onDismissRequest = onDone, sheetState = sheet, containerColor = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (stage) {
                Stage.RECORDING -> {
                    Text(
                        when {
                            list -> "מה להוסיף לרשימה?"
                            fromTasks -> "מה להוסיף למשימות?"
                            else -> "מה ליצור?"
                        },
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    )
                    if (!list && !fromTasks) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        KindCard(Kind.TASK, Modifier.weight(1f), wanted == Kind.TASK) { wanted = Kind.TASK; stop = true }
                        KindCard(Kind.REMINDER, Modifier.weight(1f), wanted == Kind.REMINDER) { wanted = Kind.REMINDER; stop = true }
                    }
                    Listening(
                        when {
                            list -> "מקשיבים… למשל: ״חלב, לחם ושתי חבילות ביצים״."
                            fromTasks -> "מקשיבים… למשל: ״לקנות מתנה לדן״."
                            else -> "מקשיבים… אפשר גם פשוט לדבר. אם תגידו יום ושעה, נשמור כתזכורת."
                        },
                        level, elapsed,
                    ) { stop = true }
                    QuietButton("ביטול", onDone)
                }
                Stage.WRITING, Stage.READING -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            when {
                                stage == Stage.WRITING -> "כותבים את מה שאמרת…"
                                list -> "מפרידים לפריטים…"
                                else -> "מבינים מה לרשום…"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    QuietButton("ביטול", onDone)
                }
                // Said without a day and a time: which is it? (VoiceChoose)
                Stage.CHOOSE -> {
                    Heard(what) { what = it }
                    Text("איך לשמור את זה?", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        KindCard(Kind.TASK, Modifier.weight(1f)) { stage = Stage.TASK }
                        KindCard(Kind.REMINDER, Modifier.weight(1f)) { stage = Stage.WHEN }
                    }
                    QuietButton("ביטול", onDone)
                }
                // A task: once more before saving (VoiceTaskToast).
                Stage.TASK -> {
                    Text("משימה חדשה", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(what, { what = it }, Modifier.fillMaxWidth(), label = { Text("מה לעשות") })
                    PrimaryButton("שמירה", { save(Kind.TASK) }, enabled = what.isNotBlank())
                    QuietButton("ביטול", onDone)
                }
                // A reminder: when? (VoiceWhen)
                Stage.WHEN -> {
                    Text("תזכורת", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(what, { what = it }, Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.titleMedium)
                    Text("מתי להזכיר?", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val options = remember { whenOptions() }
                    options.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (title, at) ->
                                WhenCard(title, whenLabel(at, week = title == "בשבוע הבא"), due == at, Modifier.weight(1f)) { due = at }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    val custom = due?.takeIf { d -> options.none { it.second == d } }
                    WhenCard("יום ושעה אחרים", custom?.let { whenLabel(it, week = true) } ?: "לבחור", custom != null, Modifier.fillMaxWidth()) { picking = true }
                    PrimaryButton("שמירת תזכורת", { save(Kind.REMINDER) }, enabled = what.isNotBlank() && due != null)
                    QuietButton("חזרה", { stage = Stage.CHOOSE })
                }
                // From משימות, with a date said: a task anyway, or a reminder then?
                Stage.ASK_TASKS -> {
                    Heard(draft?.heard ?: what) { }
                    Text("שמענו יום ושעה. איך לשמור את זה?", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        KindCard(Kind.TASK, Modifier.weight(1f)) { save(Kind.TASK) }
                        KindCard(Kind.REMINDER, Modifier.weight(1f), sub = due?.let { whenLabel(it, week = true) }) { save(Kind.REMINDER) }
                    }
                    QuietButton("ביטול", onDone)
                }
                Stage.CONFIRM_LIST -> {
                    Text("להוסיף לרשימת הקניות", style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(things, { things = it }, Modifier.fillMaxWidth(), minLines = 3, label = { Text("פריט בכל שורה") })
                    SmallNote("שמענו: ״$heardForList״")
                    PrimaryButton("להוסיף לרשימה", {
                        val entries = things.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { Shopping.Entry(it) }
                        Shopping.add(context, entries, "")
                        Jobs.changes.value++
                        nav.tell(Dates.plural(entries.size, "נוסף לרשימה פריט אחד", "נוספו לרשימה 2 פריטים", "נוספו לרשימה {n} פריטים"))
                        // Said from elsewhere ("תוסיף לרשימה…"): show the list.
                        if (!list) { nav.home(Tab.TASKS); nav.shopping() }
                        onDone()
                    }, enabled = things.isNotBlank())
                    QuietButton("להקליט שוב", { start() })
                    QuietButton("ביטול", onDone)
                }
                Stage.FAILED -> {
                    Text(problem, style = MaterialTheme.typography.bodyLarge)
                    PrimaryButton("לנסות שוב", { start() })
                    QuietButton("סגירה", onDone)
                }
                Stage.NO_MIC -> {
                    Text(
                        "כדי לרשום בקול צריך גישה למיקרופון. ההקלטה נשארת בטלפון, ונמחקת כשמה שאמרת נרשם.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (micForGood) PrimaryButton("לפתוח את ההגדרות", { runCatching { context.startActivity(Health.appDetailsIntent(context)) } })
                    else PrimaryButton("לאפשר", ::askMic)
                    QuietButton("סגירה", onDone)
                }
            }
        }
    }
    if (picking) DueTimePicker(due, onDismiss = { picking = false }) { at -> due = at; picking = false }
}

/** "משימה" / "תזכורת", to pick. */
@Composable
private fun KindCard(kind: Kind, modifier: Modifier = Modifier, selected: Boolean = false, sub: String? = null, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.5.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.heightIn(min = 112.dp).clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(if (kind == Kind.TASK) Icons.Default.Checklist else Icons.Default.NotificationsNone, null, Modifier.size(20.dp))
            Text(if (kind == Kind.TASK) "משימה" else "תזכורת", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
            Text(
                sub ?: if (kind == Kind.TASK) "נכנסת לרשימת המשימות, בלי מועד." else "נזכיר לך ביום ובשעה שתבחר.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The mic while it listens: how loud, how long, and "סיימתי". */
@Composable
private fun Listening(text: String, level: Float, elapsed: Float, onStop: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size((34 + 10 * level).dp).background(MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.Mic, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimary) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodySmall)
            Text(
                "0:%02d מתוך 0:%02d".format(elapsed.toInt(), VoiceReminder.MAX_SECONDS),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onStop) { Text("סיימתי") }
    }
}

/** "שמענו": what was understood, big, to fix. */
@Composable
private fun Heard(what: String, onChange: (String) -> Unit) {
    Text("שמענו", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(what, onChange, Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.titleMedium)
}

@Composable
private fun WhenCard(title: String, sub: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The quick times: tonight (before 19:00), tomorrow morning and evening, next week. */
private fun whenOptions(now: java.time.ZonedDateTime = java.time.ZonedDateTime.now()): List<Pair<String, Long>> {
    fun at(d: java.time.ZonedDateTime, h: Int) = d.withHour(h).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli()
    val sunday = now.plusDays(((7 - now.dayOfWeek.value % 7) % 7).toLong().let { if (it == 0L) 7L else it })
    return listOfNotNull(
        if (now.hour < 19) "הערב" to at(now, 20) else null,
        "מחר בבוקר" to at(now.plusDays(1), 9),
        "מחר בערב" to at(now.plusDays(1), 20),
        "בשבוע הבא" to at(sunday, 9),
    )
}

/** "ראשון, 9:00"; with `week`, the date too: "ראשון 25.10, 9:00". */
private fun whenLabel(ms: Long, week: Boolean): String {
    val z = Dates.zoned(ms)
    val day = z.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.forLanguageTag("he")).removePrefix("יום ")
    return day + (if (week) " ${z.dayOfMonth}.${z.monthValue}" else "") + ", " + Dates.time(ms)
}

/** "חוזר": not, every day, week, month or year. `said`: what was said, if
 *  it was on given days ("כל יום ראשון ורביעי"), kept for "every week". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RepeatChips(repeat: Repeat?, said: Repeat?, onChange: (Repeat?) -> Unit) {
    val week = said?.takeIf { it.every == Repeat.Every.WEEK } ?: Repeat(Repeat.Every.WEEK)
    val options = listOf(null, Repeat(Repeat.Every.DAY), week, Repeat(Repeat.Every.MONTH), Repeat(Repeat.Every.YEAR))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            FilterChip(
                selected = repeat?.every == o?.every,
                onClick = { onChange(if (o?.every == Repeat.Every.WEEK && repeat?.every == Repeat.Every.WEEK) repeat else o) },
                label = { Text(o?.text ?: "לא") },
            )
        }
    }
}

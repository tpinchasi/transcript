package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Surface
import androidx.compose.material.icons.filled.Event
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
import io.github.tpinchasi.perfectspouse.FixedList
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Lists
import io.github.tpinchasi.perfectspouse.Repeat
import io.github.tpinchasi.perfectspouse.Shopping
import io.github.tpinchasi.perfectspouse.Mic
import io.github.tpinchasi.perfectspouse.PcmFile
import io.github.tpinchasi.perfectspouse.VoiceReminder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class Stage { RECORDING, WRITING, READING, WHEN, CONFIRM_LIST, FAILED, NO_MIC }

/** Nothing to lose: a tap beside the sheet may close it. */
private val CLOSABLE = setOf(Stage.FAILED, Stage.NO_MIC)

/** What was said for a list: the things, the words heard, and which of the
 *  user's own lists was named (null: the shopping list). */
private class ForList(val things: List<String>, val heard: String, val named: FixedList?)

/** Saved as a task (rung only with a time: said, or chosen) or an event
 *  (with a day: reminded of that day, and before it). */
private enum class Kind { TASK, EVENT }

/**
 * The voice button (the designer's, 17.10.2026). It records what the user
 * says, writes it down and reads it (VoiceReminder); then:
 *  - a task or an event: picked while listening ("מה ליצור?"), else the
 *    summary model's reading (VoiceReminder.prompt explains the two); not
 *    asked (20.10.2026: as little to do as possible), and changed from the
 *    item's sheet ("להפוך לאירוע", "להפוך למשימה"). A task is saved at
 *    once, rung at what was said or waiting in משימות; an event with its
 *    day, or "מתי?" first. Then "לבטל". Listening stops by itself once the
 *    user stops talking (EndOfSpeech), or with "סיימתי".
 * Also from the home screen's widget (VoiceReminderWidget), recording at
 * once. `list`: from the shopping list: what's said is things to buy;
 * elsewhere too, if it says so ("תוסיף לרשימה חלב"); to one of the user's
 * own lists if its name is said ("לרשימת השיפוץ…"), and another is a tap away.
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
    // The microphone on (a car's link takes a moment), and a Bluetooth one's name if it's that (Mic.record).
    var micOn by remember { mutableStateOf(false) }
    var via by remember { mutableStateOf<String?>(null) }
    // Picked while listening ("משימה" / "תזכורת").
    var wanted by remember { mutableStateOf<Kind?>(null) }
    // The draft, as fixed by the user.
    var draft by remember { mutableStateOf<VoiceReminder.Draft?>(null) }
    var what by remember { mutableStateOf("") }
    var due by remember { mutableStateOf<Long?>(null) }
    var picking by remember { mutableStateOf(false) }
    // For a list: one thing per line, as fixed by the user, and which list (null: the shopping list).
    var things by remember { mutableStateOf("") }
    var heardForList by remember { mutableStateOf("") }
    var ownLists by remember { mutableStateOf(emptyList<FixedList>()) }
    var toList by remember { mutableStateOf<FixedList?>(null) }
    DisposableEffect(Unit) { onDispose { gone = true; stop = true } }

    /** Saves it as a task or an event, says so with "לבטל", and closes. A
     *  task: `at`, when to remind of it (none: it waits in משימות); `said`,
     *  that's its own time, said (a heads-up rings before it). */
    fun save(kind: Kind, at: Long? = due, said: Boolean = false) {
        val d = draft ?: return
        val now = System.currentTimeMillis()
        val saved = if (kind == Kind.TASK) {
            if (at == null) d.copy(what = what.trim(), due = null, repeat = null, timed = false)
            else d.copy(what = what.trim(), timed = said, due = d.repeat?.first(at, now) ?: at)
        } else {
            d.copy(what = what.trim(), timed = said || at != d.due || d.timed, due = at, repeat = null)
        }
        // "ושתף עם הבית": saved without those words, and shared with that group (Sharing).
        val said = io.github.tpinchasi.perfectspouse.Sharing.said(saved.what, io.github.tpinchasi.perfectspouse.Sharing.groups(context))
            ?: io.github.tpinchasi.perfectspouse.Sharing.said(saved.heard, io.github.tpinchasi.perfectspouse.Sharing.groups(context))?.let { it.first to saved.what }
        val (where, task) = VoiceReminder.save(context, said?.let { saved.copy(what = it.second) } ?: saved, event = kind == Kind.EVENT)
        said?.let { (g, _) -> io.github.tpinchasi.perfectspouse.Sharing.share(context, g.id, io.github.tpinchasi.perfectspouse.Sharing.taskRef(where, task.id)) }
        nav.tellWithEdit(
            (if (kind == Kind.TASK) "התווספה משימה: " else "התווסף אירוע: ") + task.what + (said?.let { " · משותף עם ״${it.first.name}״" } ?: "") +
                // A task's reminder is at a time, whether said or picked; said as a reminder (UX review round 2, 24.10.2026).
                (VoiceReminder.whenText(if (kind == Kind.TASK) saved.copy(timed = true) else saved)?.let { if (kind == Kind.TASK) " · תזכורת $it" else " · $it" } ?: ""),
            // "לערוך": its sheet, as it's kept now.
            edit = {
                val now = io.github.tpinchasi.perfectspouse.Chats.load(context, where)?.tasks?.firstOrNull { it.id == task.id } ?: task
                nav.editing.value = io.github.tpinchasi.perfectspouse.People.Item(where, now)
            },
        ) {
            io.github.tpinchasi.perfectspouse.Chats.setTask(context, where, task, null)
            Jobs.changes.value++
        }
        onDone()
    }

    fun start() {
        stage = Stage.RECORDING
        stop = false
        micOn = false
        via = null
        elapsed = 0f
        wanted = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(context.cacheDir, "voice-reminder.pcm").apply { delete() }
                    try {
                        PcmFile(file).use { pcm ->
                            // Done talking: it stops by itself (or "סיימתי").
                            val end = io.github.tpinchasi.perfectspouse.EndOfSpeech()
                            var last = 0f
                            Mic.record(
                                context, pcm, VoiceReminder.MAX_SECONDS,
                                onProgress = { s, l ->
                                    elapsed = s; level = l
                                    if (end.heard(l, ((s - last) * 1000).toLong())) stop = true
                                    last = s
                                },
                                shouldStop = { stop },
                                source = MediaRecorder.AudioSource.VOICE_RECOGNITION,
                                // In the car, the car's microphone.
                                bluetooth = true,
                                onDevice = { via = it; micOn = true },
                            )
                            if (gone) return@runCatching null
                            if (pcm.seconds < VoiceReminder.MIN_SECONDS) error("short")
                            stage = Stage.WRITING
                            val transcribed = VoiceReminder.transcribe(context, pcm)
                            // Silence came back as "," and was saved as a task (21.10.2026): no letters, nothing heard.
                            if (transcribed.none { it.isLetterOrDigit() }) error("silent")
                            if (gone) return@runCatching null
                            stage = Stage.READING
                            val heard = VoiceReminder.repaired(context, transcribed)
                            if (gone) return@runCatching null
                            val lists = Lists.all(context)
                            if (list || VoiceReminder.forList(heard, lists)) {
                                val named = VoiceReminder.listNamed(heard, lists)
                                ForList(VoiceReminder.listItems(context, heard, named?.name), heard, named)
                            } else VoiceReminder.understand(context, heard)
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
                    toList = r.named
                    ownLists = Lists.all(context)
                    stage = Stage.CONFIRM_LIST
                    return@onSuccess
                }
                val d = r as? VoiceReminder.Draft ?: return@onSuccess
                draft = d
                what = d.what
                due = d.due
                // A task or an event: as picked while listening, else as the model read it — not
                // asked (20.10.2026: as little to do as possible); it's changed from its sheet
                // ("להפוך לאירוע", "להפוך למשימה"). A task is saved at once, rung at what was said
                // (a day alone: that morning) or waiting in משימות; an event needs a day.
                val kind = wanted ?: if (d.event == true) Kind.EVENT else Kind.TASK
                if (kind == Kind.TASK || d.due != null) { save(kind, d.due, said = d.timed); return@onSuccess }
                stage = Stage.WHEN
            }.onFailure {
                problem = when (it.message) {
                    "short", "silent" -> "לא הצלחנו להבין. שננסה שוב?"
                    "no speech model" -> "עדיין עובדים על התקנת רכיבי האפליקציה. כשנסיים אפשר יהיה להקליט."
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
                            fromTasks -> "איזו משימה ליצור?"
                            else -> "מה ליצור?"
                        },
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    )
                    if (!list && !fromTasks) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        KindCard(Kind.TASK, Modifier.weight(1f), wanted == Kind.TASK) { wanted = Kind.TASK; stop = true }
                        KindCard(Kind.EVENT, Modifier.weight(1f), wanted == Kind.EVENT) { wanted = Kind.EVENT; stop = true }
                    }
                    Listening(
                        if (!micOn) "רגע, מתחברים למיקרופון…"
                        else when {
                            list -> (via?.let { "מקשיבים דרך ״$it״…" } ?: "מקשיבים…") + " למשל: ״חלב, לחם ושתי חבילות ביצים״."
                            fromTasks -> (via?.let { "מקשיבים דרך ״$it״…" } ?: "מקשיבים…") + " למשל: ״לקנות מתנה לדן״."
                            // The designer's words (UX review, 21.10.2026).
                            else -> (via?.let { "מקשיבים דרך ״$it״. " } ?: "") + "כאן מקליטים את המשימה או האירוע ואנחנו ניצור אותם עבורך. " +
                                "אפשר גם לציין תאריך ושעה לתזכורת. לדוגמה: ״צור משימה - לקנות חלב, ותזכיר לי ביום חמישי בחמש״."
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
                                stage == Stage.WRITING -> "מתמללים את מה שאמרת…"
                                list -> "מפרידים לפריטים…"
                                else -> "עוד רגע הקסם קורה…"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    QuietButton("ביטול", onDone)
                }
                // An event: when? (VoiceWhen)
                Stage.WHEN -> {
                    Text("אירוע", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(what, { what = it }, Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.titleMedium)
                    Text("מתי?", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    WhenChoices(due, withNone = false, onPick = { due = it }) { picking = true }
                    PrimaryButton("שמירת אירוע", { save(Kind.EVENT, due, said = true) }, enabled = what.isNotBlank() && due != null)
                    QuietButton("ביטול", onDone)
                }
                Stage.CONFIRM_LIST -> {
                    val target = toList
                    Text(if (target == null) "להוסיף לרשימת הקניות" else "להוסיף ל״${target.name}״", style = MaterialTheme.typography.titleLarge)
                    // The user's own lists beside the shopping list: the one heard is picked, another a tap away.
                    if (ownLists.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(target == null, { toList = null }, { Text("רשימת הקניות") })
                        ownLists.forEach { l -> FilterChip(target?.id == l.id, { toList = l }, { Text(l.name) }) }
                    }
                    OutlinedTextField(things, { things = it }, Modifier.fillMaxWidth(), minLines = 3, label = { Text("פריט בכל שורה") })
                    SmallNote("שמענו: ״$heardForList״")
                    PrimaryButton("להוסיף לרשימה", {
                        val texts = things.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        if (target == null) Shopping.add(context, texts.map { Shopping.Entry(it) }, "")
                        else Lists.add(context, target.id, texts, added = System.currentTimeMillis())
                        Jobs.changes.value++
                        nav.tell(
                            if (target == null) Dates.plural(texts.size, "נוסף לרשימה פריט אחד", "נוספו לרשימה 2 פריטים", "נוספו לרשימה {n} פריטים")
                            else Dates.plural(texts.size, "נוסף ל״${target.name}״ פריט אחד", "נוספו ל״${target.name}״ 2 פריטים", "נוספו ל״${target.name}״ {n} פריטים"),
                        )
                        // Said from elsewhere ("תוסיף לרשימה…"), or to another list: show the list.
                        if (target != null) { nav.home(Tab.TASKS); nav.list(target.id) }
                        else if (!list) { nav.home(Tab.TASKS); nav.shopping() }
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
                        "כדי להקליט נצטרך גישה למיקרופון.",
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

/** The quick times (and "בלי": no reminder, for a task), and "יום ושעה אחרים". */
@Composable
private fun WhenChoices(due: Long?, withNone: Boolean, onPick: (Long?) -> Unit, onOther: () -> Unit) {
    val options = remember { whenOptions() }
    val cards: List<Pair<String, Long?>> = (if (withNone) listOf<Pair<String, Long?>>("בלי תזכורת" to null) else emptyList()) + options
    cards.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (title, at) ->
                WhenCard(title, at?.let { whenLabel(it, week = title == "בשבוע הבא") } ?: "תחכה במשימות", due == at, Modifier.weight(1f)) { onPick(at) }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    val custom = due?.takeIf { d -> options.none { it.second == d } }
    WhenCard("בחירת תאריך ושעה", custom?.let { whenLabel(it, week = true) } ?: "לבחור", custom != null, Modifier.fillMaxWidth(), onOther)
}

/** "משימה" / "אירוע", to pick. */
@Composable
private fun KindCard(kind: Kind, modifier: Modifier = Modifier, selected: Boolean = false, sub: String? = null, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.5.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.heightIn(min = 112.dp).clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(if (kind == Kind.TASK) Icons.Default.Checklist else Icons.Default.Event, null, Modifier.size(20.dp))
            Text(if (kind == Kind.TASK) "משימה" else "אירוע", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
            Text(
                sub ?: if (kind == Kind.TASK) "משהו לעשות. אם תגידו שעה, נזכיר בה ועוד קודם." else "משהו שקורה ביום ובשעה. נזכיר באותו יום ועוד קודם.",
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
    // The designer's words, and no "כל שנה" (UX review, 21.10.2026), unless it's what it is.
    // null is "חד פעמי": listOfNotNull had dropped it (21.10.2026).
    val options: List<Repeat?> = listOf(null, Repeat(Repeat.Every.DAY), week, Repeat(Repeat.Every.MONTH)) +
        listOfNotNull(Repeat(Repeat.Every.YEAR).takeIf { repeat?.every == Repeat.Every.YEAR })
    fun label(o: Repeat?) = when (o?.every) {
        null -> "חד פעמי"
        Repeat.Every.DAY -> "מדי יום"
        Repeat.Every.WEEK -> if (o.days.isEmpty()) "מדי שבוע" else o.text
        Repeat.Every.MONTH -> "מדי חודש"
        Repeat.Every.YEAR -> o.text
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            FilterChip(
                selected = repeat?.every == o?.every,
                onClick = { onChange(if (o?.every == Repeat.Every.WEEK && repeat?.every == Repeat.Every.WEEK) repeat else o) },
                label = { Text(label(o)) },
            )
        }
    }
}

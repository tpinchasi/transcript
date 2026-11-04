package io.github.tpinchasi.perfectspouse.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.tpinchasi.perfectspouse.ChatTask
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Reminders
import io.github.tpinchasi.perfectspouse.Summaries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Bumps whenever the app comes back to the screen or something was saved:
 *  screens reload what they show when it changes. */
@Composable
fun rememberRefresh(): Int {
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    val changes by Jobs.changes.collectAsState()
    return resumed * 100_000 + changes
}

/** `load` run off the main thread, again whenever `key` changes. */
@Composable
fun <T> loaded(key: Any?, initial: T, cache: String? = null, load: suspend () -> T): State<T> {
    // A tab opened again: what it showed last, at once, while it's read anew
    // (it was blank for seconds on every switch, 22.10.2026).
    @Suppress("UNCHECKED_CAST")
    val start = cache?.let { lastLoaded[it] as T? } ?: initial
    return produceState(start, key) {
        value = withContext(Dispatchers.IO) { load() }.also { v -> if (cache != null && v != null) lastLoaded[cache] = v }
    }
}

/** What each tab showed last (loaded's `cache`), by its name. */
private val lastLoaded = java.util.concurrent.ConcurrentHashMap<String, Any>()

/** Everything deleted: no tab shows what it had. */
fun forgetLoaded() = lastLoaded.clear()

/** A section's title: small and grey (the designer's, 17.10.2026), with an action beside it. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(vertical = 6.dp).semantics { heading() },
        )
        action?.invoke()
    }
}

/** A person's initials on a tonal circle (or a group icon). */
@Composable
fun Avatar(name: String, size: Int = 44, group: Boolean = false) {
    val colors = listOf(
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer,
        MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer,
        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer,
    )
    val (bg, fg) = colors[(name.hashCode() and 0x7FFFFFFF) % colors.size]
    // Decoration: the name is said next to it.
    Box(Modifier.size(size.dp).background(bg, CircleShape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        if (group) Icon(Icons.Default.Groups, null, tint = fg, modifier = Modifier.size((size * 0.55).dp))
        else Text(initials(name), color = fg, style = if (size >= 56) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall)
    }
}

private fun initials(name: String): String {
    val words = name.split(' ', '-').filter { w -> w.firstOrNull()?.isLetter() == true }
    return when {
        words.isEmpty() -> name.filter { it.isDigit() }.takeLast(2).ifEmpty { "?" }
        words.size == 1 -> words[0].take(1)
        else -> words[0].take(1) + words[1].take(1)
    }
}

/** A summary, as sections: "בקצרה" as a paragraph, then the main points. */
@Composable
fun SummaryText(text: String, compact: Boolean = false) {
    val p = remember(text) { Summaries.parse(text) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (p.short.isNotEmpty()) {
            if (!compact) Text("בקצרה", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(
                p.short, style = MaterialTheme.typography.bodyLarge,
                maxLines = if (compact) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
            )
        }
        if (!compact && p.points.isNotEmpty()) {
            Text("עיקרי הדברים", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 6.dp))
            p.points.forEach { point ->
                Row {
                    Text("•", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 8.dp))
                    Text(point, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/** "שלי" text for a reminder: the user's own without "who", others' with it. */
fun taskText(t: ChatTask, owner: String): String =
    if (t.who.isNotEmpty() && (!Reminders.isMine(t, owner) || Reminders.everyones(t))) "${t.who}: ${t.what}" else t.what

/** When a reminder is, as its row says: its day (and hour), "באיחור" first if it's late, and how it repeats. */
fun whenLine(t: ChatTask, now: Long): String? {
    val late = io.github.tpinchasi.perfectspouse.Reminders.late(t, now)
    val repeatText = when {
        t.event -> null
        t.repeat != null -> io.github.tpinchasi.perfectspouse.Repeat.decode(t.repeat)?.text
        t.repeatSuggested != null -> io.github.tpinchasi.perfectspouse.Repeat.decode(t.repeatSuggested)?.let { "חוזר " + it.text + "?" }
        else -> null
    }
    return when {
        t.at != null -> if (t.timed) Dates.dayAndTime(t.at) else Dates.day(t.at)
        // A day with no hour: the day alone ("היום", not "היום ב-9:00").
        t.due != null -> (if (late) "באיחור · " else "") + if (t.timed) Dates.dayAndTime(t.due) else Dates.day(t.due)
        else -> null
    }?.let { w -> repeatText?.let { "$w · $it" } ?: w } ?: repeatText
}

/**
 * A reminder: a 48dp checkbox, what to do, whose and from where, and when
 * (red, with the word, when it's late). The row opens the reminder's
 * actions; TalkBack gets them as custom actions too (so does swiping).
 */
@Composable
fun ReminderRow(
    item: People.Item,
    owner: String,
    onDone: (Boolean) -> Unit,
    onOpen: () -> Unit,
    showPerson: Boolean = true,
    highlight: Boolean = false,
) {
    val t = item.task
    val now = System.currentTimeMillis()
    val late = io.github.tpinchasi.perfectspouse.Reminders.late(t, now)
    val whenText = whenLine(t, now)
    val origin = if (showPerson) Reminders.origin(item.person, t, item.via) else null
    val parts = item.parts.filter { !it.done || t.done }
    val label = listOfNotNull(
        taskText(t, owner), parts.joinToString(", ") { it.what }.ifEmpty { null }, origin, whenText,
        when {
            t.cancelled -> "לא מתקיים"
            t.event -> null
            t.done -> "בוצע"
            else -> "לא בוצע"
        },
    ).joinToString(". ")
    Surface(
        color = if (highlight) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClickLabel = "עוד פעולות", onClick = onOpen)
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                    customActions = listOfNotNull(
                        if (t.event) null else CustomAccessibilityAction(if (t.done) "סימון כלא בוצע" else "סימון כבוצע") { onDone(!t.done); true },
                        CustomAccessibilityAction("עוד פעולות") { onOpen(); true },
                    )
                }
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (t.event) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.CalendarMonth, null, tint = MaterialTheme.colorScheme.tertiary)
                }
            } else {
                // TalkBack: the row says whether it's done, and has the action.
                Checkbox(t.done, onCheckedChange = { onDone(it) }, modifier = Modifier.clearAndSetSemantics {})
            }
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    taskText(t, owner), style = MaterialTheme.typography.bodyLarge,
                    textDecoration = if (t.done) TextDecoration.LineThrough else null,
                    color = if (t.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                // What's for the event ("להביא בגדי ים…"): part of it, not a reminder of its own.
                parts.forEach { p ->
                    Text(
                        "• " + p.what, style = MaterialTheme.typography.bodyMedium,
                        textDecoration = if (p.done) TextDecoration.LineThrough else null,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Cancelled by a later message or call: struck through, and said so.
                val meta = listOfNotNull(if (t.cancelled) "לא מתקיים" else null, origin, whenText).joinToString("  ·  ")
                if (meta.isNotEmpty()) {
                    Text(
                        meta, style = MaterialTheme.typography.bodySmall,
                        color = when {
                            late || t.cancelled -> MaterialTheme.colorScheme.error
                            t.event -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (late) FontWeight.Medium else null,
                    )
                }
            }
        }
    }
}

/** A call or a WhatsApp summary in a feed: who, when, its first lines. */
@Composable
fun FeedCard(entry: People.Entry, showPerson: Boolean, preparing: Boolean, onOpen: () -> Unit) {
    // White with a hairline, its source and when in small grey (the designer's "מה היה").
    Card(
        onClick = onOpen,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showPerson) {
                    Avatar(entry.person, 36)
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    if (showPerson) Text(entry.person, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val call = entry is People.Entry.Call
                        val sms = (entry as? People.Entry.Messages)?.sms == true
                        val email = (entry as? People.Entry.Messages)?.email == true
                        Icon(
                            when { call -> Icons.Default.Call; sms -> Icons.Default.Sms; email -> Icons.Default.Email; else -> Icons.AutoMirrored.Filled.Chat },
                            when { call -> "שיחה"; sms -> "SMS"; email -> "מייל"; else -> "וואטסאפ" },
                            Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when (entry) {
                                is People.Entry.Call -> "שיחה · ${Dates.ago(entry.time)} · ${Dates.length(entry.recording.durationMs / 1000.0)}"
                                is People.Entry.Messages -> (if (entry.sms) "SMS · " else if (entry.email) "מייל · " else "וואטסאפ · ") + "${Dates.ago(entry.time)} · " +
                                    Dates.plural(entry.summary.messages, "הודעה אחת", "2 הודעות", "{n} הודעות")
                            },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            when (entry) {
                is People.Entry.Call -> callState(entry.transcript, entry.error, entry.summaryFailed, busy = false, preparing).let { s ->
                    if (s == CallState.SUMMARIZED) SummaryText(entry.transcript!!.summary!!.text, compact = true)
                    else Pending(s.text, error = s.error)
                }
                is People.Entry.Messages -> SummaryText(entry.summary.text, compact = true)
            }
            val n = when (entry) {
                is People.Entry.Call -> entry.newTasks
                is People.Entry.Messages -> entry.newTasks
            }
            if (n > 0) Text(
                Dates.plural(n, "משימה או תזכורת חדשה", "2 משימות ותזכורות חדשות", "{n} משימות ותזכורות חדשות"),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** Where a call stands: the same words everywhere it's shown. */
enum class CallState(val text: String, val error: Boolean = false) {
    SUMMARIZED(""),
    WORKING("מסכמים את השיחה…"),
    WAITING_FOR_SETUP("השיחה נשמרה. נסכם אותה כשההכנה תסתיים."),
    SOON("מסכמים בקרוב…"),
    SUMMARY_FAILED("לא הצלחנו לסכם את השיחה הזו.", error = true),
    RECORDING_FAILED("לא הצלחנו לקרוא את ההקלטה הזו.", error = true),
}

fun callState(t: io.github.tpinchasi.perfectspouse.Transcript?, error: String?, summaryFailed: Boolean, busy: Boolean, preparing: Boolean): CallState = when {
    busy -> CallState.WORKING
    t?.summary != null -> CallState.SUMMARIZED
    t != null && summaryFailed -> CallState.SUMMARY_FAILED
    t != null && preparing -> CallState.WAITING_FOR_SETUP
    t == null && error != null -> CallState.RECORDING_FAILED
    else -> CallState.SOON
}

/** Ticks a reminder off (or back on), with "לבטל". */
fun markDone(context: Context, nav: Nav, person: String, task: ChatTask, on: Boolean) {
    val chats = io.github.tpinchasi.perfectspouse.Chats
    chats.setTask(context, person, task, on)
    Jobs.changes.value++
    if (on && task.repeat != null && !task.event) {
        val next = chats.load(context, person)?.tasks?.firstOrNull { it.id == task.id }?.due
        nav.tell("בוצע" + (next?.let { " · הפעם הבאה: " + Dates.dayAndTime(it) } ?: "")) {
            chats.restoreTask(context, person, task)
            Jobs.changes.value++
        }
    } else if (on) nav.tell("התזכורת סומנה כבוצעה") {
        chats.setTask(context, person, task, false)
        Jobs.changes.value++
    }
}

@Composable
fun Pending(text: String, error: Boolean = false) {
    Text(
        text, style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Something isn't working: one line, "לתקן", and (unless the app can't
 *  work without it) "לא עכשיו", which puts it off for a while (Health.postpone). */
@Composable
fun HealthBanner(item: Health.Item, onFix: () -> Unit, onLater: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.ErrorOutline, null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(10.dp))
            Text(Health.problem(LocalContext.current, item), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            if (!Health.essential(item)) TextButton(onClick = onLater) { Text("לא עכשיו", color = MaterialTheme.colorScheme.onErrorContainer) }
            TextButton(onClick = onFix) { Text("לתקן") }
        }
    }
}

/** The models are still downloading: how far, and what works meanwhile. */
@Composable
fun PreparingCard(status: Models.Status, onMobileData: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val pct = (status.fraction * 100).toInt()
            Text("מכינים את האפליקציה · $pct%", style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(progress = { status.fraction }, Modifier.fillMaxWidth())
            Text(
                when {
                    status.missingBytes > 0 -> "אין מספיק מקום בטלפון: צריך לפנות עוד ${gb(status.missingBytes)} ג׳יגה."
                    status.waitingForWifi -> "ממתינים ל-Wi-Fi. ההורדה תמשיך לבד כשיהיה חיבור."
                    status.waitingForNetwork -> "ממתינים לחיבור לאינטרנט."
                    else -> "בינתיים השיחות וההודעות כבר נשמרות. הסיכומים והתזכורות יגיעו ברגע שנסיים."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (status.waitingForWifi) TextButton(onClick = onMobileData) { Text("להוריד עכשיו בחבילת הגלישה") }
        }
    }
}

/** Gigabytes as the phone's storage settings count them (10^9 bytes). */
fun gb(bytes: Long): String = "%.1f".format(bytes / 1e9)

/** What the app is busy with, in people's terms. */
@Composable
fun WorkCard(job: Jobs.Running, more: Int, onOpen: () -> Unit) {
    if (job.recordingId == Jobs.LIVE_CALL) return  // nothing to show during a call
    Card(
        onClick = onOpen,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(Jobs.title(job) + "…", style = MaterialTheme.typography.bodyMedium)
            if (job.fraction > 0f) LinearProgressIndicator(progress = { job.fraction }, Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                (if (more > 0) "ואחר כך עוד $more · " else "") + "לפרטים ולעצירה",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, action: Pair<String, () -> Unit>? = null) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(88.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        action?.let { (label, onClick) -> Button(onClick = onClick) { Text(label) } }
    }
}

/** "דובר 1" for a speaker the app couldn't name. */
fun speakerName(name: String, i: Int): String = if (name == "Speaker ${i + 1}") "דובר ${i + 1}" else name

/** Re-runs `block` every `ms` while on screen (download progress). */
@Composable
fun Ticker(ms: Long, block: suspend () -> Unit) {
    LaunchedEffect(Unit) {
        while (true) {
            block()
            kotlinx.coroutines.delay(ms)
        }
    }
}

/** What's in an onboarding or fix-it screen's header: an icon on a circle. */
@Composable
fun BigIcon(icon: ImageVector, tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onPrimaryContainer) {
    Box(Modifier.size(72.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(36.dp), tint = tint)
    }
}

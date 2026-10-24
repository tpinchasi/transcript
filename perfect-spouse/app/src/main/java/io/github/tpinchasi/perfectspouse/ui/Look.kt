package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tpinchasi.perfectspouse.ChatTask
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Reminders
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/*
 * The designer's building blocks (the "EasyLife UX and onboarding" canvas,
 * 17.10.2026): one colour, only for actions; section titles small and grey;
 * one line per item with its time on the side; where it came from as a small
 * icon; an event's date as a block; something missing as one quiet line.
 */

/** A section's title: small and grey, not big and red. */
@Composable
fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() },
    )
}

/** A day's title in a list by day: "היום", "מחר", "השבוע". */
@Composable
fun DayTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
        modifier = modifier.padding(top = 18.dp).semantics { heading() },
    )
}

@Composable
fun Hairline(modifier: Modifier = Modifier) = HorizontalDivider(modifier, color = MaterialTheme.colorScheme.outlineVariant)

/** White, with a hairline border: an example, a fixed list, a summary. */
@Composable
fun WhiteCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) { Column(Modifier.padding(14.dp), content = content) }
}

/** The one filled button on a screen. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold)) }
}

/** The way out next to it ("לא עכשיו", "ביטול"): grey, not the action colour. */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A bordered button that isn't the main one ("מחיקה"). */
@Composable
fun OutlineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick, shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(text, style = MaterialTheme.typography.bodyMedium) }
}

/** Something missing, as a question with its action: "שנתחיל לסכם שיחות? לאפשר". */
@Composable
fun QuietLine(text: String, action: String, onClick: () -> Unit, modifier: Modifier = Modifier, second: Pair<String, () -> Unit>? = null) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 36.dp).clickable(onClickLabel = action, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(action, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary)
        // A quieter second way out ("להתעלם").
        second?.let { (label, on) ->
            Spacer(Modifier.width(14.dp))
            Text(
                label, Modifier.clickable(onClickLabel = label, onClick = on).padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A rounded, bordered pill: "מי ומה", "+ להוסיף". */
@Composable
fun Pill(text: String, onClick: () -> Unit, icon: ImageVector? = null) {
    Surface(
        shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.heightIn(min = 36.dp).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            icon?.let {
                Icon(it, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.width(6.dp))
            }
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** A tab's header: the date and a greeting (or the tab's name), the gear, and whatever goes beside it;
 *  while the app is at work, the way to what it's doing; with `search`, the way to find a task or an event. */
@Composable
fun TabHeader(title: String, onSettings: (() -> Unit)?, date: Boolean = false, search: Boolean = false, extra: (@Composable () -> Unit)? = null) {
    val nav = LocalNav.current
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            if (date) Text(
                LocalDate.now().let { d -> "יום " + d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.forLanguageTag("he")).removePrefix("יום ") + ", " + d.dayOfMonth + " ב" + d.month.getDisplayName(TextStyle.FULL, Locale.forLanguageTag("he")) },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.semantics { heading() })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            extra?.invoke()
            WorkButton()
            if (search) IconButton(onClick = { nav.search() }, Modifier.spot("header:search")) {
                Icon(Icons.Default.Search, "חיפוש", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // The help: "איך…?", every setting explained, the tours.
            if (onSettings != null) IconButton(onClick = { nav.help() }) {
                // Not the auto-mirrored one: in Hebrew it showed a reversed question mark (19.10.2026).
                @Suppress("DEPRECATION")
                Icon(Icons.Outlined.HelpOutline, "עזרה", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            onSettings?.let { IconButton(onClick = it) { Icon(Icons.Outlined.Settings, "הגדרות", tint = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
    }
}

/**
 * While the app's ongoing notification is up (TranscribeService at work, a
 * call going on too): "מה קורה עכשיו", from every tab. בקרוב's line about it
 * was the only way there from the app, and not during a call.
 */
@Composable
private fun WorkButton() {
    val nav = LocalNav.current
    val running by Jobs.running.collectAsState()
    val queue by Jobs.queue.collectAsState()
    val chats by Jobs.chats.collectAsState()
    if (running == null && queue.isEmpty() && chats.isEmpty()) return
    IconButton(onClick = { nav.work() }) { Icon(Icons.Default.Sync, "מה קורה עכשיו", tint = MaterialTheme.colorScheme.primary) }
}

/** An event's day: the weekday's letter over the day of the month. */
@Composable
fun DateBlock(ms: Long, modifier: Modifier = Modifier) {
    val d = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    // Beyond the coming week, the month too: "12.11".
    val far = d.isAfter(LocalDate.now().plusDays(6))
    Column(modifier.width(44.dp)) {
        Text(weekdayLetter(d), style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Normal), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            if (far) "${d.dayOfMonth}.${d.monthValue}" else d.dayOfMonth.toString(),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = if (far) 14.sp else 16.sp),
        )
    }
}

/** "א׳" … "ו׳", "שבת". */
fun weekdayLetter(d: LocalDate): String = when (d.dayOfWeek.value % 7) {
    0 -> "א׳"; 1 -> "ב׳"; 2 -> "ג׳"; 3 -> "ד׳"; 4 -> "ה׳"; 5 -> "ו׳"; else -> "שבת"
}

/** Where a reminder came from, as a small icon. */
enum class Source(val icon: ImageVector, val label: String) {
    WHATSAPP(Icons.AutoMirrored.Filled.Chat, "וואטסאפ"),
    CALL(Icons.Default.Call, "שיחה"),
    SMS(Icons.Default.Sms, "SMS"),
    EMAIL(Icons.Default.Email, "מייל"),
    VOICE(Icons.Default.Mic, "הוספת בקול"),
}

fun sourceOf(item: People.Item): Source? = sourceOf(item.person, item.task, item.via)

fun sourceOf(person: String, t: ChatTask, via: String): Source? = when {
    person == Reminders.SELF || t.source == Reminders.MANUAL -> Source.VOICE
    t.source.startsWith("call:") -> Source.CALL
    via == "במייל" -> Source.EMAIL
    via == "ב-SMS" -> Source.SMS
    via == "בוואטסאפ" -> Source.WHATSAPP
    else -> null
}

@Composable
fun SourceIcon(source: Source?, modifier: Modifier = Modifier) {
    source ?: return
    Icon(source.icon, source.label, modifier.size(15.dp), tint = MaterialTheme.colorScheme.outline)
}

/** A row's tick box: square, 18dp, grey; filled when done. */
@Composable
fun TickBox(done: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(5.dp)
    Box(
        modifier.size(20.dp).then(
            if (done) Modifier.background(MaterialTheme.colorScheme.primary, shape)
            else Modifier.border(1.8.dp, MaterialTheme.colorScheme.outline, shape),
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (done) Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary)
    }
}

/** A sheet's grey "you can do this later" box, with the settings icon. */
@Composable
fun LaterNote(text: String) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Default.Settings, null, Modifier.size(16.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

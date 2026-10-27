package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.CutCalls
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.Transcript

/** A cut call's page: how much of it was transcribed, and "לתמלל את כולה". */
@Composable
fun CutCallNote(t: Transcript, busy: Boolean, onWhole: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        SmallNote("תמללנו וסיכמנו רק את ${firstPart(t.duration)} של השיחה, מתוך ${span(t.wholeDuration ?: t.duration)}.")
        if (!busy) TextButton(onClick = onWhole) { Text("לתמלל את כל השיחה") }
    }
}

/**
 * The rest of `calls` (one, from its page; or those of the last 48 hours,
 * from אירועים, to pick from): how long it takes, if it's 2 minutes or
 * more; over 10, a word that the phone will work hard. "לתמלל" or "לא
 * עכשיו" (UX review, 21.10.2026: "בזמן טעינה", "לא צריך" and "ביטול" went).
 */
@Composable
fun WholeCallsDialog(calls: List<CutCalls.Call>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    var chosen by remember(calls) { mutableStateOf(calls.map { it.recording.id }.toSet()) }
    val picked = calls.filter { it.recording.id in chosen }
    val estimate = CutCalls.estimateMs(picked)
    // Said only from 2 minutes; the phone's heat and battery only past 10.
    val takes = if (estimate >= 2 * 60_000) " זה ייקח כ-" + Dates.length(estimate / 1000.0) + "." else ""
    val long = estimate > 10 * 60_000
    @Composable
    fun about(c: CutCalls.Call) {
        val ms = c.recording.time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        Text(Dates.bidi(c.person), style = MaterialTheme.typography.bodyLarge)
        SmallNote(Dates.dayAndTime(ms) + " · " + span(c.transcript.wholeDuration ?: 0.0) + ", תומללו " + span(c.transcript.duration))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (calls.size == 1) "לתמלל את כל השיחה?" else "לתמלל את השיחות במלואן?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (calls.size > 1) calls.forEach { c ->
                    val on = c.recording.id in chosen
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(on, role = Role.Checkbox) { chosen = if (it) chosen + c.recording.id else chosen - c.recording.id },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = on, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Column { about(c) }
                    }
                } else calls.firstOrNull()?.let { about(it) }
                if (picked.isNotEmpty()) Text(
                    (if (picked.size > 1) "נתמלל את השיחות כולן ונסכם מחדש." else "נתמלל את השיחה כולה ונסכם מחדש.") + takes +
                        if (long) "\n\nזו שיחה ארוכה, והמכשיר עלול להתחמם ולצרוך סוללה." else "",
                    Modifier.padding(top = 12.dp),
                )
            }
        },
        confirmButton = {
            if (picked.isNotEmpty()) TextButton(onClick = {
                CutCalls.now(context, picked)
                onDismiss()
                // The designer's words, with the icon (UX review round 3, 27.10.2026: SB25).
                nav.tellWithWorkIcon("מתמללים את השיחה. אפשר לעקוב אחר ההתקדמות בלחיצה על {icon}")
            }) { Text("לתמלל") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("לא עכשיו") } },
    )
}

/** Settings' "כמה מכל שיחה לתמלל": 5–30 minutes, or the whole call. */
@Composable
fun CallMinutesDialog(selected: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) =
    ChoiceDialog("כמה מכל שיחה לתמלל?", Settings.CALL_MINUTES.map { it to callMinutesLabel(it) }, selected, onDismiss, onPick = onPick)

/** One of `options` (value to label), as radio rows; picked, then "אישור" (the designer's, UX review round 3, 27.10.2026: L12, L15, L16). */
@Composable
fun ChoiceDialog(title: String, options: List<Pair<Int, String>>, selected: Int, onDismiss: () -> Unit, subtitle: String? = null, onPick: (Int) -> Unit) {
    var picked by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(selected) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(title)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
            }
        },
        text = {
            Column {
                options.forEach { (m, label) ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(m == picked, role = Role.RadioButton) { picked = m },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = m == picked, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(picked) }) { Text("אישור") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

/** A length to the nearest minute ("3 דק׳"): a cut at a pause just before
 *  5:00 is 5 minutes, not 4. */
private fun rounded(sec: Double): String = Dates.length(Math.round(sec / 60.0).coerceAtLeast(1) * 60.0)

/** A length: in seconds under 2 minutes ("42 שניות": a call read only in part), else to the nearest minute. */
private fun span(sec: Double): String =
    if (sec < 120) Math.round(sec).toInt().let { s -> Dates.plural(s, "שנייה אחת", "2 שניות", "{n} שניות") } else rounded(sec)

/** "8 השניות הראשונות" under a minute; else as firstMinutes. */
private fun firstPart(sec: Double): String =
    Math.round(sec).toInt().let { s -> if (s >= 60) firstMinutes(sec) else if (s == 1) "השנייה הראשונה" else "$s השניות הראשונות" }

/** "הדקה הראשונה", "5 הדקות הראשונות" (to the nearest minute). */
private fun firstMinutes(sec: Double): String = callMinutesLabel(Math.round(sec / 60.0).coerceAtLeast(1).toInt())

/** "5 הדקות הראשונות", "כל השיחה". */
fun callMinutesLabel(m: Int): String = when (m) {
    0 -> "כל השיחה"
    1 -> "הדקה הראשונה"
    else -> "$m הדקות הראשונות"
}

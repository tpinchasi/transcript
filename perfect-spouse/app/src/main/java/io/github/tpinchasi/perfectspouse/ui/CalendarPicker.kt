package io.github.tpinchasi.perfectspouse.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.CalendarSync

/**
 * Which calendar events go into: every one on the phone the user can add to,
 * under its account (a work account's apart from the personal one; a family
 * calendar shared with them among its owner's), the phone's own marked as
 * not synced.
 */
@Composable
fun CalendarPicker(selected: Long?, onDismiss: () -> Unit, onPick: (CalendarSync.Cal) -> Unit) {
    val context = LocalContext.current
    val all = remember { CalendarSync.calendars(context) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("לאיזה יומן?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (all.isEmpty()) Text("לא מצאנו בטלפון יומן שאפשר להוסיף אליו. אפשר להוסיף חשבון Google בהגדרות הטלפון.")
                all.groupBy { if (it.local) "" else it.account }.forEach { (account, cals) ->
                    Text(
                        account.ifEmpty { "בטלפון בלבד (לא מסונכרן)" },
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                    cals.forEach { c ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(c.id == selected, role = Role.RadioButton) { onPick(c) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = c.id == selected, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.size(12.dp).background(Color(c.color or 0xFF000000.toInt()), CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text(shownName(c), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

/** Asks Android for the calendar, if it isn't allowed yet; then `onResult(allowed)`. */
@Composable
fun rememberCalendarAccess(onResult: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onResult(CalendarSync.allowed(context)) }
    return { if (CalendarSync.allowed(context)) onResult(true) else launcher.launch(CalendarSync.PERMISSIONS) }
}

/** A calendar's name; an account's main one, which Google names by the address, "היומן הראשי". */
private fun shownName(c: CalendarSync.Cal): String =
    if (c.name.isEmpty() || c.name == c.account) "היומן הראשי" else c.name

/** "״משפחה״ · tomer@gmail.com", "״היומן הראשי״ · tomer@work.com". */
fun calendarName(c: CalendarSync.Cal): String =
    "״${shownName(c)}״" + if (c.local) " · בטלפון בלבד" else if (c.account.isNotEmpty()) " · ${c.account}" else ""

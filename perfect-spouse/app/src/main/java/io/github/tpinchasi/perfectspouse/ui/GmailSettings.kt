package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Gmail
import io.github.tpinchasi.perfectspouse.GoogleAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → SMS ומיילים: "מיילים מלאים מ-Gmail", off by default (Gmail).
 * Off, it says what reading from notifications leaves out (a tester on
 * 0.9.35 found emails "do nothing": only what Gmail notifies of is read).
 * On: Google's screen for reading Gmail, then the account it reads; "לנתק"
 * takes the permission back.
 */
@Composable
fun GmailSection() {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val refresh = rememberRefresh()
    val account = remember(refresh) { Gmail.account(context) }
    val problem = remember(refresh) { Gmail.problem(context) }
    var busy by remember { mutableStateOf(false) }
    var confirmOff by remember { mutableStateOf(false) }
    // Play services may hand back a token Google no longer takes (the access
    // was removed in the Google account): forgotten, and Google asked once more.
    var retried by remember { mutableStateOf(false) }
    val again = remember { mutableStateOf<(() -> Unit)?>(null) }
    val auth = rememberGoogleAuth(listOf(Gmail.SCOPE), onFail = { nav.tell(it); busy = false }, what = "לקרוא מיילים מ-Gmail", permission = "Gmail", consent = true) { token ->
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Gmail.connect(context, token) } }
            if (r.exceptionOrNull() is Gmail.Expired && !retried) {
                retried = true
                GoogleAccess.forget(context, token)
                again.value?.invoke()
                return@launch
            }
            retried = false
            busy = false
            if (r.isSuccess) nav.tell("Gmail מחובר: מעכשיו נקרא כל מייל, עם הקבצים שמצורפים אליו")
            else nav.tell("לא הצלחנו להתחבר ל-Gmail. " + Gmail.reason(r.exceptionOrNull()!!))
        }
    }
    again.value = auth
    ListItem(
        headlineContent = { Text("מיילים מלאים מ-Gmail") },
        supportingContent = {
            Text(
                when {
                    account == null ->
                        "בלי זה נקראים רק מיילים ש-Gmail מציג עליהם התראה (בדרך כלל רק ״ראשי״): השולח, הנושא והשורות הראשונות. " +
                            "עם החיבור — כל המייל והקבצים שמצורפים אליו, גם מיילים בלי התראה (כמו חשבונות ותורים ב״עדכונים״). " +
                            "רק קריאה: לא שולחים, לא משנים ולא מוחקים כלום. הכול נקרא בטלפון ולא נשלח אלינו."
                    problem != null -> "מחובר · ${Dates.bidi(account)}\n$problem"
                    else -> "מחובר · ${Dates.bidi(account)}\nכל מייל חדש בתיבת הדואר נקרא, עם הקבצים שמצורפים אליו. בלי קידומי מכירות ורשתות חברתיות."
                },
                color = if (problem != null && account != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            Switch(account != null || busy, enabled = !busy, onCheckedChange = { on ->
                if (on) {
                    busy = true
                    auth()
                } else confirmOff = true
            })
        },
    )
    if (account != null && problem != null) TextButton(onClick = { busy = true; auth() }) { Text("לאשר שוב את Google") }
    if (confirmOff) AlertDialog(
        onDismissRequest = { confirmOff = false },
        title = { Text("לנתק את Gmail?") },
        text = { Text("נבטל את ההרשאה ב-Google. מיילים ייקראו שוב רק מההתראות של Gmail. מה שכבר נקרא נשאר.") },
        confirmButton = {
            TextButton(onClick = {
                confirmOff = false
                scope.launch {
                    Gmail.disconnect(context)
                    io.github.tpinchasi.perfectspouse.Jobs.changes.value++
                    nav.tell("Gmail נותק")
                }
            }) { Text("לנתק") }
        },
        dismissButton = { TextButton(onClick = { confirmOff = false }) { Text("ביטול") } },
    )
}

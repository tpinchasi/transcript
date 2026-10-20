package io.github.tpinchasi.perfectspouse.ui

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.WhatsAppLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How long WhatsApp takes a pairing code (whatsmeow: about 160 seconds). */
private const val CODE_MS = 150_000L

/**
 * Linking WhatsApp as a linked device (WhatsAppLink): what it gives and what
 * it means, the user's number, then the code to type in WhatsApp, with the
 * way there in WhatsApp's own words (WhatsApp may also show a notification
 * that leads there); done once it's typed. `chooseFirst` (first-run setup): asks first whether to read WhatsApp
 * from its notifications or directly; from "לתקן" and Settings, directly was
 * chosen already.
 */
@Composable
fun LinkWhatsAppStep(onDone: () -> Unit, onSkip: () -> Unit, skipLabel: String, chooseFirst: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var phone by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf<String?>(null) }
    var codeAt by rememberSaveable { mutableLongStateOf(0L) }
    /** The number the code is for (it works only in that number's WhatsApp). */
    var codeFor by rememberSaveable { mutableStateOf("") }
    var asking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var noWhatsApp by remember { mutableStateOf(false) }
    val linkedNow by WhatsAppLink.linkedNow.collectAsState()
    val pairError by WhatsAppLink.pairError.collectAsState()
    val problem = remember { WhatsAppLink.problem(context) }
    val linked = linkedNow || (WhatsAppLink.linked(context) && problem == null)

    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { WhatsAppLink.prepare(context) } }
    LaunchedEffect(linkedNow) {
        if (linkedNow && code != null) {
            delay(2500)
            onDone()
        }
    }
    if (code != null && !linked) Ticker(1000) { now = System.currentTimeMillis() }

    fun ask() {
        if (WhatsAppLink.international(phone) == null) {
            error = "צריך את המספר המלא, למשל 050-1234567"
            return
        }
        asking = true
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { WhatsAppLink.pairCode(context, phone) } }
            asking = false
            result.onSuccess {
                code = it
                codeFor = WhatsAppLink.international(phone).orEmpty()
                codeAt = System.currentTimeMillis()
                now = codeAt
            }.onFailure {
                Log.w("LinkWhatsApp", "no pairing code", it)
                error = "לא הצלחנו לקבל קוד מוואטסאפ. כדאי לבדוק שיש אינטרנט ולנסות שוב."
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        BigIcon(Icons.Default.Link)
        when {
            linked -> {
                Text("וואטסאפ מחובר", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "מעכשיו נשמרות כל ההודעות מהאנשים שבחרת, גם מה שענית. כשמוסיפים מישהו, אפשר לבקש מוואטסאפ " +
                        "גם את ההודעות הקודמות שלו.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.tertiary)
                    Spacer(Modifier.width(8.dp))
                    Text("מחובר", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary)
                }
                if (code == null) Button(onClick = onDone, Modifier.fillMaxWidth()) { Text("סגירה") }
            }
            code != null -> {
                val left = (CODE_MS - (now - codeAt)) / 1000
                val failed = left <= 0 || pairError != null
                Text("להקליד את הקוד בוואטסאפ", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "הקוד מחבר את הוואטסאפ של ${Dates.bidi(WhatsAppLink.display(codeFor))}, ומקלידים אותו בוואטסאפ בטלפון הזה. " +
                        "אם זה לא המספר שלך בוואטסאפ — ״לשנות את המספר״ למטה.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        code!!, Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.displaySmall.copy(fontFamily = FontFamily.Monospace, letterSpacing = 4.sp),
                        color = if (failed) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                    )
                }
                if (failed) {
                    Text(
                        when {
                            pairError == WhatsAppLink.DROPPED -> "וואטסאפ סגר את החיבור לפני שהקוד הוקלד."
                            pairError != null -> "החיבור לא הצליח ($pairError)."
                            else -> "הקוד כבר לא בתוקף."
                        },
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = ::ask, enabled = !asking, modifier = Modifier.fillMaxWidth()) { Text(if (asking) "מבקשים קוד…" else "קוד חדש") }
                } else {
                    Button(onClick = {
                        clipboard.setText(AnnotatedString(code!!.replace("-", "")))
                        noWhatsApp = !openWhatsApp(context)
                    }, Modifier.fillMaxWidth()) { Text("להעתיק את הקוד ולפתוח את וואטסאפ") }
                    if (noWhatsApp) Text(
                        "לא מצאנו את וואטסאפ בטלפון הזה. הקוד הועתק: אפשר לפתוח את וואטסאפ לבד.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                    )
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("בוואטסאפ:", style = MaterialTheme.typography.titleSmall)
                            PAIR_STEPS.forEachIndexed { i, step -> Text("${i + 1}. $step", style = MaterialTheme.typography.bodyLarge) }
                            Text(
                                "אם וואטסאפ מציג התראה ״יש להזין קוד כדי לקשר מכשיר חדש״, אפשר ללחוץ עליה במקום שלבים 1 ו-2.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("מחכים לוואטסאפ… הקוד בתוקף עוד ${left / 60}:${"%02d".format(left % 60)}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                TextButton(onClick = { code = null }, Modifier.align(Alignment.CenterHorizontally)) { Text("לשנות את המספר") }
            }
            else -> {
                var direct by rememberSaveable { mutableStateOf(!chooseFirst) }
                if (chooseFirst) {
                    Text("מאיפה לקרוא את הודעות הוואטסאפ?", style = MaterialTheme.typography.headlineSmall)
                    WhatsAppModeOptions(direct) { direct = it }
                    Text("אפשר לשנות בכל רגע בהגדרות.", style = MaterialTheme.typography.bodyMedium)
                    if (!direct) {
                        Button(onClick = { WhatsAppLink.decline(context); onSkip() }, Modifier.fillMaxWidth()) { Text("להמשיך") }
                        return@Column
                    }
                } else {
                    Text("לקרוא ישירות מוואטסאפ", style = MaterialTheme.typography.headlineSmall)
                    problem?.let { Text("$it.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge) }
                    Text(DIRECT, style = MaterialTheme.typography.bodyLarge)
                }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Text(
                        "ההודעות נשארות בטלפון. אנחנו לא שולחים הודעות ולא מסמנים אותן כנקראו. " +
                            "זה לא חיבור רשמי של וואטסאפ: הוא עלול להתנתק (ואז נחזור לשמור מההתראות), " +
                            "ויש סיכון קטן שוואטסאפ יחסום את החשבון לזמן מה.",
                        Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                }
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OutlinedTextField(
                        phone, { phone = it; error = null }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("מספר הטלפון שלך בוואטסאפ") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        isError = error != null,
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                Button(onClick = ::ask, enabled = !asking && phone.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text(if (asking) "מבקשים קוד…" else "לקבל קוד")
                }
                if (!chooseFirst) TextButton(onClick = { WhatsAppLink.decline(context); onSkip() }, Modifier.align(Alignment.CenterHorizontally)) {
                    Text(if (problem != null) "להמשיך מההתראות" else skipLabel)
                }
            }
        }
    }
}

/** Where the code goes, in WhatsApp's own words (Hebrew WhatsApp 2.26). */
private val PAIR_STEPS = listOf(
    "⋮ למעלה ← ״מכשירים מקושרים״ ← ״קישור מכשיר״. וואטסאפ יבקש לפתוח את נעילת הטלפון.",
    "במסך הסריקה שנפתח, למטה: ״קישור באמצעות מספר הטלפון במקום זאת״.",
    "להדביק את הקוד (לחיצה ארוכה ← הדבקה) או להקליד אותו, ולחזור לכאן.",
)

/** Opens WhatsApp (or WhatsApp Business); false if neither is installed. */
private fun openWhatsApp(context: Context): Boolean {
    val intent = listOf("com.whatsapp", "com.whatsapp.w4b").firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }
        ?: return false
    return runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
}

private const val NOTIFICATIONS = "בלי חיבור לוואטסאפ. נשמר מה שמופיע כהתראה בטלפון — חסרים מה שענית, צ׳אטים מושתקים " +
    "והודעות שהגיעו כשהצ׳אט היה פתוח."
private const val DIRECT = "מחברים את וואטסאפ כמו ״וואטסאפ ווב״, ונשמרות כל ההודעות מהאנשים שבחרת — גם מה שענית — " +
    "עם הודעות קוליות ותמונות. כשמוסיפים מישהו, אפשר לבקש מוואטסאפ גם את ההודעות הקודמות שלו."

/** The two ways to read WhatsApp (WhatsAppLink.setDirect): first-run setup and Settings. */
@Composable
fun WhatsAppModeOptions(direct: Boolean, onChoose: (Boolean) -> Unit) {
    Column(Modifier.selectableGroup()) {
        ChoiceRow(!direct, "מההתראות", NOTIFICATIONS) { onChoose(false) }
        ChoiceRow(direct, "ישירות מוואטסאפ", DIRECT) { onChoose(true) }
    }
}

/** One of a few choices: a radio button, a title, and what it means. */
@Composable
fun ChoiceRow(selected: Boolean, title: String, body: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, onClick = onClick, role = Role.RadioButton).padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

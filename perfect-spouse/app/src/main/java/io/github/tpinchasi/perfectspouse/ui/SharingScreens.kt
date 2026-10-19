package io.github.tpinchasi.perfectspouse.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.google.android.gms.common.api.ApiException
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.GoogleAccess
import io.github.tpinchasi.perfectspouse.GoogleSheets
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Sharing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Google's permission for `scopes`, then `onToken` (on the main thread);
 * its screens only when Google asks for them (the first time, a new scope,
 * or the 7 days of testing). `onFail` with why, in the user's words.
 */
@Composable
fun rememberGoogleAuth(scopes: List<String>, onFail: (String) -> Unit, onToken: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val asked = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val result = runCatching { GoogleAccess.fromIntent(context, r.data) }.getOrNull()
        val token = result?.accessToken
        if (result == null || token == null) onFail("בלי אישור של Google אי אפשר לשתף.")
        else {
            GoogleAccess.given(context, result)
            onToken(token)
        }
    }
    return {
        scope.launch {
            val r = runCatching { GoogleAccess.authorize(context, scopes) }.getOrElse { e ->
                onFail("לא הצלחנו לקבל אישור מ-Google" + ((e as? ApiException)?.statusCode?.let { " ($it)" } ?: "") + ".")
                return@launch
            }
            val pending = r.pendingIntent
            if (r.hasResolution() && pending != null) asked.launch(IntentSenderRequest.Builder(pending.intentSender).build())
            else {
                GoogleAccess.given(context, r)
                r.accessToken?.let(onToken) ?: onFail("Google לא נתן אישור.")
            }
        }
    }
}

/** Settings' "שיתוף": the groups, a new one, joining by a code. */
@Composable
fun SharingSection() {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val groups = remember(refresh) { Sharing.groups(context) }
    var creating by remember { mutableStateOf(false) }
    var invite by remember { mutableStateOf<Sharing.Invite?>(null) }
    Text(
        "משימות, אירועים ורשימות, משותפים עם עד ${Sharing.MAX_GROUPS} קבוצות — בן או בת הזוג, המשפחה. כל קבוצה היא גיליון ב-Google Drive " +
            "שלך, שהאפליקציה יוצרת ומשתפת לבד; אצלנו לא נשמר כלום.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
    )
    groups.forEach { g ->
        ListItem(
            headlineContent = { Text(g.name) },
            supportingContent = {
                Text(
                    g.error ?: listOfNotNull(
                        Dates.plural(g.members.size, "חבר אחד", "2 חברים", "{n} חברים"),
                        if (g.owner) "שלך" else null,
                        g.syncedAt.takeIf { it > 0 }?.let { "סונכרן " + Dates.dayAndTime(it) },
                    ).joinToString(" · "),
                    color = if (g.error != null) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
            },
            leadingContent = { Icon(Icons.Default.Group, null) },
            modifier = Modifier.clickableRow { nav.sharingGroup(g.id) },
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        if (groups.size < Sharing.MAX_GROUPS) OutlinedButton(onClick = { creating = true }) { Text("קבוצה חדשה") }
        OutlinedButton(onClick = { scanInvite(context, nav) { invite = it } }) {
            Icon(Icons.Default.QrCodeScanner, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("להצטרף בסריקה")
        }
    }
    if (creating) NewGroupDialog { creating = false }
    invite?.let { JoinSheet(it) { invite = null } }
}

/** Scans an invitation's QR code (Google Play services' scanner). */
fun scanInvite(context: android.content.Context, nav: Nav, onInvite: (Sharing.Invite) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { b ->
            val invite = b.rawValue?.let(Sharing::invite)
            if (invite != null) onInvite(invite) else nav.tell("זה לא קוד של הזמנה לשיתוף")
        }
        .addOnFailureListener { nav.tell("לא הצלחנו לסרוק") }
}

/** "קבוצה חדשה": a name, and what to share there by itself. */
@Composable
private fun NewGroupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var rule by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val auth = rememberGoogleAuth(GoogleAccess.SHARING, onFail = { problem = it; busy = false }) { token ->
        scope.launch {
            val g = withContext(Dispatchers.IO) { runCatching { Sharing.create(context, token, name, rule) } }
            busy = false
            g.onSuccess {
                Jobs.changes.value++
                onDismiss()
                nav.sharingGroup(it.id)
                nav.tell("הקבוצה נוצרה. עכשיו מזמינים אליה.")
            }.onFailure { problem = "לא הצלחנו ליצור את הגיליון ב-Google Drive (אין אינטרנט?)." }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("קבוצת שיתוף חדשה") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("שם") }, placeholder = { Text("הבית") })
                OutlinedTextField(
                    rule, { rule = it }, Modifier.fillMaxWidth(), minLines = 2, label = { Text("מה לשתף כאן מעצמו? (לא חובה)") },
                    placeholder = { Text("למשל: כל מה שקשור לילדים ולבית") },
                    supportingText = { Text("משימות ואירועים חדשים שמתאימים לזה ישותפו לבד. בלי זה — רק מה שתבחר לשתף.") },
                )
                if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    SmallNote("יוצרים את הגיליון…")
                }
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !busy, onClick = { busy = true; problem = null; auth() }) { Text("ליצור") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("ביטול") } },
    )
}

/** A group: who's in it, inviting, its rule, syncing, leaving. */
@Composable
fun SharingGroupScreen(id: String) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val refresh = rememberRefresh()
    val g = remember(refresh) { Sharing.group(context, id) }
    if (g == null) {
        BackScreen("שיתוף") { Box(Modifier.fillMaxSize().padding(it), contentAlignment = Alignment.Center) { SmallNote("הקבוצה כבר לא כאן.") } }
        return
    }
    var rule by remember(g.id) { mutableStateOf(g.rule) }
    var inviting by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }
    val leave = rememberGoogleAuth(g.scopes, onFail = { Sharing.leave(context, null, g); nav.back() }) { token ->
        scope.launch {
            withContext(Dispatchers.IO) { Sharing.leave(context, token, g) }
            Jobs.changes.value++
            nav.back()
            nav.tell(if (g.owner) "הקבוצה נמחקה" else "יצאת מהקבוצה")
        }
    }
    // Google's permission again (it lapsed, or the 7 days of testing), then a sync.
    val approve = rememberGoogleAuth(g.scopes, onFail = { nav.tell(it) }) {
        syncing = true
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Sharing.syncAll(context) } }
            syncing = false
            nav.tell(Sharing.group(context, g.id)?.error ?: "סונכרן")
        }
    }
    BackScreen(g.name) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).imePadding().padding(bottom = 32.dp)) {
            g.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp)) }
            if (g.error?.contains("Google") == true) OutlinedButton(onClick = approve, Modifier.padding(bottom = 8.dp)) { Text("לאשר את Google") }
            SectionTitle("מי בקבוצה")
            g.members.ifEmpty { listOf(io.github.tpinchasi.perfectspouse.SharedSheets.Member(GoogleAccess.account(context).orEmpty(), "", 0)) }.forEach { m ->
                ListItem(headlineContent = { Text(m.name.ifBlank { m.email }) }, supportingContent = { if (m.name.isNotBlank()) Text(m.email) })
            }
            if (g.owner) OutlinedButton(onClick = { inviting = true }, Modifier.padding(top = 4.dp)) { Text("להזמין") }
            else SmallNote("מי שיצר את הקבוצה מזמין אליה.")
            if (g.owner && g.inviteUntil > System.currentTimeMillis()) SmallNote("ההזמנה פתוחה עד ${Dates.dayAndTime(g.inviteUntil)}; אחר כך הגיליון פתוח רק לחברי הקבוצה.")

            SectionTitle("מה משותף מעצמו")
            OutlinedTextField(
                rule, { rule = it; Sharing.update(context, g.id) { x -> x.copy(rule = it.trim()) } }, Modifier.fillMaxWidth(), minLines = 2,
                placeholder = { Text("למשל: כל מה שקשור לילדים ולבית") },
                supportingText = { Text("משימות ואירועים חדשים שמתאימים לזה ישותפו לבד. ריק — רק מה שתבחר: ״לשתף עם…״ בדף של משימה, אירוע או רשימה, או בקול: ״שתף עם ${g.name}״.") },
            )

            SectionTitle("סנכרון")
            SmallNote(
                (g.syncedAt.takeIf { it > 0 }?.let { "סונכרן לאחרונה " + Dates.dayAndTime(it) + ". " } ?: "") +
                    "מסתנכרן אחרי כל שינוי, כשפותחים את האפליקציה, וכל רבע שעה.",
            )
            TextButton(enabled = !syncing, onClick = {
                syncing = true
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { Sharing.syncAll(context) } }
                    syncing = false
                    nav.tell(Sharing.group(context, g.id)?.error ?: "סונכרן")
                }
            }) { Text(if (syncing) "מסנכרנים…" else "לסנכרן עכשיו") }

            Spacer(Modifier.heightIn(min = 16.dp))
            TextButton(onClick = { confirmLeave = true }) {
                Text(if (g.owner) "למחוק את הקבוצה" else "לצאת מהקבוצה", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (inviting) InviteSheet(g) { inviting = false }
    if (confirmLeave) ConfirmDialog(
        if (g.owner) "למחוק את ״${g.name}״?" else "לצאת מ״${g.name}״?",
        if (g.owner) "הגיליון יעבור לאשפה ב-Google Drive, והקבוצה תיעלם גם אצל השאר. מה שלך נשאר אצלך."
        else "מה ששותף בקבוצה יימחק מהטלפון הזה. מה שלך נשאר אצלך.",
        if (g.owner) "למחוק" else "לצאת", onDismiss = { confirmLeave = false },
    ) { leave() }
}

/** The invitation: a QR code to scan, and a link to send (WhatsApp, anything). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InviteSheet(g: Sharing.Group, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val auth = rememberGoogleAuth(GoogleAccess.SHARING, onFail = { problem = it }) { token ->
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Sharing.invite(context, token, g) } }
                .onSuccess { link = it }
                .onFailure { problem = "לא הצלחנו לפתוח את ההזמנה (אין אינטרנט?)." }
        }
    }
    LaunchedEffect(Unit) { auth() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("להזמין ל״${g.name}״", style = MaterialTheme.typography.titleLarge)
            val l = link
            when {
                problem != null -> Text(problem!!, color = MaterialTheme.colorScheme.error)
                l == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    SmallNote("מכינים הזמנה…")
                }
                else -> {
                    SmallNote("ביחד: סורקים את הקוד ב-IFocus של השני (הגדרות ← שיתוף ← ״להצטרף בסריקה״), או במצלמה. מרחוק: שולחים את הקישור.")
                    QrImage(l, Modifier.align(Alignment.CenterHorizontally).size(220.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val text = "הוזמנת לרשימה המשותפת ״${g.name}״ ב-IFocus: $l"
                            runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)) }
                        }) { Text("לשלוח קישור") }
                        TextButton(onClick = {
                            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("הזמנה", l))
                        }) { Text("להעתיק") }
                    }
                    SmallNote("ההזמנה פתוחה יומיים. מי שמצטרף מקבל גישה לגיליון בחשבון Google שלו, בלי מייל מ-Google.")
                }
            }
        }
    }
}

/** A QR code of `text`, drawn here (ZXing). */
@Composable
private fun QrImage(text: String, modifier: Modifier = Modifier) {
    val bitmap = remember(text) {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 512, 512, mapOf(EncodeHintType.MARGIN to 1))
        Bitmap.createBitmap(m.width, m.height, Bitmap.Config.RGB_565).apply {
            for (x in 0 until m.width) for (y in 0 until m.height) setPixel(x, y, if (m[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }.asImageBitmap()
    }
    Image(bitmap, "קוד להצטרפות", modifier.background(Color.White, RoundedCornerShape(8.dp)).padding(8.dp))
}

/** "להצטרף?": an invitation (a link opened, a code scanned, a message). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JoinSheet(invite: Sharing.Invite, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val already = remember { Sharing.group(context, invite.id) != null }
    val full = remember { Sharing.groups(context).size >= Sharing.MAX_GROUPS }
    val auth = rememberGoogleAuth(listOf(GoogleSheets.SCOPE), onFail = { problem = it; busy = false }) { token ->
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Sharing.join(context, token, invite) } }
                .onSuccess {
                    Jobs.changes.value++
                    onDismiss()
                    nav.tell("הצטרפת ל״${it.name}״. מה שמשותף שם יגיע עוד מעט.")
                }
                .onFailure { e ->
                    busy = false
                    problem = if (e is GoogleSheets.NotAllowed) "ההזמנה כבר לא פתוחה. אפשר לבקש הזמנה חדשה." else "לא הצלחנו להצטרף (אין אינטרנט?)."
                }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("להצטרף ל״${invite.name.ifBlank { "רשימה משותפת" }}״?", style = MaterialTheme.typography.titleLarge)
            Text(
                (if (invite.from.isNotBlank()) "${Dates.bidi(invite.from)} הזמין/ה אותך. " else "") +
                    "מה שתבחרו לשתף שם — משימות, אירועים ורשימות — יופיע אצל שניכם ויתעדכן. נבקש מ-Google אישור לגשת לגיליון.",
                style = MaterialTheme.typography.bodyMedium,
            )
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            when {
                already -> SmallNote("כבר הצטרפת לקבוצה הזו.")
                full -> SmallNote("כבר יש ${Sharing.MAX_GROUPS} קבוצות שיתוף. כדי להצטרף, צריך לצאת מאחת.")
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Button(enabled = !busy, onClick = { busy = true; problem = null; auth() }) { Text("להצטרף") }
                    if (busy) {
                        Spacer(Modifier.width(12.dp))
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
            }
            TextButton(onClick = { Sharing.dismissInvite(context, invite.id); onDismiss() }) { Text("לא עכשיו") }
        }
    }
}

/** "לשתף עם…": which groups `ref` (a task, an event, a list) is shared with. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareWithSheet(ref: String, title: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val groups = remember { Sharing.groups(context) }
    var shared by remember { mutableStateOf(Sharing.groupsOf(context, ref).map { it.id }.toSet()) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
            Text("לשתף את ״$title״ עם…", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
            if (groups.isEmpty()) {
                Text("עוד אין קבוצות שיתוף. יוצרים אחת בהגדרות ← שיתוף, ומזמינים אליה.", style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { onDismiss(); nav.show("settings") }) { Text("להגדרות") }
            }
            groups.forEach { g ->
                val on = g.id in shared
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(on, role = Role.Checkbox) { want ->
                        if (want) Sharing.share(context, g.id, ref) else Sharing.unshare(context, g.id, ref)
                        shared = if (want) shared + g.id else shared - g.id
                        nav.tell(if (want) "משותף עם ״${g.name}״" else "כבר לא משותף עם ״${g.name}״")
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = on, onCheckedChange = null)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(g.name, style = MaterialTheme.typography.bodyLarge)
                        SmallNote(g.members.joinToString(", ") { it.name.ifBlank { it.email.substringBefore('@') } })
                    }
                }
            }
        }
    }
}

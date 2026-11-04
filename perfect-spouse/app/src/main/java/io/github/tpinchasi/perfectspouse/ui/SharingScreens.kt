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
import androidx.compose.material.icons.filled.Add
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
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
 * or the 7 days of testing). With `pickFile`, a sheet the app didn't make
 * (a group's, for someone invited): the first time, Google's picker shows
 * it for the user to pick (GoogleAccess.pick), which is what lets the app
 * at it. `onFail` with why, in the user's words.
 */
@Composable
fun rememberGoogleAuth(
    scopes: List<String>, onFail: (String) -> Unit, pickFile: String? = null, what: String = "לשתף", permission: String = "Google Drive",
    consent: Boolean = false, onToken: (String) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Google's screen lets each permission be unticked: without Drive's, creating a group failed later, unexplained.
    fun missing(r: com.google.android.gms.auth.api.identity.AuthorizationResult) = scopes.any { it !in r.grantedScopes }
    val partly = "Google אישר רק חלק. כדי $what צריך לאשר את $permission: לנסות שוב ולסמן את האישור."
    val notPicked = "הגיליון לא נבחר במסך של Google. אם הוא לא הופיע שם, לחשבון הזה אין גישה אליו."
    var picking by remember { mutableStateOf(false) }
    val asked = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val result = runCatching { GoogleAccess.fromIntent(context, r.data) }.getOrNull()
        val token = result?.accessToken
        if (result == null || token == null) onFail("בלי אישור של Google אי אפשר $what.")
        else if (missing(result)) onFail(partly)
        else if (picking && pickFile != null && pickFile !in GoogleAccess.picked(result)) onFail(notPicked)
        else {
            if (picking && pickFile != null) GoogleAccess.grant(context, pickFile)
            GoogleAccess.given(context, result)
            onToken(token)
        }
    }
    return {
        scope.launch {
            picking = pickFile != null && !GoogleAccess.granted(context, pickFile)
            val r = runCatching { if (picking) GoogleAccess.pick(context, pickFile!!) else GoogleAccess.authorize(context, scopes, consent) }.getOrElse { e ->
                onFail("לא הצלחנו לקבל אישור מ-Google" + ((e as? ApiException)?.statusCode?.let { " ($it)" } ?: "") + ".")
                return@launch
            }
            val pending = r.pendingIntent
            if (r.hasResolution() && pending != null) asked.launch(IntentSenderRequest.Builder(pending.intentSender).build())
            else if (missing(r)) onFail(partly)
            else if (picking && pickFile != null && pickFile !in GoogleAccess.picked(r)) onFail(notPicked)
            else {
                if (picking && pickFile != null) GoogleAccess.grant(context, pickFile)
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
        "אפשר ליצור עד ארבע קבוצות עם אנשי קשר לבחירתך, ולשתף את אנשי הקשר שהגדרת במשימות ובאירועים",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
    )
    groups.forEach { g ->
        ListItem(
            headlineContent = { Text(g.name) },
            supportingContent = {
                Text(
                    (if (g.closed) "נסגרה" + (if (g.closedBy.isNotBlank()) " על ידי ${Dates.bidi(g.closedBy)}" else "") + " · לבחור מה לעשות במה ששותף בה" else null) ?: g.error ?: listOfNotNull(
                        Dates.plural(g.members.size, "חבר אחד", "2 חברים", "{n} חברים"),
                        if (g.owner) "שלך" else null,
                        g.syncedAt.takeIf { it > 0 }?.let { "סונכרן " + Dates.dayAndTime(it) },
                    ).joinToString(" · "),
                    color = if (g.error != null || g.closed) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
            },
            leadingContent = { Icon(Icons.Default.Group, null) },
            modifier = Modifier.clickableRow { nav.sharingGroup(g.id) },
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        if (groups.size < Sharing.MAX_GROUPS) OutlinedButton(onClick = { creating = true }) {
            Icon(Icons.Default.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("קבוצה חדשה")
        }
        OutlinedButton(onClick = { scanInvite(context, nav) { invite = it } }) {
            Icon(Icons.Default.QrCodeScanner, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("להצטרף לקבוצה")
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
                inviteAfterCreate = it.id
                nav.sharingGroup(it.id)
                nav.tell("הקבוצה נוצרה")
            }.onFailure { e ->
                android.util.Log.w("Sharing", "couldn't create a group", e)
                problem = "לא הצלחנו ליצור את הגיליון ב-Google Drive. " + Sharing.reason(e)
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        // The designer's words (UX review round 3, 27.10.2026: K9), "נציע לשתף": nothing is shared without a yes (the user, 27.10.2026).
        title = { Text("יצירת קבוצה חדשה") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("שם") }, placeholder = { Text("הבית") })
                OutlinedTextField(
                    rule, { rule = it }, Modifier.fillMaxWidth(), minLines = 2, label = { Text("אילו אירועים ומשימות לשתף עם הקבוצה? (לא חובה)") },
                    placeholder = { Text("למשל: כל מה שקשור לילדים ולבית") },
                    supportingText = { Text("נזהה משימות ואירועים רלוונטיים ונציע לשתף אותם עם הקבוצה.") },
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
            TextButton(enabled = name.isNotBlank() && !busy, onClick = { busy = true; problem = null; auth() }) { Text("אישור") }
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
    var inviting by remember { mutableStateOf((inviteAfterCreate == id).also { if (it) inviteAfterCreate = null }) }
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
    // Google's permission again (it lapsed, or the 7 days of testing), then a sync; a member picks the sheet if it isn't covered.
    val approve = rememberGoogleAuth(g.scopes, onFail = { nav.tell(it) }, pickFile = if (g.owner) null else g.id) {
        syncing = true
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Sharing.syncAll(context) } }
            syncing = false
            nav.tell(Sharing.group(context, g.id)?.error ?: "סונכרן")
        }
    }
    var settling by remember { mutableStateOf(false) }
    if (settling) ClosedGroupDialog(g) { settling = false; if (Sharing.group(context, g.id) == null) nav.back() }
    BackScreen(g.name) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).imePadding().padding(bottom = 32.dp)) {
            if (g.closed) {
                Text(
                    (if (g.closedBy.isNotBlank()) "${Dates.bidi(g.closedBy)} סגר/ה את הקבוצה" else "הקבוצה נסגרה") + ", והיא כבר לא מתעדכנת.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                )
                androidx.compose.material3.Button(onClick = { settling = true }, Modifier.padding(vertical = 8.dp)) { Text("לבחור מה לעשות במה ששותף בה") }
            }
            g.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp)) }
            if (g.error?.contains("Google") == true) OutlinedButton(onClick = approve, Modifier.padding(bottom = 8.dp)) { Text("לאשר את Google") }
            SectionTitle("מי בקבוצה")
            g.members.ifEmpty { listOf(io.github.tpinchasi.perfectspouse.SharedSheets.Member(GoogleAccess.account(context).orEmpty(), "", 0)) }.forEach { m ->
                ListItem(headlineContent = { Text(m.name.ifBlank { m.email }) }, supportingContent = { if (m.name.isNotBlank()) Text(m.email) })
            }
            if (g.owner) OutlinedButton(onClick = { inviting = true }, Modifier.padding(top = 4.dp)) { Text("הזמנת אנשי קשר") }
            else SmallNote("מי שיצר את הקבוצה מזמין אליה.")
            val waitingFor = g.invited.filter { e -> g.members.none { it.email.equals(e, ignoreCase = true) } }
            if (g.owner && waitingFor.isNotEmpty()) SmallNote("הוזמנו ועוד לא הצטרפו: " + waitingFor.joinToString(", "))

            SectionTitle("מה לשתף בקבוצה?")
            OutlinedTextField(
                rule, { rule = it; Sharing.update(context, g.id) { x -> x.copy(rule = it.trim()) } }, Modifier.fillMaxWidth(), minLines = 2,
                placeholder = { Text("למשל: כל מה שקשור לילדים ולבית") },
                supportingText = { Text("משימות ואירועים בנושאים שיתווספו לכאן, נציע לשתף עם אנשי הקשר בקבוצה") },
            )
            RuleCheck(g, rule, refresh)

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
        // The designer's words (UX review round 3, 27.10.2026: K8).
        if (g.owner) "למחוק את קבוצת ״${g.name}״?" else "לצאת מ״${g.name}״?",
        if (g.owner) "כל המשימות והאירועים ששותפו איתך דרך הקבוצה יימחקו."
        else "מה ששותף בקבוצה יימחק מהטלפון הזה. מה שלך נשאר אצלך.",
        if (g.owner) "אישור" else "לצאת", onDismiss = { confirmLeave = false },
    ) { leave() }
}

/** What the rule finds among what's already saved (Sharing.checkRules), started 4 seconds after
 *  the typing stops, and what it suggests (new tasks' too), waiting for the user's yes. */
@Composable
private fun RuleCheck(g: Sharing.Group, rule: String, refresh: Int) {
    val context = LocalContext.current
    var choosing by remember { mutableStateOf(false) }
    if (rule.isNotBlank()) LaunchedEffect(rule) {
        kotlinx.coroutines.delay(4_000)
        Sharing.checkRules(context)
    }
    val found = remember(refresh, rule) { Sharing.group(context, g.id)?.let { Sharing.foundCount(context, it) } }
    val waiting = remember(refresh) { Sharing.suggestions(context, g.id) }
    val modelReady = remember { io.github.tpinchasi.perfectspouse.Models.summaryModelFile(context) != null }
    when {
        Sharing.checking == g.id -> Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            SmallNote("בודקים אילו משימות ואירועים שכבר שמורים מתאימים לזה…")
        }
        waiting.isNotEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                Dates.plural(waiting.size, "מצאנו אירוע או משימה שרלוונטיים לקבוצה", "מצאנו 2 אירועים או משימות שרלוונטיים לקבוצה", "מצאנו {n} אירועים או משימות שרלוונטיים לקבוצה"),
                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = { choosing = true }) { Text("לבחור") }
        }
        rule.isBlank() -> {}
        found == 0 -> SmallNote("בדקנו גם את המשימות והאירועים שכבר שמורים: אף אחד מהם לא מתאים לזה.")
        found != null -> SmallNote("בדקנו גם את המשימות והאירועים שכבר שמורים. מה שיתאים מעכשיו יוצע לך לשיתוף.")
        !modelReady -> SmallNote("כשההורדה תסתיים נבדוק גם את המשימות והאירועים שכבר שמורים.")
        else -> SmallNote("עוד רגע נבדוק גם את המשימות והאירועים שכבר שמורים.")
    }
    if (choosing) SuggestionsSheet(listOf(g.id)) { choosing = false }
}

/** Opened once on a group just made: inviting is what comes next. */
private var inviteAfterCreate: String? = null

/**
 * Inviting (20.10.2026): by Google address only. Who, from the people
 * followed (their address kept with them, ContactProfile.email; one
 * missing must be given here) or another address; the sheet is shared with
 * exactly them; then the QR code and the link, which only tell their app
 * which sheet. Until then an invitation opened the sheet to anyone with the
 * link for two days.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InviteSheet(g: Sharing.Group, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The people followed (not groups, not services), with their addresses as kept.
    val people = remember { io.github.tpinchasi.perfectspouse.VoiceReminder.people(context).map { it.first } }
    val emails = remember { mutableStateMapOf<String, String>().apply { people.forEach { put(it, io.github.tpinchasi.perfectspouse.Profiles.load(context, it).email) } } }
    val chosen = remember { mutableStateListOf<String>() }
    // Chosen with no address: its field stays open while it's typed (it looks whole before the end).
    val asking = remember { mutableStateListOf<String>() }
    var other by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf<String?>(null) }
    var sentTo by remember { mutableStateOf<List<String>>(emptyList()) }
    var problem by remember { mutableStateOf<String?>(null) }
    val addresses = chosen.map { emails[it].orEmpty() } + listOfNotNull(other.takeIf { it.isNotBlank() })
    val ready = addresses.isNotEmpty() && addresses.all { Sharing.isEmail(it) }
    val auth = rememberGoogleAuth(GoogleAccess.SHARING, onFail = { problem = it; busy = false }) { token ->
        scope.launch {
            // An address given here for a person is kept with them, for next time.
            for (name in chosen) {
                val p = io.github.tpinchasi.perfectspouse.Profiles.load(context, name)
                val e = emails[name].orEmpty()
                if (p.email != e) io.github.tpinchasi.perfectspouse.Profiles.save(context, name, p.copy(email = e))
            }
            withContext(Dispatchers.IO) { runCatching { Sharing.invite(context, token, g, addresses) } }
                .onSuccess { link = it; sentTo = addresses; Jobs.changes.value++ }
                .onFailure { e ->
                    android.util.Log.w("Sharing", "couldn't invite", e)
                    problem = "לא הצלחנו להזמין. " + Sharing.reason(e)
                }
            busy = false
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val l = link
            // The designer's words (UX review round 3, 27.10.2026: K5, K7).
            Text(if (l == null) "הזמנת אנשי קשר ל״${g.name}״" else "צירוף אנשי הקשר לקבוצה", style = MaterialTheme.typography.titleLarge)
            if (l == null) {
                for (name in people) {
                    val on = name in chosen
                    val address = emails[name].orEmpty()
                    Row(
                        Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) {
                            if (on) { chosen.remove(name); asking.remove(name) }
                            else { chosen.add(name); if (!Sharing.isEmail(address)) asking.add(name) }
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(Dates.bidi(name), style = MaterialTheme.typography.bodyLarge)
                            Text(address.ifBlank { "אין עדיין כתובת Google" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    // Chosen without an address: it's needed, here.
                    if (on && name in asking) GoogleAddressField(
                        address, { emails[name] = it }, label = "כתובת Google של ${Dates.bidi(name)}", required = true,
                        note = "בלי כתובת אי אפשר להזמין. היא תישמר גם בהגדרות של ${Dates.bidi(name)}.",
                    )
                }
                GoogleAddressField(other, { other = it }, label = if (people.isEmpty()) "כתובת Google" else "הגדרת חשבון Google שאינו משויך לאיש קשר")
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Button(enabled = ready && !busy, onClick = { busy = true; problem = null; auth() }) { Text("אישור") }
                    if (busy) {
                        Spacer(Modifier.width(12.dp))
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
            } else {
                Text("איך לשתף את הקבוצה עם אנשי הקשר שבחרת?", style = MaterialTheme.typography.bodyMedium)
                QrImage(l, Modifier.align(Alignment.CenterHorizontally).size(220.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val text = "הוזמנת לקבוצת השיתוף ״${g.name}״ ב-IFocus: $l"
                        runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)) }
                    }) { Text("שליחת קישור") }
                    TextButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("הזמנה", l))
                    }) { Text("העתקת ה-QR קוד") }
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
    // Refused: the account the user approved with, to send the inviter.
    var notInvited by remember { mutableStateOf<String?>(null) }
    val already = remember { Sharing.group(context, invite.id) != null }
    val full = remember { Sharing.groups(context).size >= Sharing.MAX_GROUPS }
    // The sheet is the owner's: Google's picker shows it (the owner shared it with this account) for the user to pick.
    val auth = rememberGoogleAuth(GoogleAccess.SHARING, onFail = { problem = it; busy = false }, pickFile = invite.id) { token ->
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Sharing.join(context, token, invite) } }
                .onSuccess {
                    Jobs.changes.value++
                    onDismiss()
                    nav.tell("הצטרפת ל״${it.name}״. אירועים ומשימות שישותפו איתך יתעדכנו באפליקציה")
                }
                .onFailure { e ->
                    busy = false
                    android.util.Log.w("Sharing", "couldn't join", e)
                    // Refused for the sheet itself: this account wasn't invited; else Google's reason.
                    if (e is GoogleSheets.NotAllowed && !Sharing.reason(e).contains("Drive")) {
                        val me = GoogleAccess.account(context).orEmpty()
                        notInvited = me
                        problem = "החשבון ${me.ifBlank { "שאישרת" }} לא הוזמן לקבוצה הזו. אפשר לבקש מ" +
                            (invite.from.ifBlank { "מי שהזמין" }) + " להזמין את הכתובת הזאת, ואז לנסות שוב."
                    } else problem = "לא הצלחנו להצטרף. " + Sharing.reason(e)
                }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("להצטרף לקבוצת ״${invite.name.ifBlank { "רשימה משותפת" }}״?", style = MaterialTheme.typography.titleLarge)
            Text(
                (if (invite.from.isNotBlank()) "קיבלת הזמנה מ${Dates.bidi(invite.from)} להצטרף לקבוצה." else "קיבלת הזמנה להצטרף לקבוצה.") +
                    " משימות ואירועים שישותפו איתך יתווספו לאפליקציה.",
                style = MaterialTheme.typography.bodyMedium,
            )
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            notInvited?.takeIf { it.isNotBlank() }?.let { me ->
                TextButton(onClick = { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("כתובת", me)) }) { Text("להעתיק את הכתובת שלי") }
            }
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
                Text("עוד אין קבוצות שיתוף. יוצרים אחת בהגדרות ← שיתוף משימות ואירועים, ומזמינים אליה.", style = MaterialTheme.typography.bodyMedium)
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

/**
 * What a group's rule suggests (Sharing.suggest), for the user's yes: each
 * ticked to start with; "לשתף" shares the ticked and won't suggest the
 * rest again; "לא עכשיו" leaves them all suggested. `gids`: these groups;
 * null, every group with suggestions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuggestionsSheet(gids: List<String>?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val all = remember {
        Sharing.groups(context).filter { gids == null || it.id in gids }.map { it to Sharing.suggestions(context, it.id) }.filter { it.second.isNotEmpty() }
    }
    // Unticked: (group id, ref).
    val off = remember { mutableStateListOf<Pair<String, String>>() }
    if (all.isEmpty()) { LaunchedEffect(Unit) { onDismiss() }; return }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((g, items) in all) {
                // The designer's words (UX review round 3, 27.10.2026: K4).
                Text("מה לשתף עם ״${g.name}״?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 4.dp))
                SmallNote("אירועים או משימות שזיהינו כרלוונטיים")
                for (sg in items) {
                    val key = g.id to sg.ref
                    val on = key !in off
                    Row(
                        Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { if (on) off.add(key) else off.remove(key) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text((sg.task.who.takeIf { it.isNotBlank() && it != "אני" }?.let { "$it: " } ?: "") + sg.task.what, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                listOfNotNull((sg.task.at ?: sg.task.due)?.let { Dates.dayAndTime(it) }, Dates.bidi(sg.chat)).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            val yes = all.sumOf { (g, items) -> items.count { (g.id to it.ref) !in off } }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Button(onClick = {
                    for ((g, items) in all) {
                        val (share, not) = items.map { it.ref }.partition { (g.id to it) !in off }
                        Sharing.answer(context, g.id, share, not)
                    }
                    onDismiss()
                    nav.tell(if (yes == 0) "לא שותף כלום, ולא נציע אותם שוב" else Dates.plural(yes, "שותף פריט אחד", "שותפו 2 פריטים", "שותפו {n} פריטים"))
                }) { Text("אישור") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onDismiss) { Text("לא עכשיו") }
            }
        }
    }
}

/**
 * A group its owner closed (Sharing.closedHere): keep what others shared in
 * it as the user's own, or delete it. What the user shared there is theirs,
 * and stays either way.
 */
@Composable
fun ClosedGroupDialog(g: Sharing.Group, onDone: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val n = remember { Sharing.fromOthers(context, g) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("״${g.name}״ נסגרה") },
        text = {
            Text(
                (if (g.closedBy.isNotBlank()) "${Dates.bidi(g.closedBy)} סגר/ה את קבוצת השיתוף" else "קבוצת השיתוף נסגרה") + ", והיא כבר לא מתעדכנת. " +
                    (if (n == 0) "אין אצלך משימות או אירועים ששיתפו בה אחרים." else Dates.plural(n, "משימה או אירוע אחד ששיתפו בה אחרים נמצא אצלך", "2 משימות ואירועים ששיתפו בה אחרים נמצאים אצלך", "{n} משימות ואירועים ששיתפו בה אחרים נמצאים אצלך") + ": להשאיר אותם כשלך, או למחוק?") +
                    " מה ששיתפת בה נשאר שלך בכל מקרה.",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                Sharing.settleClosed(context, g.id, keep = true)
                onDone()
                nav.tell(if (n == 0) "הקבוצה הוסרה" else "הקבוצה הוסרה, ומה ששותף בה נשאר אצלך")
            }) { Text(if (n == 0) "להסיר את הקבוצה" else "להשאיר אצלי") }
        },
        dismissButton = {
            if (n > 0) TextButton(onClick = {
                Sharing.settleClosed(context, g.id, keep = false)
                onDone()
                nav.tell("הקבוצה ומה ששותף בה נמחקו")
            }) { Text("למחוק", color = MaterialTheme.colorScheme.error) }
        },
    )
}

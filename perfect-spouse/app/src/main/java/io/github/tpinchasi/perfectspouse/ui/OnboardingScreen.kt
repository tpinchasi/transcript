package io.github.tpinchasi.perfectspouse.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.NewRecordingJob
import io.github.tpinchasi.perfectspouse.Profiles
import io.github.tpinchasi.perfectspouse.Reminders
import io.github.tpinchasi.perfectspouse.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The pages of first-run setup, in order; the permission pages are the
 *  SetupSteps (only those not done already). */
private val PAGES = listOf("welcome", "prepare", "name", "people", "permissions") + SetupStep.entries.filter { it.available }.map { "step:${it.name}" } + "done"

private fun prefs(context: Context) = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)

fun onUnmeteredNetwork(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}

/**
 * First-run setup. Starts the 5GB download first, as it takes longest, then
 * asks the user's name, the people to follow, and the permissions — grouped
 * by what they're for, each explained before Android's own (scary) wording
 * appears. Nothing blocks: every page can be skipped, and what's missing
 * shows on the Today screen and in Settings. Resumes where it was left.
 */
@Composable
fun OnboardingScreen(onFinished: () -> Unit) {
    val context = LocalContext.current
    var page by rememberSaveable { mutableStateOf(prefs(context).getString("page", "welcome")!!) }
    fun go(to: String) {
        page = to
        prefs(context).edit().putString("page", to).apply()
    }
    /** The next page after `from`, skipping permission pages already done. */
    fun next(from: String = page) {
        var i = PAGES.indexOf(from) + 1
        while (i < PAGES.size - 1 && PAGES[i].startsWith("step:") && stepOk(context, SetupStep.valueOf(PAGES[i].removePrefix("step:")))) i++
        go(PAGES[i.coerceAtMost(PAGES.size - 1)])
    }
    fun back() {
        var i = PAGES.indexOf(page) - 1
        while (i > 0 && PAGES[i].startsWith("step:") && stepOk(context, SetupStep.valueOf(PAGES[i].removePrefix("step:")))) i--
        go(PAGES[i.coerceAtLeast(0)])
    }
    BackHandler(enabled = page != "welcome") { back() }

    var status by remember { mutableStateOf<Models.Status?>(null) }
    Ticker(1000) { status = withContext(Dispatchers.IO) { Models.status(context) } }
    val downloading = page != "welcome" && page != "prepare" && status?.ready == false

    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        if (downloading) status?.let { DownloadPill(it) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            when {
                page == "welcome" -> Welcome { next() }
                page == "prepare" -> Prepare(status) { next() }
                page == "name" -> NamePage { next() }
                page == "people" -> PeoplePage { next() }
                page == "permissions" -> PermissionsOverview { next() }
                page.startsWith("step:") -> {
                    val step = SetupStep.valueOf(page.removePrefix("step:"))
                    SetupStepScreen(step, followedNames(context), onDone = { next() }, onSkip = { next() }, firstRun = true)
                }
                else -> DonePage {
                    Settings.update(context) { it.copy(onboarded = true) }
                    NewRecordingJob.schedule(context)
                    Reminders.rescheduleAll(context)
                    prefs(context).edit().remove("page").apply()
                    // What the app does on every start, now that it may.
                    io.github.tpinchasi.perfectspouse.MainActivity.startBackgroundWork(context)
                    onFinished()
                }
            }
        }
    }
}

@Composable
private fun DownloadPill(status: Models.Status) {
    val pct = (status.fraction * 100).toInt()
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer, shape = CircleShape,
        modifier = Modifier.padding(top = 8.dp, start = 16.dp)
            // Read out every 10%, not every second.
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(
            if (status.waitingForWifi) "ממתינים ל-Wi-Fi" else "מכינים… ${pct / 10 * 10}%",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun Page(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        content()
    }
}

@Composable
private fun Welcome(onStart: () -> Unit) = Page {
    Spacer(Modifier.height(24.dp))
    BigIcon(Icons.Default.Favorite, tint = MaterialTheme.colorScheme.primary)
    Text("EasyLife", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
    Text("כל מה שביקשו ממך — נזכיר לך בזמן.", style = MaterialTheme.typography.titleLarge)
    listOf(
        "סיכום של כל שיחה עם האנשים החשובים לך: מה נאמר, מה סוכם ומה ביקשו ממך",
        "גם בוואטסאפ: הודעות, הודעות קוליות, הזמנות ומסמכים",
        "וב-SMS: תור מקופת החולים או חשבון לתשלום הופכים לתזכורת",
        "תזכורת בזמן — לקנות חלב בדרך, יום ההולדת של דנה ביום חמישי",
        "ופרטים ששווה לזכור — מה הם אוהבים, מה מעסיק אותם, רעיונות למתנה",
    ).forEach { line ->
        Row {
            Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(top = 2.dp).size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(line, style = MaterialTheme.typography.bodyLarge)
        }
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(16.dp)) {
            Icon(Icons.Default.Lock, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("הכול נשאר בטלפון", style = MaterialTheme.typography.titleSmall)
                Text(PRIVACY, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    Button(onClick = onStart, Modifier.fillMaxWidth()) { Text("להתחיל") }
}

const val PRIVACY = "השיחות, ההודעות והסיכומים לא יוצאים מהטלפון — לא לענן, לא לשרתים, וגם לא אלינו. " +
    "אחרי הכנה חד-פעמית האפליקציה עובדת גם בלי אינטרנט."

/** Starts the download (asking first on mobile data), checks the space. */
@Composable
private fun Prepare(status: Models.Status?, onNext: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings.load(context) }
    var askMobile by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            // Already downloading (or asked before): nothing to ask.
            if (Models.status(context).ready || Models.tracked(context)) return@withContext
            if (onUnmeteredNetwork(context) || settings.downloadOnMobileData) Models.ensureDownloads(context)
            else askMobile = true
        }
    }
    Page {
        BigIcon(Icons.Default.Download)
        Text("מכינים את האפליקציה", style = MaterialTheme.typography.headlineSmall)
        Text(
            "כדי לסכם על הטלפון עצמו צריך להוריד פעם אחת כ-5 ג׳יגה. ההורדה ממשיכה ברקע, אז אפשר להמשיך בינתיים.",
            style = MaterialTheme.typography.bodyLarge,
        )
        status?.let { s ->
            if (s.ready) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.tertiary)
                    Spacer(Modifier.width(8.dp))
                    Text("מוכן", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary)
                }
            } else if (s.missingBytes > 0) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("אין מספיק מקום בטלפון", style = MaterialTheme.typography.titleSmall)
                        Text("צריך לפנות עוד ${gb(s.missingBytes)} ג׳יגה — למשל סרטונים או אפליקציות שלא בשימוש.", style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = {
                            runCatching { context.startActivity(android.content.Intent(AndroidSettings.ACTION_INTERNAL_STORAGE_SETTINGS)) }
                        }) { Text("לפתוח את ניהול האחסון") }
                    }
                }
            } else {
                LinearProgressIndicator(progress = { s.fraction }, Modifier.fillMaxWidth())
                Text(
                    when {
                        s.waitingForWifi -> "ממתינים ל-Wi-Fi — נתחיל לבד ברגע שיהיה חיבור."
                        s.waitingForNetwork -> "ממתינים לחיבור לאינטרנט."
                        else -> "${(s.fraction * 100).toInt()}% · ${gb(s.doneBytes)} מתוך ${gb(s.totalBytes)} ג׳יגה"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (s.waitingForWifi) TextButton(onClick = { Models.allowMobileData(context) }) { Text("להוריד עכשיו בחבילת הגלישה") }
            }
        }
        Button(onClick = onNext, Modifier.fillMaxWidth()) { Text("להמשיך") }
    }
    if (askMobile) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("אין חיבור ל-Wi-Fi") },
            text = { Text("ההורדה גדולה (כ-5 ג׳יגה). מומלץ לחכות ל-Wi-Fi — נתחיל לבד ברגע שיהיה חיבור.") },
            confirmButton = {
                TextButton(onClick = {
                    askMobile = false
                    Models.ensureDownloads(context, onMobileData = false)
                }) { Text("לחכות ל-Wi-Fi") }
            },
            dismissButton = {
                TextButton(onClick = {
                    askMobile = false
                    Models.allowMobileData(context)
                }) { Text("להוריד עכשיו בחבילת הגלישה") }
            },
        )
    }
}

@Composable
private fun NamePage(onNext: () -> Unit) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(MyVoice.load(context).name) }
    fun save() {
        if (name.isNotBlank()) MyVoice.setName(context, name)
        onNext()
    }
    Page {
        BigIcon(Icons.Default.Person)
        Text("איך קוראים לך?", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("השם שלך") },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }),
        )
        Text("כדי שבסיכומים יופיע השם שלך ולא ״דובר 1״.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = ::save, enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("להמשיך") }
        TextButton(onClick = onNext, Modifier.align(Alignment.CenterHorizontally)) { Text("לדלג") }
    }
}

@Composable
private fun PeoplePage(onNext: () -> Unit) {
    val context = LocalContext.current
    var people by remember { mutableStateOf(Settings.load(context).autoContacts.keys.toList()) }
    var askRelationship by remember { mutableStateOf<String?>(null) }
    val picker = rememberContactPicker { name, phone ->
        follow(context, name, phone)
        people = Settings.load(context).autoContacts.keys.toList()
        askRelationship = name
    }
    Page {
        Text("מי האנשים החשובים לך?", style = MaterialTheme.typography.headlineSmall)
        Text(
            "נסכם רק את השיחות וההודעות איתם. אפשר להוסיף ולהסיר מתי שרוצים.",
            style = MaterialTheme.typography.bodyLarge,
        )
        people.forEach { name ->
            val relationship = remember(name, askRelationship) { shownRelationship(Profiles.load(context, name)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(name)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium)
                    if (relationship.isNotEmpty()) Text(relationship, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = {
                    Settings.update(context) { it.withContact(name, false) }
                    people = Settings.load(context).autoContacts.keys.toList()
                }) { Icon(Icons.Default.Close, "להסיר את ${Dates.bidi(name)}") }
            }
        }
        OutlinedButton(onClick = picker, Modifier.fillMaxWidth()) { Text("להוסיף מאנשי הקשר") }
        Button(onClick = onNext, enabled = people.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("להמשיך") }
        if (people.isEmpty()) TextButton(onClick = onNext, Modifier.align(Alignment.CenterHorizontally)) { Text("אוסיף אחר כך") }
    }
    askRelationship?.let { RelationshipSheet(it) { askRelationship = null } }
}

/** What the permissions are for, and the button that goes through them.
 *  Each group has its own icon, not an empty circle: testers took the
 *  circles for checkboxes, tapped them, and didn't see the button
 *  (15.10.2026). A group tapped starts the same walk-through. */
@Composable
private fun PermissionsOverview(onNext: () -> Unit) {
    val context = LocalContext.current
    val refresh = rememberRefresh()
    Page {
        Text("כמה אישורים, ואנחנו מוכנים", style = MaterialTheme.typography.headlineSmall)
        Text("אנדרואיד מבקש לאשר כל דבר בנפרד. ״להתחיל״ עובר עליהם אחד אחד, עם הסבר לכל אחד — בערך דקה.", style = MaterialTheme.typography.bodyLarge)
        SETUP_GROUPS.forEach { (title, steps) ->
            val ok = remember(refresh) { steps.all { stepOk(context, it) } }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onNext).padding(vertical = 8.dp),
            ) {
                Icon(groupIcon(steps), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(12.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (ok) Icon(Icons.Default.CheckCircle, "אושר", tint = MaterialTheme.colorScheme.tertiary)
            }
        }
        Button(onClick = onNext, Modifier.fillMaxWidth()) { Text("להתחיל") }
    }
}

private fun groupIcon(steps: List<SetupStep>): ImageVector = when {
    SetupStep.NOTIFICATIONS in steps || SetupStep.ALARMS in steps -> Icons.Default.Notifications
    SetupStep.CALLS in steps -> Icons.Default.Call
    SetupStep.BATTERY in steps -> Icons.Default.BatteryChargingFull
    else -> Icons.Default.Forum
}

@Composable
private fun DonePage(onFinish: () -> Unit) {
    val context = LocalContext.current
    val refresh = rememberRefresh()
    val missing = remember(refresh) {
        SETUP_GROUPS.flatMap { it.second }.filter { !stepOk(context, it) }
    }
    val people = remember { Settings.load(context).autoContacts.keys.toList() }
    var asked by remember { mutableStateOf(Settings.load(context).backfillAsked) }
    var started by remember { mutableStateOf<String?>(null) }
    fun answered() {
        Settings.update(context) { it.copy(backfillAsked = true) }
        asked = true
    }
    Page {
        BigIcon(if (missing.isEmpty()) Icons.Default.CheckCircle else Icons.Default.Favorite, tint = MaterialTheme.colorScheme.primary)
        if (missing.isEmpty()) {
            Text("הכול מוכן!", style = MaterialTheme.typography.headlineSmall)
            Text(
                if (people.isEmpty()) "אחרי שיתווספו אנשים, הסיכומים והתזכורות יופיעו כאן."
                else "מהשיחה או ההודעה הבאה עם ${people.take(3).joinToString(", ") { Dates.bidi(it) }} — הסיכום והתזכורות יופיעו כאן.",
                style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            Text("כמעט מוכן", style = MaterialTheme.typography.headlineSmall)
            Text(
                "חסרים עוד " + Dates.plural(missing.size, "אישור אחד", "2 אישורים", "{n} אישורים") +
                    ". אפשר להשלים מתי שרוצים — נזכיר לך במסך הראשי.",
                style = MaterialTheme.typography.bodyLarge,
            )
            missing.flatMap { it.items }.forEach { Text("• " + it.title, style = MaterialTheme.typography.bodyMedium) }
        }
        // What was said with them before: calls, SMS (CatchUp).
        if (people.isNotEmpty() && !asked) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp)) {
                    CatchUpContent(people, onStarted = { started = it; answered() }, onSkip = ::answered, skipLabel = "לא תודה")
                }
            }
        }
        started?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Button(onClick = onFinish, Modifier.fillMaxWidth()) { Text(if (missing.isEmpty()) "לסיים" else "להמשיך בינתיים") }
    }
}

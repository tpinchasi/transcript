package io.github.tpinchasi.perfectspouse.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import io.github.tpinchasi.perfectspouse.Dates
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.Models
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.NewRecordingJob
import io.github.tpinchasi.perfectspouse.Profiles
import io.github.tpinchasi.perfectspouse.Recorders
import io.github.tpinchasi.perfectspouse.Reminders
import io.github.tpinchasi.perfectspouse.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * First start (the designer's, 17.10.2026): what you get, on an example;
 * then three permissions, by what they're worth: messages (notification
 * access), calls (the recordings, and turning on auto-record), reminders
 * (notifications). Each says why, shows what Android is going to say, and
 * what the app doesn't do; "לא עכשיו" says what's lost and where to turn it
 * on later. Then בקרוב, in its first-time state: choosing people is the next
 * step there, not a page here. The rest (background work, voice messages'
 * folder, linking WhatsApp, earlier SMS) is asked when it's needed.
 */
private val PAGES = listOf("welcome", "messages", "calls", "record", "notify")

private fun prefs(context: Context) = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)

const val PRIVACY = "השיחות, ההודעות והסיכומים לא יוצאים מהטלפון: לא לענן, לא לשרתים, וגם לא אלינו. " +
    "אחרי הכנה חד-פעמית האפליקציה עובדת גם בלי אינטרנט."

fun onUnmeteredNetwork(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}

/** Whether a page has nothing left to ask. */
private fun done(context: Context, page: String): Boolean = when (page) {
    "messages" -> stepOk(context, SetupStep.WHATSAPP)
    "calls" -> stepOk(context, SetupStep.CALLS)
    // Auto-record: only once calls were allowed, and only if it isn't on.
    "record" -> !stepOk(context, SetupStep.CALLS) || stepOk(context, SetupStep.AUTO_RECORD)
    "notify" -> stepOk(context, SetupStep.NOTIFICATIONS)
    else -> false
}

@Composable
fun OnboardingScreen(onFinished: () -> Unit) {
    val context = LocalContext.current
    var page by rememberSaveable { mutableStateOf(prefs(context).getString("page", "welcome")!!.takeIf { it in PAGES } ?: "welcome") }
    fun finish() {
        Settings.update(context) { it.copy(onboarded = true) }
        NewRecordingJob.schedule(context)
        Reminders.rescheduleAll(context)
        prefs(context).edit().remove("page").apply()
        // What the app does on every start, now that it may.
        io.github.tpinchasi.perfectspouse.MainActivity.startBackgroundWork(context)
        onFinished()
    }
    fun next(from: String = page) {
        var i = PAGES.indexOf(from) + 1
        while (i < PAGES.size && done(context, PAGES[i])) i++
        if (i >= PAGES.size) return finish()
        page = PAGES[i]
        prefs(context).edit().putString("page", page).apply()
    }
    fun skip(item: Health.Item) {
        prefs(context).edit().putBoolean("skipped:${item.name}", true).apply()
        next()
    }
    BackHandler(enabled = page != "welcome") {
        val i = PAGES.indexOf(page) - 1
        page = PAGES[i.coerceAtLeast(0)]
    }
    var status by remember { mutableStateOf<Models.Status?>(null) }
    Ticker(1000) { status = withContext(Dispatchers.IO) { Models.status(context) } }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding()) {
        when (page) {
            "welcome" -> Welcome {
                // The download first: it takes longest. Over Wi-Fi only, unless allowed.
                if (!Models.tracked(context)) Models.ensureDownloads(context, onMobileData = Settings.load(context).downloadOnMobileData)
                next()
            }
            "messages" -> MessagesAccess(status, onDone = { next() }, onSkip = { skip(Health.Item.WHATSAPP) })
            "calls" -> CallsAccess(status, onDone = { next() }, onSkip = { skip(Health.Item.RECORDINGS) })
            "record" -> AutoRecord(status, onDone = { next() })
            "notify" -> NotifyAccess(status, onDone = { next() }, onSkip = { skip(Health.Item.NOTIFICATIONS) })
        }
    }
}

/** A first-start page: scrolls, its buttons at the bottom. */
@Composable
private fun Page(buttons: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp), content = content)
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 16.dp), content = buttons)
    }
}

@Composable
private fun Welcome(onStart: () -> Unit) = Page(buttons = {
    Text(
        "כדי שהכול יקרה בטלפון, נבצע הורדה חד-פעמית של כ-5 ג׳יגה למכשיר, ברקע ובחיבור ל-Wi-Fi",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
    )
    PrimaryButton("בואו נתחיל", onStart)
}) {
    Spacer(Modifier.height(24.dp))
    Text("לדעת בדיוק מה קורה ומתי", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold))
    Text(
        "EasyLife אוספת אירועים ומשימות משיחות, וואטסאפ והודעות SMS, מכניסה ליומן ומזכירה לך בזמן.",
        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp),
    )
    val tomorrow = LocalDate.now().plusDays(1)
    WhiteCard(Modifier.fillMaxWidth().padding(top = 22.dp)) {
        Message("מ", "מיכל · וואטסאפ", "תקנה חלב בדרך הביתה, ואל תשכח שמחר אסיפת הורים ב-7")
        Arrow()
        ExampleTask("לקנות חלב", "היום, בדרך הביתה")
        Hairline()
        ExampleEvent(weekdayLetter(tomorrow), tomorrow.dayOfMonth, "אסיפת הורים", "מחר, 19:00")
    }
    Benefit(Icons.Default.Checklist, "בלי מאמץ", "אוספים ומרכזים במקומך את כל מה שצריך במקום אחד", Modifier.padding(top = 22.dp))
    Benefit(Icons.Default.Notifications, "בלי לשכוח", "נשלח לך תזכורות בזמן", Modifier.padding(top = 14.dp))
    Benefit(Icons.Default.Lock, "רק מי שתבחר, ורק בטלפון", "בוחרים אנשי קשר רלוונטיים למעקב. כל המידע האישי שלך נשאר במכשיר ולא עובר לצד שלישי", Modifier.padding(top = 14.dp))
}

@Composable
private fun Benefit(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(20.dp).padding(top = 2.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
            Text(body, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A message, as it came in (the examples). */
@Composable
private fun Message(initial: String, from: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(30.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Text(initial, style = MaterialTheme.typography.labelMedium)
        }
        Column(Modifier.weight(1f)) {
            Text(from, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                modifier = Modifier.padding(top = 4.dp).background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(4.dp, 14.dp, 14.dp, 14.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
            )
        }
    }
}

@Composable
private fun Arrow() = Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
    Icon(Icons.Default.ArrowDownward, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
}

@Composable
private fun ExampleTask(what: String, time: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(34.dp), contentAlignment = Alignment.Center) { TickBox(false) }
        Spacer(Modifier.width(12.dp))
        Text(what, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(time, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ExampleEvent(weekday: String, day: Int, what: String, time: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(weekday, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(day.toString(), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
        }
        Spacer(Modifier.width(12.dp))
        Text(what, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(time, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The top of each permission page: which of three, and the download's progress. */
@Composable
private fun Download(status: Models.Status?, n: Int = 0) {
    Row(Modifier.fillMaxWidth()) {
        if (n > 0) Text("$n מתוך 3", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        DownloadText(status)
    }
}

@Composable
private fun DownloadText(status: Models.Status?) {
    val s = status ?: return
    if (s.ready) return
    Text(
        when {
            s.missingBytes > 0 -> "אין מספיק מקום להורדה"
            s.waitingForWifi -> "ההורדה ממתינה ל-Wi-Fi"
            s.waitingForNetwork -> "ההורדה ממתינה לאינטרנט"
            else -> "ההורדה: ${(s.fraction * 100).toInt()}%"
        },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * One permission (the designer's template): which of three, what for, an
 * example of what it brings, what Android is going to say, and what the app
 * won't do; "לאפשר" and "לא עכשיו".
 */
@Composable
private fun PermissionPage(
    status: Models.Status?,
    n: Int, label: String, title: String, body: String,
    example: @Composable ColumnScope.() -> Unit,
    android: List<String>, after: String?, promise: String?,
    allow: String = "לאפשר",
    inFlow: Boolean = true,
    onAllow: () -> Unit, onLater: () -> Unit,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
) = Page(buttons = {
    promise?.let { Text(it, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), modifier = Modifier.padding(bottom = 10.dp)) }
    PrimaryButton(allow, onAllow)
    QuietButton("לא עכשיו", onLater)
}) {
    Download(status, if (inFlow) n else 0)
    Text(if (inFlow) "שלב $n מתוך 3 · $label" else label, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 18.dp))
    Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold), modifier = Modifier.padding(top = 6.dp))
    Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
    WhiteCard(Modifier.fillMaxWidth().padding(top = 18.dp), content = example)
    Text(
        "בלחיצה על ׳$allow׳ תוצג לך ההתראה:",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 20.dp),
    )
    android.forEach { said ->
        Text(
            "״$said״", style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
    after?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)) }
    extra?.invoke(this)
}

/** "לא עכשיו": what's lost without it, and where it's turned on later. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotNowSheet(lost: String, onAllow: () -> Unit, onSkip: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
            Text(lost, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            LaterNote("אפשר לאפשר גישה גם בהמשך, דרך: הגדרות ← הרשאות.")
            Spacer(Modifier.height(20.dp))
            PrimaryButton("לאפשר גישה", onAllow)
            QuietButton("להמשיך בלי", onSkip)
        }
    }
}

/** Permission 1: notification access (WhatsApp, SMS, Gmail). */
@Composable
internal fun MessagesAccess(status: Models.Status?, onDone: () -> Unit, onSkip: () -> Unit, inFlow: Boolean = true) {
    val context = LocalContext.current
    var later by remember { mutableStateOf(false) }
    var tried by rememberSaveable { mutableStateOf(false) }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (stepOk(context, SetupStep.WHATSAPP)) onDone() else tried = true
    }
    fun allow() {
        later = false
        try {
            settings.launch(Health.settingsIntent(context, Health.Item.WHATSAPP)!!)
        } catch (e: ActivityNotFoundException) {
            runCatching { settings.launch(Health.appDetailsIntent(context)) }
        }
    }
    PermissionPage(
        status, 1, "וואטסאפ, SMS, מייל", "לאסוף התראות חשובות",
        "כדי שנוכל לאסוף משימות ואירועים חשובים, נצטרך גישה לאפליקציות ששולחות לך התראות לנייד. " +
            "אנחנו ננטר התראות רלוונטיות מאנשי קשר, קבוצות ומיילים שבחרת ונהפוך אותן למשימה/תזכורת.",
        example = {
            Message("מ", "מיכל · וואטסאפ", "תקנה חלב בדרך הביתה")
            Arrow()
            ExampleTask("לקנות חלב", "היום, 18:45")
        },
        android = listOf("EasyLife תוכל לקרוא את כל ההתראות, כולל מידע אישי כמו שמות של אנשי קשר וטקסט של הודעות."),
        after = "במסך שייפתח יש להפעיל את EasyLife ולחזור לכאן.",
        promise = "לא נשלח כלום בשמך, וההודעות שאותן ננטר יישארו במצב ׳לא נקרא׳.",
        inFlow = inFlow, onAllow = ::allow, onLater = { later = true },
        extra = if (tried) ({ Spacer(Modifier.height(12.dp)); RestrictedHelpCard { runCatching { context.startActivity(Health.appDetailsIntent(context)) } } }) else null,
    )
    if (later) NotNowSheet(
        "לא נוכל לאסוף משימות ואירועים מהודעות וואטסאפ, SMS ואפליקציות נוספות ששולחות לך התראות.",
        onAllow = ::allow, onSkip = { later = false; onSkip() }, onDismiss = { later = false },
    )
}

/** Permission 2: call recordings and the phone's state; on Google's Phone app, only its state. */
@Composable
internal fun CallsAccess(status: Models.Status?, onDone: () -> Unit, onSkip: () -> Unit, inFlow: Boolean = true) {
    val context = LocalContext.current
    val google = remember { Recorders.kind(context) == Recorders.Kind.GOOGLE }
    var later by remember { mutableStateOf(false) }
    val asked = if (google) arrayOf(Manifest.permission.READ_PHONE_STATE) else arrayOf(Health.AUDIO_PERMISSION, Manifest.permission.READ_PHONE_STATE)
    var forGood by remember { mutableStateOf(false) }
    var askedAt by remember { mutableStateOf(0L) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        when {
            stepOk(context, SetupStep.CALLS) -> onDone()
            refusedWithoutAsking(askedAt, result.values) -> forGood = true
            else -> later = true
        }
    }
    fun allow() {
        later = false
        askedAt = android.os.SystemClock.elapsedRealtime()
        permissions.launch(asked)
    }
    PermissionPage(
        status, 2, "הקלטת השיחות", "להפיק את המקסימום משיחות",
        if (google) "הרבה בקשות נאמרות בשיחות טלפון. בטלפון הזה ההקלטות נשמרות באפליקציית הטלפון של Google, ושולחים לנו אותן בכמה לחיצות. " +
            "כדי לדעת מתי הייתה כל שיחה ועם מי, צריך לדעת מתי שיחות מתחילות ונגמרות."
        else "הרבה בקשות ומשימות נאמרות בשיחות טלפון. אנחנו נסכם כל שיחה עם אנשי קשר שבחרת ונפיק ממנה משימות ותזכורות שעלו בה.",
        example = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).background(MaterialTheme.colorScheme.tertiaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Call, null, Modifier.size(15.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text("שיחה עם אמא", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                Text("היום · 6 דק׳", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Arrow()
            val friday = LocalDate.now().let { d -> d.plusDays(((5 - d.dayOfWeek.value + 7) % 7).toLong().let { if (it == 0L) 7L else it }) }
            ExampleEvent(weekdayLetter(friday), friday.dayOfMonth, "ארוחת ערב אצל אמא", "19:30")
            Hairline()
            ExampleTask("להתקשר לדודה מלכה", "")
        },
        android = if (google) listOf("לאפשר ל-EasyLife לבצע ולנהל שיחות טלפון?")
        else listOf("לאפשר ל-EasyLife גישה למוזיקה ולאודיו במכשיר הזה?", "לאפשר ל-EasyLife לבצע ולנהל שיחות טלפון?"),
        after = if (google) "אנחנו רק יודעים מתי שיחה מתחילה ונגמרת: לא מתקשרים, לא מנתקים ולא רואים מספרים."
        else "ההקלטות נשמרות כקובצי אודיו במכשיר שלך. כדי להקליט שיחות צריך להפעיל את אפשרות הקלטת השיחות בהגדרות המכשיר",
        promise = if (google) "נסכם רק שיחות ששולחים לנו. הכול נשאר בטלפון." else "נתמלל רק שיחות עם אנשי הקשר שבחרת. ההקלטות נשמרות רק על המכשיר שלך",
        inFlow = inFlow, onAllow = ::allow, onLater = { later = true },
    )
    if (later) NotNowSheet(
        "לא נוכל לסכם שיחות מאנשי קשר שבחרת ולאסוף מהן אירועים ומשימות.",
        onAllow = ::allow, onSkip = { later = false; onSkip() }, onDismiss = { later = false },
    )
    if (forGood) ForGoodSheet(
        if (google) "״טלפון״" else "״מוזיקה ואודיו״ ו״טלפון״",
        onDismiss = { forGood = false },
    )
}

/** Still permission 2: the Phone app's own auto-record (or, on Google's, how to share). */
@Composable
internal fun AutoRecord(status: Models.Status?, onDone: () -> Unit, inFlow: Boolean = true) {
    val context = LocalContext.current
    val kind = remember { Recorders.kind(context) }
    val c = remember { copyFor(SetupStep.AUTO_RECORD, "", kind) }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (stepOk(context, SetupStep.AUTO_RECORD)) onDone()
    }
    Page(buttons = {
        PrimaryButton("לפתוח את הגדרות השיחות", {
            try {
                settings.launch(Health.callSettingsIntent())
            } catch (e: ActivityNotFoundException) {
                runCatching { context.startActivity(Intent(Intent.ACTION_DIAL)) }
            }
        })
        // Samsung's switch is read on coming back; elsewhere, the user says so.
        if (Health.autoRecord(context) == null) QuietButton(if (kind == Recorders.Kind.GOOGLE) "הבנתי" else "הפעלתי", {
            prefs(context).edit().putBoolean("autoRecordConfirmed", true).apply()
            Health.callRecorded(context)
            onDone()
        })
        QuietButton("לא עכשיו", onDone)
    }) {
        Download(status, if (inFlow) 2 else 0)
        Text(if (inFlow) "שלב 2 מתוך 3 · הקלטת השיחות" else "הקלטת השיחות", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 18.dp))
        Text(c.title, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold), modifier = Modifier.padding(top = 6.dp))
        Text(c.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
        c.note?.let {
            Text(
                it, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 16.dp).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(14.dp),
            )
        }
    }
}

/** Permission 3: notifications, to remind. */
@Composable
internal fun NotifyAccess(status: Models.Status?, onDone: () -> Unit, onSkip: () -> Unit, inFlow: Boolean = true) {
    val context = LocalContext.current
    var later by remember { mutableStateOf(false) }
    var forGood by remember { mutableStateOf(false) }
    var askedAt by remember { mutableStateOf(0L) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        when {
            ok || stepOk(context, SetupStep.NOTIFICATIONS) -> onDone()
            refusedWithoutAsking(askedAt, listOf(ok)) -> forGood = true
            else -> later = true
        }
    }
    fun allow() {
        later = false
        askedAt = android.os.SystemClock.elapsedRealtime()
        // Before Android 13 there's no question: notifications are on, unless turned off in settings.
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else runCatching { context.startActivity(Health.settingsIntent(context, Health.Item.NOTIFICATIONS)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    PermissionPage(
        status, 3, "שליחת התראות", "לקבל תזכורת בדיוק בזמן",
        "אנחנו נקפיץ לך תזכורת על אירועים קרובים, כדי ששום דבר לא ייפול בין הכיסאות",
        example = {
            NotificationExample("18:45", "לקנות חלב בדרך הביתה", "מיכל ביקשה בוואטסאפ")
            Spacer(Modifier.height(8.dp))
            NotificationExample("אתמול, 20:00", "אסיפת הורים", "שישי, 19:00, בבית הספר")
        },
        android = listOf("לאפשר ל-EasyLife לשלוח לך התראות?"),
        after = null,
        promise = null,
        inFlow = inFlow, onAllow = ::allow, onLater = { later = true },
    )
    if (later) NotNowSheet(
        "לא נוכל לשלוח לך התראות על אירועים ומשימות שמופיעים באפליקציה.",
        onAllow = ::allow, onSkip = { later = false; onSkip() }, onDismiss = { later = false },
    )
    if (forGood) ForGoodSheet("״התראות״", onDismiss = { forGood = false })
}

/**
 * A refusal that came back at once: Android didn't show its question, as
 * after two refusals; only its settings can change it now. Asked first in
 * every case: a question dismissed (back, a tap outside) isn't a refusal,
 * and deciding "for good" before asking sent people to the settings page
 * where Android would have asked (17.10.2026).
 */
fun refusedWithoutAsking(askedAt: Long, granted: Collection<Boolean>): Boolean =
    granted.any { !it } && android.os.SystemClock.elapsedRealtime() - askedAt < 500

/** Refused for good: where to turn it on, with the button there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ForGoodSheet(what: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
            Text(
                "אנדרואיד כבר לא שואל על זה, כי סירבת לו קודם. אפשר לאפשר בהגדרות הטלפון: אפליקציות ← EasyLife ← הרשאות ← $what.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            PrimaryButton("לפתוח את ההגדרות", {
                onDismiss()
                runCatching { context.startActivity(Health.appDetailsIntent(context)) }
            })
            QuietButton("לא עכשיו", onDismiss)
        }
    }
}

@Composable
private fun NotificationExample(time: String, title: String, text: String) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(16.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(5.dp)))
            Spacer(Modifier.width(6.dp))
            Text("EasyLife", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 4.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Android 13+ blocks notification access for apps installed from a file. */
@Composable
private fun RestrictedHelpCard(onOpenApp: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(14.dp)) {
        Text("המתג אפור, או הופיעה הודעה ״הגדרה מוגבלת״?", style = MaterialTheme.typography.titleSmall)
        Text(
            "אנדרואיד חוסם את זה באפליקציות שהותקנו מקובץ. כך משחררים:\n1. ״לפתוח את פרטי האפליקציה״\n2. ⋮ למעלה ← ״לאפשר הגדרות מוגבלות״\n" +
                "3. לאשר בטביעת אצבע או בקוד\n4. לחזור לכאן ולנסות שוב",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            "לפתוח את פרטי האפליקציה", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp).clickable(onClick = onOpenApp),
        )
    }
}

/**
 * "מי חשוב לך?" (the designer's OnbPeople): from בקרוב's first-time card.
 * The people and WhatsApp groups to follow, who each is, and the user's own
 * name (for the summaries: "תומר" rather than "דובר 1").
 */
@Composable
fun ChoosePeopleScreen() {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    val people by loaded(refresh, emptyList<String>()) { Settings.load(context).autoContacts.keys.toList() }
    var adding by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(MyVoice.load(context).name) }
    var hasVoice by remember { mutableStateOf(MyVoice.load(context).hasVoice) }
    var recording by remember { mutableStateOf(false) }
    fun save() {
        if (name.isNotBlank() && name.trim() != MyVoice.load(context).name) MyVoice.setName(context, name.trim())
    }
    // Kept as it's typed: it was saved only by "להמשיך", and leaving by
    // "חזרה" lost it (17.10.2026).
    LaunchedEffect(name) {
        kotlinx.coroutines.delay(400)
        withContext(Dispatchers.IO) { save() }
    }
    BackScreen("מי חשוב לך?") { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                Text(
                    "נקרא רק את השיחות וההודעות עם מי שתבחר. אפשר להוסיף ולהסיר מתי שרוצים.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                )
                people.forEach { p ->
                    val relationship = remember(p, refresh) { shownRelationship(Profiles.load(context, p)) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(p, size = 36, group = io.github.tpinchasi.perfectspouse.Chats.isGroup(context, p))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp))
                            if (relationship.isNotEmpty()) Text(relationship, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = {
                            Settings.update(context) { it.withContact(p, false) }
                            Jobs.changes.value++
                        }) { Icon(Icons.Default.Close, "להסיר את ${Dates.bidi(p)}", tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(16.dp)) }
                    }
                    Hairline()
                }
                Text(
                    "+ להוסיף מאנשי הקשר", style = MaterialTheme.typography.bodyMedium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(top = 14.dp).fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                        .clickable { adding = true }.padding(13.dp),
                )
                Text(
                    "אנשי הקשר עצמם נשארים סגורים בפנינו: רואים רק את מי שבחרת.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp),
                )
                OutlinedTextField(
                    name, { name = it }, Modifier.fillMaxWidth().padding(top = 24.dp), singleLine = true,
                    label = { Text("ואיך קוראים לך?") },
                    supportingText = { Text("כדי שבסיכומים יופיע השם שלך, ולא ״דובר 1״.") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                )
                // The voice too, here: it was offered only in Settings, or on
                // בקרוב after a call with a "דובר 1" (17.10.2026).
                if (name.isNotBlank()) WhiteCard(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    if (hasVoice) Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("הקול שלך נשמר. בשיחות יופיע ${Dates.bidi(name.trim())}.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text("ולזהות את הקול שלך?", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "הקלטה של 30 שניות, ובסיכומי השיחות יופיע ${Dates.bidi(name.trim())} במקום ״דובר 1״. ההקלטה נשארת בטלפון.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                        )
                        Text(
                            "להקליט", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(top = 4.dp).clickable { save(); recording = true }.padding(vertical = 8.dp),
                        )
                    }
                }
            }
            Box(Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
                PrimaryButton("להמשיך", {
                    save()
                    nav.back()
                }, enabled = people.isNotEmpty())
            }
        }
    }
    if (adding) AddPersonFlow { adding = false; Jobs.changes.value++ }
    if (recording) VoiceRecordDialog {
        recording = false
        hasVoice = MyVoice.load(context).hasVoice
    }
}

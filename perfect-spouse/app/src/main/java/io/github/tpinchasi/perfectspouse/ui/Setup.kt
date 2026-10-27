package io.github.tpinchasi.perfectspouse.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlarmOn
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.Recorders
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.WhatsAppLink
import kotlinx.coroutines.delay

/** The things the app needs from the phone, one screen each, in the order
 *  first-run setup asks for them. */
enum class SetupStep(val items: List<Health.Item>) {
    NOTIFICATIONS(listOf(Health.Item.NOTIFICATIONS)),
    ALARMS(listOf(Health.Item.ALARMS)),
    CALLS(listOf(Health.Item.RECORDINGS, Health.Item.CALL_START)),
    AUTO_RECORD(listOf(Health.Item.AUTO_RECORD)),
    WHATSAPP(listOf(Health.Item.WHATSAPP)),
    WHATSAPP_LINK(listOf(Health.Item.WHATSAPP_LINK)),
    SMS(listOf(Health.Item.SMS)),
    FILES(listOf(Health.Item.FILES)),
    BATTERY(listOf(Health.Item.BATTERY));

    /** In this version of the app (Health.applies). */
    val available: Boolean get() = items.all { Health.applies(it) }

    companion object {
        fun of(item: Health.Item): SetupStep = entries.first { item in it.items }
    }
}

/** The groups on the permissions overview, as the user thinks of them. */
val SETUP_GROUPS = listOf(
    "תזכורות" to listOf(SetupStep.NOTIFICATIONS, SetupStep.ALARMS),
    "שיחות" to listOf(SetupStep.CALLS, SetupStep.AUTO_RECORD),
    "הודעות וואטסאפ, SMS ומייל" to listOf(SetupStep.WHATSAPP, SetupStep.WHATSAPP_LINK, SetupStep.SMS, SetupStep.FILES),
    "עבודה ברקע" to listOf(SetupStep.BATTERY),
).map { (title, steps) -> title to steps.filter { it.available } }

/** Whether a step is done: granted; auto-record, on in Samsung's Phone app
 *  (Health.autoRecord), or where that can't be read, the user said so or
 *  recordings are turning up. Linking WhatsApp is up to the user: done once
 *  linked, or declined. */
fun stepOk(context: android.content.Context, step: SetupStep): Boolean = when (step) {
    SetupStep.AUTO_RECORD -> Health.ok(context, Health.Item.AUTO_RECORD) && (
        Health.autoRecord(context) == true || Health.autoRecord(context) == null &&
            (Health.recordingsSeenRecently(context) || context.getSharedPreferences("onboarding", 0).getBoolean("autoRecordConfirmed", false))
        )
    SetupStep.WHATSAPP_LINK -> WhatsAppLink.problem(context) == null && (WhatsAppLink.linked(context) || WhatsAppLink.declined(context))
    else -> step.items.all { Health.ok(context, it) }
}

/**
 * One setup step: what it's for, in plain words; what Android is going to
 * say (its wording is scary: "make and manage phone calls"); the button.
 * Checked again whenever the user comes back from Android's settings; once
 * it's done, a check mark, and on to the next after a moment.
 */
/** `firstRun`: in first-run setup, not from "לתקן". */
@Composable
fun SetupStepScreen(step: SetupStep, people: List<String>, onDone: () -> Unit, onSkip: () -> Unit, skipLabel: String = "לא עכשיו", firstRun: Boolean = false) {
    if (step == SetupStep.WHATSAPP_LINK) {
        LinkWhatsAppStep(onDone, onSkip, skipLabel, chooseFirst = firstRun)
        return
    }
    val context = LocalContext.current
    val refresh = rememberRefresh()
    var tick by remember { mutableStateOf(0) }
    val ok = remember(refresh, tick, step) { stepOk(context, step) }
    // A runtime permission refused for good: only Android's settings can change it.
    var deniedForGood by rememberSaveable(step) { mutableStateOf(false) }
    var denied by rememberSaveable(step) { mutableStateOf(false) }
    // Came back from the notification-access screen without it: the switch
    // may have been blocked ("restricted setting", for apps installed from a file).
    var triedListener by rememberSaveable(step) { mutableStateOf(false) }

    // When the request went out: a refusal back at once came without Android's question (refusedWithoutAsking).
    var askedAt by remember { mutableStateOf(0L) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        tick++
        val refused = result.filterValues { !it }.keys
        denied = refused.isNotEmpty()
        deniedForGood = refusedWithoutAsking(askedAt, result.values)
    }
    fun ask(asked: Array<String>) {
        askedAt = android.os.SystemClock.elapsedRealtime()
        permissions.launch(asked)
    }
    val settingsScreen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        tick++
        if (step == SetupStep.WHATSAPP) triedListener = true
        // Back from Android's settings without it: say what that means.
        denied = !stepOk(context, step)
    }
    // Google Play's version: WhatsApp's media folder, picked (WhatsAppFolder).
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        tick++
        denied = !io.github.tpinchasi.perfectspouse.WhatsAppFolder.picked(context, r.data?.data)
    }
    fun open(intent: Intent?) {
        intent ?: return
        try {
            settingsScreen.launch(intent)
        } catch (e: ActivityNotFoundException) {
            runCatching { settingsScreen.launch(Health.appDetailsIntent(context)) }
        }
    }

    LaunchedEffect(ok) {
        if (ok) {
            delay(600)
            onDone()
        }
    }

    val names = people.take(2).joinToString(" ועם ") { io.github.tpinchasi.perfectspouse.Dates.bidi(it) }
    val recorder = remember { Recorders.kind(context) }
    val c = copyFor(step, names, recorder)
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        BigIcon(c.icon)
        Text(c.title, style = MaterialTheme.typography.headlineSmall)
        Text(c.body, style = MaterialTheme.typography.bodyLarge)
        c.note?.let {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Text(it, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        // Recordings turn up, and no call went unrecorded lately: it seems on.
        if (step == SetupStep.AUTO_RECORD && !ok && Health.autoRecord(context) == null && Health.ok(context, Health.Item.AUTO_RECORD) &&
            Health.recordingsSeenRecently(context)
        ) {
            Text("נראה שזה כבר פועל", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.titleSmall)
        }
        if (ok) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.tertiary)
                Spacer(Modifier.width(8.dp))
                Text("אושר", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary)
            }
            return@Column
        }
        if (denied && c.denied != null) Text(c.denied, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)

        when {
            deniedForGood -> {
                Text("כדי לשנות את זה: הגדרות הטלפון ← אפליקציות ← IFocus ← הרשאות", style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { open(Health.appDetailsIntent(context)) }, Modifier.fillMaxWidth()) { Text("לפתוח את ההגדרות") }
            }
            step == SetupStep.NOTIFICATIONS -> Button(onClick = {
                if (Build.VERSION.SDK_INT >= 33 && !denied) ask(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                else open(Health.settingsIntent(context, Health.Item.NOTIFICATIONS))
            }, Modifier.fillMaxWidth()) { Text(if (denied) "לנסות שוב" else "לאפשר") }
            step == SetupStep.FILES && io.github.tpinchasi.perfectspouse.BuildConfig.PLAY -> Button(onClick = {
                folder.launch(io.github.tpinchasi.perfectspouse.WhatsAppFolder.pickIntent())
            }, Modifier.fillMaxWidth()) { Text(if (denied) "לנסות שוב" else "מתן גישה לתיקייה") }
            step == SetupStep.SMS -> Button(onClick = {
                ask(arrayOf(Manifest.permission.READ_SMS))
            }, Modifier.fillMaxWidth()) { Text(if (denied) "לנסות שוב" else "לאפשר") }
            step == SetupStep.CALLS -> Button(onClick = {
                // Google's Phone app: recordings come shared, not from the phone's audio.
                ask(
                    if (recorder == Recorders.Kind.GOOGLE) arrayOf(Manifest.permission.READ_PHONE_STATE)
                    else arrayOf(Health.AUDIO_PERMISSION, Manifest.permission.READ_PHONE_STATE),
                )
            }, Modifier.fillMaxWidth()) { Text(if (denied) "לנסות שוב" else "לאפשר") }
            step == SetupStep.AUTO_RECORD -> {
                Button(onClick = {
                    try {
                        context.startActivity(Health.callSettingsIntent())
                    } catch (e: ActivityNotFoundException) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_DIAL)) }
                    }
                }, Modifier.fillMaxWidth()) { Text("לפתוח את הגדרות השיחות") }
                // Samsung's switch is read on coming back; elsewhere, the user says so.
                if (Health.autoRecord(context) == null) OutlinedButton(onClick = {
                    context.getSharedPreferences("onboarding", 0).edit().putBoolean("autoRecordConfirmed", true).apply()
                    Health.callRecorded(context)  // the next unrecorded call will say so again
                    tick++
                }, Modifier.fillMaxWidth()) { Text(if (recorder == Recorders.Kind.GOOGLE) "הבנתי" else "הפעלתי") }
            }
            step == SetupStep.WHATSAPP -> {
                Button(onClick = { open(Health.settingsIntent(context, Health.Item.WHATSAPP)) }, Modifier.fillMaxWidth()) {
                    Text(if (triedListener) "לנסות שוב" else "לאפשר")
                }
                if (triedListener) RestrictedHelp { open(Health.appDetailsIntent(context)) }
            }
            else -> Button(onClick = { open(Health.settingsIntent(context, step.items.first())) }, Modifier.fillMaxWidth()) {
                // Round 3 (27.10.2026: L11): working in the background is "אישור".
                Text(if (step == SetupStep.BATTERY) "אישור" else "לאפשר")
            }
        }
        TextButton(onClick = onSkip, Modifier.align(Alignment.CenterHorizontally)) {
            Text(if (step == SetupStep.AUTO_RECORD) "לא עכשיו" else skipLabel)
        }
    }
}

/** Android 13+ blocks notification access for apps installed from a file,
 *  until it's allowed on the app's page (the ⋮ menu appears only after the
 *  user tried the switch once). */
@Composable
private fun RestrictedHelp(onOpenApp: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("המתג אפור, או הופיעה הודעה ״הגדרה מוגבלת״?", style = MaterialTheme.typography.titleSmall)
            Text(
                "אנדרואיד חוסם את זה באפליקציות שהותקנו מקובץ. כך משחררים:\n" +
                    "1. ״לפתוח את פרטי האפליקציה״\n" +
                    "2. ⋮ למעלה ← ״לאפשר הגדרות מוגבלות״\n" +
                    "3. לאשר בטביעת אצבע או בקוד\n" +
                    "4. לחזור לכאן ולנסות שוב",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(onClick = onOpenApp) { Text("לפתוח את פרטי האפליקציה") }
        }
    }
}

internal data class StepCopy(val icon: ImageVector, val title: String, val body: String, val note: String? = null, val denied: String? = null)

internal fun copyFor(step: SetupStep, names: String, recorder: Recorders.Kind = Recorders.Kind.SAMSUNG): StepCopy = when (step) {
    SetupStep.NOTIFICATIONS -> StepCopy(
        Icons.Default.NotificationsActive, "תזכורות בזמן",
        "כדי שנוכל להזכיר לך מה שביקשו ממך, צריך לאפשר התראות.",
        denied = "בלי התראות לא נוכל להזכיר לך כלום. אפשר לאפשר בכל רגע.",
    )
    SetupStep.ALARMS -> StepCopy(
        Icons.Default.AlarmOn, "תזכורות בזמן שהגדרת",
        "בלי זה תזכורות עלולות להגיע באיחור של כמה דקות. במסך שייפתח: להפעיל את המתג ולחזור לכאן.",
        denied = "התזכורות עלולות להגיע באיחור של כמה דקות.",
    )
    SetupStep.CALLS -> if (recorder == Recorders.Kind.GOOGLE) StepCopy(
        Icons.Default.Call, "סיכומי שיחות",
        "כששולחים לנו הקלטה של שיחה" + (if (names.isNotEmpty()) " עם $names" else "") +
            ", נוכל לדעת בלי לשאול מתי הייתה השיחה ועם מי — אם נדע מתי שיחות מתחילות ונגמרות.",
        note = "אנדרואיד ישאל על ״ביצוע וניהול של שיחות טלפון״ — אנחנו רק יודעים מתי שיחה מתחילה ונגמרת; לא מתקשרים, לא מנתקים " +
            "ולא רואים מספרים.",
        denied = "בלי זה נשאל על כל הקלטה מתי הייתה השיחה.",
    ) else StepCopy(
        Icons.Default.Call, "סיכומי שיחות",
        "כדי לסכם את השיחות" + (if (names.isNotEmpty()) " עם $names" else "") +
            ", צריך גישה להקלטות השיחות ולדעת מתי שיחה מתחילה — כך הסיכום מוכן כדקה אחרי שמנתקים.",
        note = "אנדרואיד ישאל על ״ביצוע וניהול של שיחות טלפון״ — אנחנו רק יודעים מתי שיחה מתחילה ונגמרת; לא מתקשרים, לא מנתקים " +
            "ולא רואים מספרים. ועל ״מוזיקה ואודיו״ — שם נשמרות הקלטות השיחות.",
        denied = "בלי זה לא נוכל לסכם שיחות.",
    )
    // Which Phone app records (Recorders): Samsung's and other makers' own
    // save into a folder the app reads; Google's keeps them to itself.
    SetupStep.AUTO_RECORD -> when (recorder) {
        Recorders.Kind.SAMSUNG -> StepCopy(
            Icons.Default.FiberManualRecord, "להפעיל הקלטה אוטומטית של שיחות",
            "את ההקלטה עושה אפליקציית הטלפון של סמסונג. צריך להפעיל את זה פעם אחת:",
            note = "1. לפתוח את הגדרות השיחות (בכפתור כאן למטה)\n2. ״הקלטת שיחות״\n3. להפעיל ״הקלטה אוטומטית של שיחות״ ולבחור ״כל השיחות״",
        )
        Recorders.Kind.OWN -> StepCopy(
            Icons.Default.FiberManualRecord, "להפעיל הקלטה אוטומטית של שיחות",
            "את ההקלטה עושה אפליקציית הטלפון של ${Recorders.maker()}. צריך להפעיל את זה פעם אחת:",
            note = Recorders.howTo(),
        )
        Recorders.Kind.GOOGLE -> StepCopy(
            Icons.Default.FiberManualRecord, "לשלוח לנו הקלטות של שיחות",
            "בטלפון הזה מקליטה אפליקציית הטלפון של Google, והיא שומרת את ההקלטות אצלה: אף אפליקציה אחרת לא יכולה לקרוא אותן. " +
                "אז שיחה שרוצים לסכם — שולחים לנו אותה, בכמה לחיצות.",
            note = "פעם אחת: בהגדרות השיחות (בכפתור כאן למטה) ← ״הקלטת שיחות״ ← ״להקליט תמיד״, ולבחור את האנשים. " +
                "(אם אין שם הקלטת שיחות, היא לא זמינה בטלפון הזה. כשמקליטים, שני הצדדים שומעים הודעה על כך.)\n\n" +
                "אחרי שיחה: באפליקציית הטלפון, לפתוח את השיחה ← ▶ ← שיתוף ← IFocus.",
        )
    }
    SetupStep.WHATSAPP -> StepCopy(
        Icons.Default.Forum, "סיכומי וואטסאפ, SMS ומייל",
        "וואטסאפ לא מאפשר לאפליקציות לקרוא צ׳אטים, אז אנחנו שומרים הודעות מההתראות: מהאנשים שבחרת, " +
            "ותורים, תשלומים ומועדים מהודעות SMS וממיילים ב-Gmail של קופת החולים, הבנק או העירייה.",
        note = "אנדרואיד יזהיר שהאפליקציה תוכל לקרוא את כל ההתראות. נשמרות ומסוכמות רק הודעות מהאנשים שבחרת, ותורים ומועדים משירותים; מאחרים לא נשמר כלום, " +
            "חוץ מהשם (כדי להציע אותו כשמוסיפים מישהו). מהתראה של שיחת טלפון נשמר רק עם מי השיחה, אם זה מישהו שבחרת. " +
            "שום דבר לא יוצא מהטלפון. " +
            "במסך שייפתח: לבחור ב-IFocus ולהפעיל.",
        denied = "בלי זה לא נוכל לסכם הודעות מוואטסאפ, SMS ומייל.",
    )
    // Its own screen (LinkWhatsAppStep).
    SetupStep.WHATSAPP_LINK -> StepCopy(Icons.Default.Forum, "לחבר את וואטסאפ", "")
    SetupStep.SMS -> StepCopy(
        Icons.Default.Sms, "הודעות SMS קודמות",
        "כשמוסיפים מישהו, אפשר להביא גם את מה שכבר שלח ב-SMS — למשל תור שנקבע לפני שבוע. בשביל זה צריך אישור לקרוא הודעות SMS.",
        note = "אנדרואיד ישאל על ״שליחה וצפייה בהודעות SMS״. אנחנו רק קוראים, לא שולחים — ורק כשמבקשים להביא הודעות של מישהו.",
        denied = "בלי זה נביא רק הודעות SMS מהחודש האחרון שהגיעו כהתראה.",
    )
    SetupStep.FILES -> if (io.github.tpinchasi.perfectspouse.BuildConfig.PLAY) StepCopy(
        // The designer's words (UX review round 3, 27.10.2026: L10).
        Icons.Default.Folder, "הודעות קוליות ותמונות",
        "וואטסאפ שומר הודעות קוליות, תמונות ומסמכים בתיקייה שלו. כדי לנטר אותם, צריך לתת לנו גישה לתיקייה.",
        note = "במסך שייפתח, בתיקייה Media של וואטסאפ: צריך ללחוץ ״שימוש בתיקייה הזו״ ואז ״אישור״.",
        denied = "זו לא התיקייה של וואטסאפ. לבחור את Android ← media ← com.whatsapp ← WhatsApp ← Media.",
    ) else StepCopy(
        Icons.Default.Folder, "הודעות קוליות ותמונות",
        "וואטסאפ שומר הודעות קוליות, תמונות ומסמכים כקבצים. כדי לנטר אותם, צריך לתת לנו ״גישה לכל הקבצים״.",
        note = "במסך שייפתח: להפעיל את המתג ולחזור לכאן.",
        denied = "בלי זה נסכם את ההודעות בלי ההודעות הקוליות והתמונות.",
    )
    SetupStep.BATTERY -> StepCopy(
        // The designer's words (UX review round 3, 27.10.2026: L11).
        Icons.Default.BatteryChargingFull, "עבודה ברקע",
        "אנחנו זקוקים לאישור שלך כדי שהאפליקציה תמשיך לנטר ולסכם שיחות והתכתבויות גם כשהיא סגורה",
        note = if (io.github.tpinchasi.perfectspouse.BuildConfig.PLAY) "במסך שייפתח: לבחור ״כל האפליקציות״, למצוא את IFocus ולבחור ״לא לבצע אופטימיזציה״." else null,
        denied = "בלי זה נשלח לך התראה ״ללחוץ כדי לסכם״ אחרי כל שיחה.",
    )
}

/** The people followed, for the copy ("עם אשתי ואמא"). */
fun followedNames(context: android.content.Context): List<String> = Settings.load(context).autoContacts.keys.toList()

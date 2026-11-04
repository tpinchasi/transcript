package io.github.tpinchasi.perfectspouse.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.tpinchasi.perfectspouse.BuildConfig
import io.github.tpinchasi.perfectspouse.Health
import io.github.tpinchasi.perfectspouse.Jobs
import io.github.tpinchasi.perfectspouse.MyVoice
import io.github.tpinchasi.perfectspouse.PcmFile
import io.github.tpinchasi.perfectspouse.People
import io.github.tpinchasi.perfectspouse.Recordings
import io.github.tpinchasi.perfectspouse.Reminders
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.Store
import io.github.tpinchasi.perfectspouse.TranscribeService
import io.github.tpinchasi.perfectspouse.WhatsAppLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val nav = LocalNav.current
    val refresh = rememberRefresh()
    var settings by remember { mutableStateOf(Settings.load(context)) }
    var voice by remember(refresh) { mutableStateOf(MyVoice.load(context)) }
    var name by remember { mutableStateOf(MyVoice.load(context).name) }
    var recording by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmUnlink by remember { mutableStateOf(false) }
    var pickingMinutes by remember { mutableStateOf(false) }
    var pickingEventLead by remember { mutableStateOf(false) }
    var pickingTaskLead by remember { mutableStateOf(false) }
    // "לבטל" on a permission Android takes back once the app is closed: asked first (Revoke.OnClose).
    var revoking by remember { mutableStateOf<Pair<Health.Item, Revoke.OnClose>?>(null) }
    val linked = remember(refresh) { WhatsAppLink.linked(context) }
    /** The Google account that let the app write in sheets (GoogleAccess), if one did. */
    var google by remember(refresh) { mutableStateOf(io.github.tpinchasi.perfectspouse.GoogleAccess.account(context)) }
    // As chosen, once linked (WhatsAppLink.active, but shown even when it's down).
    val direct = remember(refresh) { linked && WhatsAppLink.direct(context) }
    val linkState by WhatsAppLink.state.collectAsState()
    val storage by loaded(refresh, 0L to 0L) { People.storage(context) }
    val scope = rememberCoroutineScope()

    // The name decides which reminders are the user's (Reminders.isMine):
    // saved as typed, and the alarms set again once typing stops.
    LaunchedEffect(name) {
        if (name.trim() == voice.name) return@LaunchedEffect
        withContext(Dispatchers.IO) { MyVoice.setName(context, name) }
        voice = MyVoice.load(context)
        delay(800)
        withContext(Dispatchers.IO) { Reminders.rescheduleAll(context) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("הגדרות") },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            SectionTitle("הרשאות", Modifier.spot("settings:permissions"))
            Health.Item.entries.filter { Health.applies(it) && (it != Health.Item.WHATSAPP_LINK || !Health.ok(context, it)) }.forEach { item ->
                val ok = remember(refresh, item) { if (item == Health.Item.AUTO_RECORD) stepOk(context, SetupStep.AUTO_RECORD) else Health.ok(context, item) }
                val revoke = remember(item) { Revoke.of(context, item) }
                ListItem(
                    headlineContent = { Text(item.title) },
                    supportingContent = when {
                        item == Health.Item.AUTO_RECORD && Health.autoRecord(context) != null && ok -> null
                        // On, nothing more to say (UX review, 21.10.2026: "נראה שזה פועל" went).
                        item == Health.Item.AUTO_RECORD && ok -> null
                        item == Health.Item.AUTO_RECORD && !Health.ok(context, item) -> ({ Text(Health.problem(context, item)) })
                        item == Health.Item.AUTO_RECORD -> ({ Text("אי אפשר לבדוק אוטומטית") })
                        // On, with "לבטל" beside it: say so.
                        ok && revoke != null -> ({ Text("פעיל") })
                        // "אין גישה" (UX review round 2, 24.10.2026).
                        !ok && item == Health.Item.FILES -> ({ Text("אין גישה") })
                        !ok -> ({ Text(Health.problem(context, item)) })
                        else -> null
                    },
                    trailingContent = {
                        when {
                            ok && revoke != null -> TextButton(onClick = {
                                if (revoke is Revoke.OnClose) revoking = item to revoke
                                else {
                                    Revoke.go(context, item, revoke)
                                    Jobs.changes.value++
                                }
                            }) { Text("לבטל") }
                            ok -> Text("פעיל", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else -> TextButton(onClick = { nav.fix(SetupStep.of(item)) }) { Text(if (item == Health.Item.WHATSAPP_LINK) "לחבר" else "לאפשר") }
                        }
                    },
                )
            }

            SectionTitle("עליי", Modifier.spot("settings:me"))
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("שמי") })
            ListItem(
                headlineContent = { Text("הקול שלי") },
                // The designer's words (UX review round 3, 27.10.2026: L2).
                supportingContent = { Text(if (voice.hasVoice) "שמור — כך מופיע השם שלך בשיחות ולא ״דובר 1״" else "כדי שנוכל לזהות את הקול שלך בשיחות") },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { recording = true }) { Text(if (voice.hasVoice) "להקליט שוב" else "להקליט") }
                if (voice.hasVoice) TextButton(onClick = {
                    MyVoice.forgetVoice(context)
                    voice = MyVoice.load(context)
                    nav.tell("הקול שלך נמחק")
                }) { Text("למחוק את הקול שלי") }
            }

            SectionTitle("בקשות בקול", Modifier.spot("settings:listen"))
            VoiceRequestsSection(settings) { settings = it }

            SectionTitle("שיחות", Modifier.spot("settings:calls"))
            ListItem(
                headlineContent = { Text("כמה מכל שיחה לתמלל") },
                supportingContent = {
                    Text("כאן מגדירים כמה ממשך כל שיחה נתמלל ונסכם.")
                },
                trailingContent = { TextButton(onClick = { pickingMinutes = true }) { Text(callMinutesLabel(settings.callMinutes)) } },
            )
            if (pickingMinutes) CallMinutesDialog(settings.callMinutes, onDismiss = { pickingMinutes = false }) { m ->
                settings = Settings.update(context) { it.copy(callMinutes = m) }
                pickingMinutes = false
            }

            SectionTitle("וואטסאפ", Modifier.spot("settings:whatsapp"))
            Text("גישה להודעות וואטסאפ", style = MaterialTheme.typography.titleSmall)
            // Directly needs the link: the first time, through linking.
            WhatsAppModeOptions(direct) { on ->
                if (on && !linked) nav.fix(SetupStep.WHATSAPP_LINK) else if (on != direct) WhatsAppLink.setDirect(context, on)
            }
            val linkStatus = listOfNotNull(
                WhatsAppLink.problem(context)?.let { "$it." },
                when {
                    !linked -> null
                    !direct -> "וואטסאפ עדיין מחובר, אז אפשר לחזור לקריאה ישירה בלי קוד."
                    linkState == WhatsAppLink.State.CONNECTED ->
                        "מחובר" + (WhatsAppLink.phone(context)?.let { " · " + io.github.tpinchasi.perfectspouse.Dates.bidi("+$it") } ?: "")
                    else -> "כרגע לא מחובר — מתחבר לבד כשיש אינטרנט."
                },
            )
            if (linkStatus.isNotEmpty()) SmallNote(linkStatus.joinToString("\n"))
            if (linked) TextButton(onClick = { confirmUnlink = true }) { Text("לנתק את וואטסאפ") }

            // Without the paragraph on services (UX review round 3, 27.10.2026: L3).
            SectionTitle("SMS ומיילים", Modifier.spot("settings:sms"))
            ListItem(
                headlineContent = { Text("לנטר הודעות SMS") },
                supportingContent = { Text("ננטר כל הודעה רלוונטית מהבנק, קופת החולים, העירייה ועוד.") },
                trailingContent = {
                    Switch(settings.smsReminders, onCheckedChange = { on ->
                        settings = Settings.update(context) { it.copy(smsReminders = on) }
                    })
                },
            )
            ListItem(
                headlineContent = { Text("ניטור מיילים") },
                supportingContent = { Text("ננטר מיילים מכתובות דוא״ל שהגדרת") },
                trailingContent = {
                    Switch(settings.emailReminders, onCheckedChange = { on ->
                        settings = Settings.update(context) { it.copy(emailReminders = on) }
                    })
                },
            )
            GmailSection()
            if (settings.ignoredSenders.isNotEmpty()) Text("שולחים חסומים", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            settings.ignoredSenders.sorted().forEach { sender ->
                ListItem(
                    headlineContent = { Text(sender) },
                    supportingContent = { Text("לא נקרא. ״להחזיר״ — נקרא שוב תורים, תשלומים ומועדים ממנו.") },
                    trailingContent = {
                        TextButton(onClick = {
                            settings = Settings.update(context) { it.copy(ignoredSenders = it.ignoredSenders - sender) }
                        }) { Text("להחזיר") }
                    },
                )
            }

            SectionTitle("שיתוף משימות ואירועים", Modifier.spot("settings:sharing"))
            SharingSection()

            SectionTitle("יומן", Modifier.spot("settings:calendar"))
            CalendarDefault()

            // The designer's words (UX review round 3, 27.10.2026: K1, L6).
            SectionTitle("תזכורות והתראות", Modifier.spot("settings:notifications"))
            ListItem(
                headlineContent = { Text("תזכורות לאירועים") },
                supportingContent = { Text("מתי לשלוח לך תזכורת לאירוע?") },
                trailingContent = {
                    TextButton(onClick = { pickingEventLead = true }) {
                        Text(if (settings.eventLeadMinutes <= 0) "בלי" else io.github.tpinchasi.perfectspouse.Reminders.leadText(settings.eventLeadMinutes) + " לפני")
                    }
                },
            )
            ListItem(
                headlineContent = { Text("תזכורות למשימות") },
                supportingContent = { Text("מתי להזכיר לך על משימה?\n(רלוונטי רק למשימות שהוגדרה להן שעה)") },
                trailingContent = {
                    TextButton(onClick = { pickingTaskLead = true }) {
                        Text(if (settings.taskLeadMinutes <= 0) "בלי" else io.github.tpinchasi.perfectspouse.Reminders.leadText(settings.taskLeadMinutes) + " לפני")
                    }
                },
            )
            if (pickingEventLead) ChoiceDialog(
                "מתי לשלוח לך תזכורת לאירוע?", leadOptions(Settings.EVENT_LEADS), settings.eventLeadMinutes, { pickingEventLead = false },
            ) { m ->
                settings = Settings.update(context) { it.copy(eventLeadMinutes = m) }
                pickingEventLead = false
                io.github.tpinchasi.perfectspouse.Reminders.rescheduleAll(context)
            }
            if (pickingTaskLead) ChoiceDialog(
                "מתי להזכיר לך על משימה?", leadOptions(Settings.TASK_LEADS), settings.taskLeadMinutes, { pickingTaskLead = false },
                subtitle = "(רלוונטי רק למשימות שהוגדרה להן שעה)",
            ) { m ->
                settings = Settings.update(context) { it.copy(taskLeadMinutes = m) }
                pickingTaskLead = false
                io.github.tpinchasi.perfectspouse.Reminders.rescheduleAll(context)
            }
            ListItem(
                // On: told of every task and event made; off: no notifications from the app at all,
                // only the reminders set (UX review round 3, 27.10.2026: L6).
                headlineContent = { Text("קבלת התראות על משימות ואירועים חדשים") },
                supportingContent = { Text("נעדכן אותך בכל פעם שניצור אירוע או משימה חדשים") },
                trailingContent = {
                    Switch(settings.notifySummaries, onCheckedChange = { on ->
                        settings = Settings.update(context) { it.copy(notifySummaries = on) }
                    })
                },
            )

            SectionTitle("פרטיות", Modifier.spot("settings:privacy"))
            Text(PRIVACY, style = MaterialTheme.typography.bodyMedium)
            ListItem(
                headlineContent = { Text("לפתוח קישורים למסמכים של Google") },
                supportingContent = {
                    // The designer's words (UX review round 3, 27.10.2026: L7).
                    Text("כשנשלח קישור ל-Google Docs, Sheets או Slides — למשל טבלת תורנויות בקבוצת ההורים — ננתח את המסמך ונשלח לך התראה לפי הצורך")
                },
                trailingContent = {
                    Switch(settings.openLinks, onCheckedChange = { on ->
                        settings = Settings.update(context) { it.copy(openLinks = on) }
                    })
                },
            )
            google?.let { account ->
                ListItem(
                    headlineContent = { Text("רישום בגיליונות של Google") },
                    supportingContent = {
                        Text(
                            "מחובר: ${io.github.tpinchasi.perfectspouse.Dates.bidi(account)}. הגישה היא רק לגיליונות שבחרת במסך של Google; " +
                                "האפליקציה כותבת רק כשלוחצים ״לרשום״, ורק בתא ריק. ״לנתק״ מבטל את האישור גם אצל Google.",
                        )
                    },
                    trailingContent = {
                        TextButton(onClick = {
                            scope.launch {
                                io.github.tpinchasi.perfectspouse.GoogleAccess.disconnect(context)
                                google = null
                                nav.tell("נותק מ-Google")
                            }
                        }) { Text("לנתק") }
                    },
                )
            }
            Text("שמירת מידע", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
            Text("ההודעות, סיכומי השיחות והתמלולים של כל אדם נשמרים שבוע בלבד.", style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { confirmDelete = true }) { Text("מחיקת היסטוריית המידע", color = MaterialTheme.colorScheme.error) }

            SectionTitle("אחסון")
            Text(
                "האפליקציה תופסת ${gb(storage.first)} ג׳יגה · המידע שלך: ${storage.second / 1_048_576} מ״ב",
                style = MaterialTheme.typography.bodyMedium,
            )

            AdvancedSection()

            // No help here: it's behind "?" (UX review round 3, 27.10.2026: L8).
            SmallNote("גרסה ${BuildConfig.VERSION_NAME}")
            Text("", Modifier.padding(bottom = 32.dp))
        }
    }

    if (recording) VoiceRecordDialog {
        recording = false
        voice = MyVoice.load(context)
    }
    if (confirmUnlink) ConfirmDialog(
        "לנתק את וואטסאפ?",
        "האפליקציה תצא מ״מכשירים מקושרים״ בוואטסאפ, וההודעות יישמרו מההתראות. כדי לחזור לקריאה ישירה יהיה צריך קוד חדש.",
        "לנתק", onDismiss = { confirmUnlink = false },
    ) {
        scope.launch {
            withContext(Dispatchers.IO) { WhatsAppLink.unlink(context) }
            nav.tell("וואטסאפ נותק")
        }
    }
    revoking?.let { (item, how) ->
        ConfirmDialog(
            "לבטל: ${item.title}?",
            "Android מבטל את ההרשאה כשהאפליקציה נסגרת, ולכן היא תיסגר עכשיו, וההרשאה תבוטל תוך כדקה. אפשר לאפשר שוב כאן בכל רגע.",
            "לבטל ולסגור", onDismiss = { revoking = null },
        ) {
            revoking = null
            if (android.os.Build.VERSION.SDK_INT >= 33) context.revokeSelfPermissionsOnKill(how.permissions)
            context.findActivity()?.finishAndRemoveTask()
        }
    }
    if (confirmDelete) ConfirmDialog(
        "למחוק את כל המידע?",
        // The designer's words (UX review round 3, 27.10.2026: L20).
        "כל המשימות, האירועים ואנשי הקשר שהוגדרו באפליקציה יימחקו, וגם כל התמלולים והסיכומים שיצרנו לשיחות והודעות",
        "אישור", onDismiss = { confirmDelete = false },
    ) {
        scope.launch {
            withContext(Dispatchers.IO) { People.deleteAll(context) }
            forgetLoaded()
            Jobs.changes.value++
            nav.tell("כל המידע נמחק")
            // Back to first-run setup.
            context.findActivity()?.recreate()
        }
    }
}

/** A setup step on its own, from "לתקן". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FixScreen(step: SetupStep) {
    val context = LocalContext.current
    val nav = LocalNav.current
    // The three first start asks, and auto-record: the same pages (the designer's).
    if (step in setOf(SetupStep.WHATSAPP, SetupStep.CALLS, SetupStep.AUTO_RECORD, SetupStep.NOTIFICATIONS)) {
        BackScreen(null) { padding ->
            androidx.compose.foundation.layout.Box(Modifier.padding(padding)) {
                when (step) {
                    SetupStep.WHATSAPP -> MessagesAccess(null, onDone = { nav.back() }, onSkip = { nav.back() }, inFlow = false)
                    SetupStep.CALLS -> CallsAccess(null, onDone = { if (stepOk(context, SetupStep.AUTO_RECORD)) nav.back() else { nav.back(); nav.fix(SetupStep.AUTO_RECORD) } }, onSkip = { nav.back() }, inFlow = false)
                    SetupStep.AUTO_RECORD -> AutoRecord(null, onDone = { nav.back() }, inFlow = false)
                    else -> NotifyAccess(null, onDone = { nav.back() }, onSkip = { nav.back() }, inFlow = false)
                }
            }
        }
        return
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SetupStepScreen(step, followedNames(context), onDone = { nav.back() }, onSkip = { nav.back() }, skipLabel = "לא עכשיו")
        }
    }
}

private const val RECORD_SECONDS = 30
private const val MIN_SECONDS = 10

/**
 * Records the user reading a short text, and keeps its voiceprint, so calls
 * name them instead of "דובר 1"; then names the speakers of the calls
 * already summarized, by it.
 */
@Composable
fun VoiceRecordDialog(onDone: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf("ready") }  // ready, recording, saving
    var elapsed by remember { mutableFloatStateOf(0f) }
    var level by remember { mutableFloatStateOf(0f) }
    var stop by remember { mutableStateOf(false) }
    var cancelled by remember { mutableStateOf(false) }
    var micDenied by remember { mutableStateOf(false) }
    var micDeniedForGood by remember { mutableStateOf(false) }
    var askedAt by remember { mutableStateOf(0L) }

    fun start() {
        state = "recording"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(context.cacheDir, "my-voice.pcm").apply { delete() }
                    try {
                        PcmFile(file).use { pcm ->
                            io.github.tpinchasi.perfectspouse.Mic.record(context, pcm, RECORD_SECONDS, onProgress = { s, l -> elapsed = s; level = l }, shouldStop = { stop })
                            if (cancelled) return@runCatching null
                            if (pcm.seconds < MIN_SECONDS) return@runCatching "ההקלטה קצרה מדי. אפשר לנסות שוב."
                            state = "saving"
                            val v = MyVoice.voiceprint(context, pcm) ?: return@runCatching "לא שמענו מספיק דיבור. אפשר לנסות שוב, קרוב יותר לטלפון."
                            MyVoice.addSample(context, v)
                            // Name the speakers of the calls already summarized.
                            val ids = Recordings.list(context).filter { Store.has(context, it) }.map { it.id }
                            if (ids.isNotEmpty()) runCatching { TranscribeService.nameSpeakers(context, ids) }
                            val name = MyVoice.load(context).name
                            "הקול שלך נשמר. מעכשיו יופיע " + (if (name.isNotBlank()) io.github.tpinchasi.perfectspouse.Dates.bidi(name) else "השם שלך") + " בשיחות — גם בקודמות."
                        }
                    } finally {
                        file.delete()
                    }
                }.getOrElse { "לא הצלחנו להקליט. אפשר לנסות שוב." }
            }
            Jobs.changes.value++
            result?.let { nav.tell(it) }
            onDone()
        }
    }

    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) start() else {
            micDenied = true
            micDeniedForGood = refusedWithoutAsking(askedAt, listOf(ok))
        }
    }

    AlertDialog(
        onDismissRequest = {},
        // The designer's words, without the text to read (UX review round 3, 27.10.2026: L13).
        title = { Text("שנזהה את הקול שלך?") },
        text = {
            // Scrolls, so the buttons stay on screen with large text.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("פשוט מחזיקים את הטלפון קרוב ומדברים במשך $RECORD_SECONDS שניות לפחות.", style = MaterialTheme.typography.bodyMedium)
                if (micDenied) Text(
                    "כדי להקליט את הקול שלך צריך גישה למיקרופון. ההקלטה נשארת בטלפון ומשמשת רק לזיהוי שלך בשיחות.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                )
                when (state) {
                    "recording" -> {
                        LinearProgressIndicator(progress = { elapsed / RECORD_SECONDS }, Modifier.fillMaxWidth())
                        LinearProgressIndicator(progress = { level }, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.tertiary)
                        Text("מקליטים… ${elapsed.toInt()} שניות", style = MaterialTheme.typography.bodySmall)
                    }
                    "saving" -> Text("שומרים…", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            when {
                state == "ready" && micDeniedForGood -> TextButton(onClick = {
                    runCatching { context.startActivity(io.github.tpinchasi.perfectspouse.Health.appDetailsIntent(context)) }
                    onDone()
                }) { Text("לפתוח את ההגדרות") }
                state == "ready" -> TextButton(onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
                    else { askedAt = android.os.SystemClock.elapsedRealtime(); mic.launch(Manifest.permission.RECORD_AUDIO) }
                }) { Text("להתחיל") }
                state == "recording" -> TextButton(enabled = elapsed >= MIN_SECONDS, onClick = { stop = true }) { Text("סיימתי") }
            }
        },
        dismissButton = {
            when (state) {
                "ready" -> TextButton(onClick = onDone) { Text("ביטול") }
                // Stops without keeping anything.
                "recording" -> TextButton(onClick = { cancelled = true; stop = true }) { Text("ביטול") }
            }
        },
    )
}

/**
 * The calendar events go into, unless a person's or group's own says
 * otherwise (their settings, "להוסיף אירועים ליומן"): the one picked last.
 */
@Composable
private fun CalendarDefault() {
    val context = LocalContext.current
    val nav = LocalNav.current
    var picking by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(io.github.tpinchasi.perfectspouse.CalendarSync.defaultCalendar(context)) }
    val cal = remember(chosen) { io.github.tpinchasi.perfectspouse.CalendarSync.calendar(context, chosen) }
    val ask = rememberCalendarAccess { ok -> if (ok) picking = true else nav.tell("אין לנו גישה ליומן. אפשר לתת לנו גישה בהגדרות המכשיר") }
    ListItem(
        // The designer's words (UX review round 3, 27.10.2026: K1).
        headlineContent = { Text("חיבור ל-Google Calendar") },
        supportingContent = {
            Text("לסנכרון האירועים עם היומן שלך, אפשר לבחור יומן Google ואנו נסנכרן את האירועים איתו" + (cal?.let { ".\nהיומן שנבחר: " + calendarName(it) } ?: ""))
        },
        trailingContent = { TextButton(onClick = ask) { Text(if (cal == null) "להגדיר" else "לשנות") } },
    )
    if (picking) CalendarPicker(chosen, onDismiss = { picking = false }) { c ->
        io.github.tpinchasi.perfectspouse.CalendarSync.setDefault(context, c.id)
        chosen = c.id
        picking = false
    }
}

/** "בלי תזכורת", "15 דק׳ לפני", "שעה לפני" (round 3: L15, L16). */
private fun leadOptions(minutes: List<Int>): List<Pair<Int, String>> =
    minutes.map { it to if (it <= 0) "בלי תזכורת" else io.github.tpinchasi.perfectspouse.Reminders.leadText(it) + " לפני" }

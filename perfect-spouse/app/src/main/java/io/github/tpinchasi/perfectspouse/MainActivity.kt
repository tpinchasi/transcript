package io.github.tpinchasi.perfectspouse

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.FloatingActionButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.ui.*
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    companion object {
        /** Open this call (a summary's notification). */
        const val EXTRA_RECORDING_ID = "recording_id"
        /** Queue the calls not transcribed yet (the "tap to summarize" notification). */
        const val EXTRA_TRANSCRIBE_PENDING = "transcribe_pending"
        /** Open "מה קורה עכשיו" (the progress notification). */
        const val EXTRA_WORK = "work"
        /** Open this person… */
        const val EXTRA_CHAT = "chat"
        /** …at their newest WhatsApp summary… */
        const val EXTRA_SUMMARY = "summary"
        /** With EXTRA_CHAT: the sign-up sheet linked in the message at this time opens (a notification's "להירשם"). */
        const val EXTRA_SIGN_UP = "sign_up"
        /** …or summarize their new messages now ("tap to summarize"). */
        const val EXTRA_SUMMARIZE = "summarize"
        /** Show this reminder in the list (its notification). */
        const val EXTRA_REMINDER = "reminder"
        /** With EXTRA_REMINDER: its sheet opens asking when to remind ("להזכיר לי"). */
        const val EXTRA_ASK = "ask"
        /** Open the fix-it screen for this Health.Item. */
        const val EXTRA_FIX = "fix"
        /** Open Settings (the listening notification). */
        const val EXTRA_SETTINGS = "settings"
        /** Record a voice reminder (VoiceReminderWidget). */
        const val EXTRA_VOICE_REMINDER = "voice_reminder"

        /** Whatever's waiting: the downloads (if setup started them), new
         *  calls, and work that waited for the models. Started from the app
         *  (in the foreground, Android lets it start the service). */
        fun startBackgroundWork(context: android.content.Context) {
            val app = context.applicationContext
            Thread {
                if (!Settings.load(app).onboarded) return@Thread
                runCatching { People.dropKeptMessages(app) }
                runCatching { People.pruneHistory(app) }
                WhatsAppLink.start(app)
                if (Models.wanted(app)) Models.ensureDownloads(app)
                // What was queued when the app died, before anything new is.
                runCatching { TranscribeService.restore(app) }
                runCatching { NewRecordingJob.enqueuePending(app) }
                val waiting = Backlog.summarizeWaiting(app)
                if (Models.summaryModelFile(app) != null && Models.visionModelFile(app) != null && waiting > 0) Backlog.announceReady(app, waiting)
                // Pictures and documents couldn't be read before this version:
                // once, read them and write their summaries again (after the
                // backlog, so it doesn't take their messages for new ones).
                val once = app.getSharedPreferences("backlog", android.content.Context.MODE_PRIVATE)
                if (Models.visionModelFile(app) != null && !once.getBoolean("unreadableRetried", false)) {
                    once.edit().putBoolean("unreadableRetried", true).apply()
                    Chats.retryUnreadable(app).forEach { (name, from, to) ->
                        runCatching { TranscribeService.chat(app, name, from, until = to) }
                    }
                }
            }.start()
        }
    }

    /** Hebrew, whatever the phone's language: the date and time pickers,
     *  and what TalkBack says for Android's own parts, too. */
    override fun attachBaseContext(base: android.content.Context) {
        val config = android.content.res.Configuration(base.resources.configuration)
        config.setLocale(Dates.HE)
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    /** A notification tapped: where to go (handled by the UI). */
    private val pending: MutableState<Intent?> = mutableStateOf(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Device.watch(this)
        TranscribeService.createChannels(this)
        NewRecordingJob.schedule(this)
        if (WhatsAppLink.active(this)) WhatsAppJob.schedule(this)
        handle(intent)
        startBackgroundWork(this)
        setContent { AppTheme { App(pending) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        // What's shared with groups, fresh when the app is opened; a rule not yet checked against what's there, checked.
        Sharing.later(this)
        Sharing.checkRules(this)
        // A call that came out shorter than it was, and wasn't repaired yet (before 0.9.23, or missed): repaired now.
        val app = applicationContext
        Thread({ runCatching { CutCalls.repairRecent(app) } }, "repair").start()
        // Listening for requests out loud, if it's on: only the app on screen may start it (after a restart, an update).
        ListenService.start(this)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra(EXTRA_TRANSCRIBE_PENDING, false)) runCatching { NewRecordingJob.enqueuePending(this) }
        if (intent.getBooleanExtra(EXTRA_SUMMARIZE, false)) {
            intent.getStringExtra(EXTRA_CHAT)?.let { runCatching { TranscribeService.chat(this, it, auto = true) } }
        }
        pending.value = intent
    }

}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(pending: MutableState<Intent?>) {
    val context = LocalContext.current
    var onboarded by remember { mutableStateOf(Settings.load(context).onboarded) }
    if (!onboarded) {
        OnboardingScreen(onFinished = { onboarded = true })
        return
    }
    val stack = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
        mutableListOf<String>().toMutableStateList()
    }
    val tab = rememberSaveable { mutableStateOf(Tab.SOON) }
    val highlight = remember { mutableStateOf<Long?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val nav = remember { Nav(stack, tab, highlight, snackbar, scope) }
    /** A chat exported from WhatsApp, shared into the app (ChatImport). */
    var shared by remember { mutableStateOf<Intent?>(null) }
    /** A call recording, shared into the app (SharedCalls). */
    var sharedCall by remember { mutableStateOf<Intent?>(null) }
    /** A picture, document, link or text, shared into the app (SharedFiles). */
    var sharedFile by remember { mutableStateOf<Intent?>(null) }
    /** An invitation to a sharing group, opened (its link) or scanned (Sharing). */
    var joining by remember { mutableStateOf<Sharing.Invite?>(null) }
    /** Recording a voice reminder (VoiceReminderSheet); `voiceList`: things for the shopping list. */
    var voice by remember { mutableStateOf(false) }
    var voiceList by remember { mutableStateOf(false) }
    /** The voice button pressed on משימות: what's said without a date is a task (VoiceReminderSheet). */
    var voiceFromTasks by remember { mutableStateOf(false) }

    // A notification was tapped, or something was shared.
    pending.value?.let { intent ->
        pending.value = null
        val invite = intent.takeIf { it.action == Intent.ACTION_VIEW }?.dataString?.let(Sharing::invite)
        if (invite != null) joining = invite
        else if (SharedCalls.isShare(intent)) sharedCall = intent
        else if (SharedFiles.isFiles(intent)) sharedFile = intent
        else if (ChatImport.isShare(intent)) shared = intent
        if (intent.getBooleanExtra(MainActivity.EXTRA_VOICE_REMINDER, false)) {
            voice = true
            voiceList = false
            voiceFromTasks = false
        }
        val chat = intent.getStringExtra(MainActivity.EXTRA_CHAT)
        val recording = intent.getLongExtra(MainActivity.EXTRA_RECORDING_ID, -1).takeIf { it >= 0 }?.let { Recordings.get(context, it) }
        val reminder = intent.getLongExtra(MainActivity.EXTRA_REMINDER, -1)
        val fix = intent.getStringExtra(MainActivity.EXTRA_FIX)
        when {
            recording != null -> {
                nav.home(Tab.SOON)
                nav.person(Settings.load(context).personFor(recording.contact ?: recording.title))
                nav.call(recording.fileName)
            }
            intent.getBooleanExtra(MainActivity.EXTRA_TRANSCRIBE_PENDING, false) -> nav.home(Tab.SOON)
            intent.getBooleanExtra(MainActivity.EXTRA_SETTINGS, false) -> nav.settings()
            intent.getBooleanExtra(MainActivity.EXTRA_WORK, false) -> {
                nav.home(Tab.SOON)
                nav.work()
            }
            // No screen of tasks and events together any more (UX review round 3,
            // 27.10.2026: I3): an event is pointed out on אירועים; a task opens on
            // משימות, its sheet over it ("להזכיר לי": at "מתי להזכיר?").
            reminder >= 0 -> {
                val item = People.items(context).firstOrNull { it.task.id == reminder }
                if (item?.task?.event == true) {
                    nav.home(Tab.EVENTS)
                    highlight.value = reminder
                } else {
                    nav.home(Tab.TASKS)
                    nav.editingAsk.value = intent.getBooleanExtra(MainActivity.EXTRA_ASK, false)
                    nav.editing.value = item
                }
            }
            chat != null -> {
                nav.home(Tab.PEOPLE)
                nav.person(chat)
                if (intent.getBooleanExtra(MainActivity.EXTRA_SUMMARY, false)) nav.messages(chat, Chats.load(context, chat)?.summary?.to ?: 0)
                intent.getLongExtra(MainActivity.EXTRA_SIGN_UP, -1).takeIf { it > 0 }?.let { nav.signUp.value = it }
            }
            fix != null -> runCatching { nav.fix(SetupStep.of(Health.Item.valueOf(fix))) }
        }
    }

    BackHandler(enabled = stack.isNotEmpty() || tab.value != Tab.SOON) {
        if (!nav.back()) tab.value = Tab.SOON
    }

    CompositionLocalProvider(LocalNav provides nav) {
        // Not a WhatsApp chat after all (text, a link): read as shared.
        shared?.let { ImportSheet(it, onOther = { sharedFile = it; shared = null }) { shared = null } }
        sharedFile?.let { SharedFileSheet(it) { sharedFile = null } }
        sharedCall?.let { SharedCallSheet(it) { sharedCall = null } }
        joining?.let { JoinSheet(it) { joining = null } }
        if (voice) VoiceReminderSheet(list = voiceList, fromTasks = voiceFromTasks) { voice = false }
        // "שינוי" on the message that something was saved: its sheet, wherever the user is.
        nav.editing.value?.let { ReminderSheet(it, askWhen = nav.editingAsk.value) { nav.editing.value = null; nav.editingAsk.value = false } }
        val top = stack.lastOrNull()?.split(Nav.SEP)
        if (top != null) {
            Box(Modifier.fillMaxSize()) {
                when (top[0]) {
                    "person" -> PersonScreen(top[1])
                    "call" -> CallScreen(top[1])
                    "messages" -> MessagesScreen(top[1], top[2].toLong())
                    "about" -> AboutScreen(top[1])
                    "family" -> FamilyScreen(top[1])
                    "settings" -> SettingsScreen()
                    "help" -> HelpScreen()
                    "sharingGroup" -> SharingGroupScreen(top[1])
                    "personSettings" -> PersonSettingsScreen(top[1])
                    "fix" -> FixScreen(SetupStep.valueOf(top[1]))
                    "work" -> WorkScreen()
                    "search" -> SearchScreen()
                    "shopping" -> ShoppingScreen(onVoice = { voiceList = true; voiceFromTasks = false; voice = true })
                    "list" -> ListScreen(top[1].toLong())
                    "done" -> DoneTasksScreen()
                    "choose" -> ChoosePeopleScreen()
                }
                Snacks(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
                GuideOverlay()
            }
            return@CompositionLocalProvider
        }
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                bottomBar = { TabBar(tab.value) { tab.value = it } },
                snackbarHost = { Snacks(snackbar) },
                floatingActionButton = {
                    if (tab.value != Tab.PEOPLE) FloatingActionButton(
                        onClick = {
                            voiceList = false
                            voiceFromTasks = tab.value == Tab.TASKS
                            voice = true
                        },
                        shape = CircleShape,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.tourTarget(TourSpot.VOICE).spot("soon:voice"),
                    ) { Icon(Icons.Default.Mic, if (tab.value == Tab.TASKS) "משימה בקול" else "תזכורת קולית") }
                },
            ) { padding ->
                when (tab.value) {
                    Tab.SOON -> SoonScreen(padding)
                    Tab.EVENTS -> EventsScreen(padding)
                    Tab.PEOPLE -> PeopleScreen(padding)
                    Tab.TASKS -> TasksScreen(padding)
                }
            }
            nav.tour.value?.let { step ->
                Tour(step, onStep = { next ->
                    nav.tour.value = next
                    next?.let { tab.value = TOUR[it].tab }
                })
            }
            GuideOverlay()
        }
    }
}

/** The tabs, as the designer drew them: a hairline above, no pill; the one
 *  open in dark and bold, the others grey. */
@Composable
private fun TabBar(current: Tab, onSelect: (Tab) -> Unit) {
    Column(Modifier.background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
        Hairline()
        Row(Modifier.fillMaxWidth().height(64.dp).selectableGroup()) {
            Tab.entries.forEach { t ->
                val selected = t == current
                val color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(t) })
                        .then(if (t == Tab.TASKS) Modifier.tourTarget(TourSpot.TASKS_TAB) else if (t == Tab.EVENTS) Modifier.tourTarget(TourSpot.EVENTS_TAB) else Modifier)
                        ,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // Outlined, as drawn; the tab that's open, filled.
                    Icon(
                        when (t) {
                            Tab.SOON -> if (selected) Icons.Default.Home else Icons.Outlined.Home
                            Tab.EVENTS -> if (selected) Icons.Default.CalendarMonth else Icons.Outlined.CalendarMonth
                            Tab.PEOPLE -> if (selected) Icons.Default.Groups else Icons.Outlined.Groups
                            Tab.TASKS -> if (selected) Icons.Default.Checklist else Icons.Outlined.Checklist
                        },
                        null, tint = color, modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        t.label, color = color,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                    )
                }
            }
        }
    }
}

package io.github.tpinchasi.perfectspouse

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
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
import io.github.tpinchasi.perfectspouse.ui.AboutScreen
import io.github.tpinchasi.perfectspouse.ui.AppTheme
import io.github.tpinchasi.perfectspouse.ui.CallScreen
import io.github.tpinchasi.perfectspouse.ui.FamilyScreen
import io.github.tpinchasi.perfectspouse.ui.FixScreen
import io.github.tpinchasi.perfectspouse.ui.ImportSheet
import io.github.tpinchasi.perfectspouse.ui.LocalNav
import io.github.tpinchasi.perfectspouse.ui.MessagesScreen
import io.github.tpinchasi.perfectspouse.ui.Nav
import io.github.tpinchasi.perfectspouse.ui.OnboardingScreen
import io.github.tpinchasi.perfectspouse.ui.PeopleScreen
import io.github.tpinchasi.perfectspouse.ui.ShoppingScreen
import io.github.tpinchasi.perfectspouse.ui.VoiceReminderSheet
import io.github.tpinchasi.perfectspouse.ui.PersonScreen
import io.github.tpinchasi.perfectspouse.ui.RemindersScreen
import io.github.tpinchasi.perfectspouse.ui.SettingsScreen
import io.github.tpinchasi.perfectspouse.ui.SetupStep
import io.github.tpinchasi.perfectspouse.ui.Tab
import io.github.tpinchasi.perfectspouse.ui.TodayScreen

class MainActivity : ComponentActivity() {
    companion object {
        /** Open this call (a summary's notification). */
        const val EXTRA_RECORDING_ID = "recording_id"
        /** Queue the calls not transcribed yet (the "tap to summarize" notification). */
        const val EXTRA_TRANSCRIBE_PENDING = "transcribe_pending"
        /** Open this person… */
        const val EXTRA_CHAT = "chat"
        /** …at their newest WhatsApp summary… */
        const val EXTRA_SUMMARY = "summary"
        /** …or summarize their new messages now ("tap to summarize"). */
        const val EXTRA_SUMMARIZE = "summarize"
        /** Show this reminder in the list (its notification). */
        const val EXTRA_REMINDER = "reminder"
        /** Open the fix-it screen for this Health.Item. */
        const val EXTRA_FIX = "fix"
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
                if (Models.started(app) || Models.replacing(app)) Models.ensureDownloads(app)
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
    val tab = rememberSaveable { mutableStateOf(Tab.TODAY) }
    val highlight = remember { mutableStateOf<Long?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val nav = remember { Nav(stack, tab, highlight, snackbar, scope) }
    /** A chat exported from WhatsApp, shared into the app (ChatImport). */
    var shared by remember { mutableStateOf<Intent?>(null) }
    /** Recording a voice reminder (VoiceReminderSheet); `voiceList`: things for the shopping list. */
    var voice by remember { mutableStateOf(false) }
    var voiceList by remember { mutableStateOf(false) }

    // A notification was tapped, or something was shared.
    pending.value?.let { intent ->
        pending.value = null
        if (ChatImport.isShare(intent)) shared = intent
        if (intent.getBooleanExtra(MainActivity.EXTRA_VOICE_REMINDER, false)) {
            voice = true
            voiceList = false
        }
        val chat = intent.getStringExtra(MainActivity.EXTRA_CHAT)
        val recording = intent.getLongExtra(MainActivity.EXTRA_RECORDING_ID, -1).takeIf { it >= 0 }?.let { Recordings.get(context, it) }
        val reminder = intent.getLongExtra(MainActivity.EXTRA_REMINDER, -1)
        val fix = intent.getStringExtra(MainActivity.EXTRA_FIX)
        when {
            recording != null -> {
                nav.home(Tab.TODAY)
                nav.person(Settings.load(context).personFor(recording.contact ?: recording.title))
                nav.call(recording.fileName)
            }
            intent.getBooleanExtra(MainActivity.EXTRA_TRANSCRIBE_PENDING, false) -> nav.home(Tab.TODAY)
            reminder >= 0 -> {
                nav.home(Tab.REMINDERS)
                highlight.value = reminder
            }
            chat != null -> {
                nav.home(Tab.PEOPLE)
                nav.person(chat)
                if (intent.getBooleanExtra(MainActivity.EXTRA_SUMMARY, false)) nav.messages(chat, Chats.load(context, chat)?.summary?.to ?: 0)
            }
            fix != null -> runCatching { nav.fix(SetupStep.of(Health.Item.valueOf(fix))) }
        }
    }

    BackHandler(enabled = stack.isNotEmpty() || tab.value != Tab.TODAY) {
        if (!nav.back()) tab.value = Tab.TODAY
    }

    CompositionLocalProvider(LocalNav provides nav) {
        shared?.let { ImportSheet(it) { shared = null } }
        if (voice) VoiceReminderSheet(list = voiceList) { voice = false }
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
                    "fix" -> FixScreen(SetupStep.valueOf(top[1]))
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
            }
            return@CompositionLocalProvider
        }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            if (tab.value == Tab.TODAY) greeting(MyVoice.load(context).name) else tab.value.label,
                            style = MaterialTheme.typography.titleLarge,
                        )
                    },
                    actions = { IconButton(onClick = { nav.settings() }) { Icon(Icons.Default.Settings, "הגדרות") } },
                )
            },
            bottomBar = {
                NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab.value == t,
                            onClick = { tab.value = t },
                            icon = {
                                Icon(
                                    when (t) {
                                        Tab.TODAY -> Icons.Default.WbSunny
                                        Tab.REMINDERS -> Icons.Default.TaskAlt
                                        Tab.SHOPPING -> Icons.Default.ShoppingCart
                                        Tab.PEOPLE -> Icons.Default.Groups
                                    },
                                    null,
                                )
                            },
                            label = { Text(t.label) },
                        )
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                if (tab.value != Tab.PEOPLE) ExtendedFloatingActionButton(
                    onClick = {
                        voiceList = tab.value == Tab.SHOPPING
                        voice = true
                    },
                    icon = { Icon(Icons.Default.Mic, null) },
                    text = { Text(if (tab.value == Tab.SHOPPING) "להוסיף בקול" else "תזכורת קולית") },
                )
            },
        ) { padding ->
            when (tab.value) {
                Tab.TODAY -> TodayScreen(padding)
                Tab.REMINDERS -> RemindersScreen(padding)
                Tab.SHOPPING -> ShoppingScreen(padding)
                Tab.PEOPLE -> PeopleScreen(padding)
            }
        }
    }
}

/** "בוקר טוב, תומר" — the app's name if the user's isn't known. */
private fun greeting(name: String): String {
    val hour = java.time.LocalTime.now().hour
    val hello = when (hour) {
        in 5..11 -> "בוקר טוב"
        in 12..16 -> "צהריים טובים"
        in 17..21 -> "ערב טוב"
        else -> "לילה טוב"
    }
    return if (name.isBlank()) hello else "$hello, ${Dates.bidi(name)}"
}

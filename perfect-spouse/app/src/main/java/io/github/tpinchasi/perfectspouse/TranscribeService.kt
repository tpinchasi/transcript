package io.github.tpinchasi.perfectspouse

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.CancellationException

/** Runs transcriptions one at a time as a foreground service, holding a
 *  wake lock so the CPU keeps going with the screen off. */
class TranscribeService : Service() {
    companion object {
        private const val TAG = "TranscribeService"
        private const val ACTION_ENQUEUE = "enqueue"
        private const val ACTION_CANCEL = "cancel"
        /** Stop the job being done now; the rest goes on. */
        private const val ACTION_STOP = "stop"
        /** Take calls (EXTRA_IDS) and chats (EXTRA_KEYS: ChatJob.key) off the queue. */
        private const val ACTION_REMOVE = "remove"
        private const val EXTRA_KEYS = "keys"
        private const val EXTRA_IDS = "ids"
        private const val EXTRA_SUMMARY_ONLY = "summary_only"
        private const val EXTRA_NAMES_ONLY = "names_only"
        private const val EXTRA_WHOLE = "whole"
        private const val EXTRA_REPAIR = "repair"
        private const val EXTRA_AUTO = "auto"
        private const val EXTRA_BACKGROUND = "background"
        private const val ACTION_CALL = "call"
        private const val EXTRA_CALL_START = "call_start"
        private const val ACTION_CHAT = "chat"
        private const val EXTRA_CHAT = "chat"
        private const val EXTRA_SINCE = "since"
        private const val EXTRA_UNTIL = "until"
        private const val EXTRA_TOPICS = "topics"
        /** "background" since 21.10.2026, at the least importance; "progress" before (a channel's importance can't change). */
        const val CHANNEL_PROGRESS = "background"
        const val CHANNEL_DONE = "done"
        /** "מה שביקשת לדעת" (Watch): stands out, unlike a summary. */
        const val CHANNEL_ALERT = "alert"
        const val CHANNEL_HEALTH = "health"
        private const val NOTIF_PROGRESS = 1
        /** The ongoing notification's text when there's nothing more to say. */
        private const val WORKING = "פועל ברקע"
        /** Background work (Jobs.background): a pause after each piece (not
         *  where the NPU does the heavy steps, 0.9.43), and while the phone
         *  is warm (Device.hot), up to [MAX_COOLING_MS]. */
        private const val BACKGROUND_PAUSE_MS = 60_000L
        private const val MAX_COOLING_MS = 20 * 60_000L
        private const val WAIT_POLL_MS = 5_000L

        /** `background`: brought in from before (CatchUp), done after the rest, gently.
         *  `whole`: all of each call, not only its start (CutCalls).
         *  `repair`: the rest of a call that came out short by failure, up to the limit (CutCalls.repair). */
        fun enqueue(context: Context, ids: List<Long>, auto: Boolean = false, background: Boolean = false, whole: Boolean = false, repair: Boolean = false) {
            context.startForegroundService(
                Intent(context, TranscribeService::class.java)
                    .setAction(ACTION_ENQUEUE)
                    .putExtra(EXTRA_IDS, ids.toLongArray())
                    .putExtra(EXTRA_AUTO, auto)
                    .putExtra(EXTRA_BACKGROUND, background)
                    .putExtra(EXTRA_WHOLE, whole)
                    .putExtra(EXTRA_REPAIR, repair),
            )
        }

        /** A call just started: transcribe its recording as it's being made. */
        fun callStarted(context: Context) {
            context.startForegroundService(
                Intent(context, TranscribeService::class.java)
                    .setAction(ACTION_CALL)
                    .putExtra(EXTRA_CALL_START, System.currentTimeMillis()),
            )
        }

        /** (Re-)summarize already transcribed recordings. */
        fun summarize(context: Context, ids: List<Long>, background: Boolean = false) {
            context.startForegroundService(
                Intent(context, TranscribeService::class.java)
                    .setAction(ACTION_ENQUEUE)
                    .putExtra(EXTRA_IDS, ids.toLongArray())
                    .putExtra(EXTRA_SUMMARY_ONLY, true)
                    .putExtra(EXTRA_BACKGROUND, background),
            )
        }

        /** Name the speakers of already transcribed recordings (after the
         *  owner's voice was set). */
        fun nameSpeakers(context: Context, ids: List<Long>) {
            context.startForegroundService(
                Intent(context, TranscribeService::class.java)
                    .setAction(ACTION_ENQUEUE)
                    .putExtra(EXTRA_IDS, ids.toLongArray())
                    .putExtra(EXTRA_NAMES_ONLY, true),
            )
        }

        /** WhatsApp: transcribe new voice messages (of all followed chats if
         *  `chat` is null), then summarize `chat`'s messages from `since` on
         *  up to `until` — or, `auto`, the ones after its last summary.
         *  `background`: brought in from before (CatchUp), done after the rest, gently. */
        fun chat(context: Context, chat: String?, since: Long = 0, auto: Boolean = false, until: Long = Long.MAX_VALUE, background: Boolean = false) {
            context.startForegroundService(
                Intent(context, TranscribeService::class.java)
                    .setAction(ACTION_CHAT)
                    .putExtra(EXTRA_CHAT, chat)
                    .putExtra(EXTRA_SINCE, since)
                    .putExtra(EXTRA_UNTIL, until)
                    .putExtra(EXTRA_AUTO, auto)
                    .putExtra(EXTRA_BACKGROUND, background),
            )
        }

        /** What `chat`'s messages of the last two weeks are about, to offer as topics to be alerted of (TopicAlerts.suggest). */
        fun suggestTopics(context: Context, chat: String) {
            context.startForegroundService(
                Intent(context, TranscribeService::class.java)
                    .setAction(ACTION_CHAT)
                    .putExtra(EXTRA_CHAT, chat)
                    .putExtra(EXTRA_SINCE, System.currentTimeMillis() - TopicAlerts.SUGGEST_DAYS * 86_400_000L)
                    .putExtra(EXTRA_TOPICS, true),
            )
        }

        @Volatile private var restored = false

        /**
         * After the app died (crashed, or killed by Android): what was queued,
         * and the job being done, queued again (Jobs.saved). Once in a process,
         * and not if it already has work in memory (then nothing was lost). The
         * job being done when the app died twice in a row isn't tried a third
         * time: a call gets "לא הצלחנו לסכם…", a chat's messages are left for
         * "לסכם". Android may refuse the start from the background: then it's
         * all still saved, for the next time.
         */
        fun restore(context: Context) {
            synchronized(Jobs) {
                if (restored) return
                restored = true
                if (Jobs.current.value != null || Jobs.queue.value.isNotEmpty() || Jobs.chats.value.isNotEmpty()) return
            }
            val saved = Jobs.saved(context) ?: return
            var calls = saved.calls
            var chats = saved.chats
            saved.current?.let { cur ->
                val call = cur.optJSONObject("call")
                val chat = cur.optJSONObject("chat")
                val key = call?.let { "call:" + it.getLong("id") } ?: chat?.let { "chat:" + Jobs.chatOf(it).key } ?: return@let
                val times = Jobs.diedDuring(context, key)
                Trail.note(context, "the app stopped during a job ($times in a row); the queue is back: ${saved.calls.size} call(s), ${saved.chats.size} chat(s)")
                if (times >= 2) {
                    if (call != null) runCatching { Recordings.get(context, call.getLong("id")) }.getOrNull()?.let {
                        Store.saveError(context, it, "לא הצלחנו לסכם את השיחה הזו. אפשר לנסות שוב.")
                    }
                    if (chat != null) Jobs.chatOf(chat).let { c -> c.chat?.let { Chats.skip(context, it, minOf(c.until, System.currentTimeMillis())) } }
                    return@let
                }
                // First, as it was being done.
                if (call != null) calls = listOf(call.getLong("id") to call.getJSONArray("flags").let { a -> List(a.length()) { a.getString(it) } }) + calls
                if (chat != null) chats = listOf(Jobs.chatOf(chat)) + chats
            }
            // Transcribed but not summarized yet (the app died in between): to summarize, not to transcribe
            // (an automatic one would be passed over as done).
            calls = calls.map { (id, flags) ->
                val plain = flags.none { it == Jobs.SUMMARY_ONLY || it == Jobs.NAMES_ONLY || it == Jobs.WHOLE || it == Jobs.REPAIR }
                val unsummarized = plain && runCatching { Recordings.get(context, id) }.getOrNull()?.let { r -> Store.load(context, r)?.let { it.summary == null } } == true
                if (unsummarized) id to (flags.filter { it == Jobs.BACKGROUND } + Jobs.SUMMARY_ONLY) else id to flags
            }
            try {
                for ((flags, group) in calls.groupBy({ it.second.toSet() }, { it.first })) {
                    val bg = Jobs.BACKGROUND in flags
                    when {
                        Jobs.SUMMARY_ONLY in flags -> summarize(context, group, bg)
                        Jobs.NAMES_ONLY in flags -> nameSpeakers(context, group)
                        else -> enqueue(context, group, Jobs.AUTO in flags, bg, Jobs.WHOLE in flags, Jobs.REPAIR in flags)
                    }
                }
                chats.forEach { chat(context, it.chat, it.since, it.auto, it.until, it.background) }
            } catch (e: Exception) {
                // Not from the background (battery not unrestricted): opening the app does it.
                Log.w(TAG, "couldn't queue the saved work again", e)
                synchronized(Jobs) { restored = false }
            }
        }

        /** Stops everything: the job being done and the queue. None of it is
         *  picked up again by itself (Jobs.skipped, Chat.skippedTo). */
        fun cancel(context: Context) {
            context.startService(Intent(context, TranscribeService::class.java).setAction(ACTION_CANCEL))
        }

        /** Stops the job being done now, which isn't picked up again by itself; the rest goes on. */
        fun stop(context: Context) {
            context.startService(Intent(context, TranscribeService::class.java).setAction(ACTION_STOP))
        }

        /** Takes calls and chats (by ChatJob.key) off the queue; they aren't picked up again by themselves. */
        fun remove(context: Context, ids: List<Long>, keys: List<String> = emptyList()) {
            context.startService(
                Intent(context, TranscribeService::class.java)
                    .setAction(ACTION_REMOVE)
                    .putExtra(EXTRA_IDS, ids.toLongArray())
                    .putExtra(EXTRA_KEYS, keys.toTypedArray()),
            )
        }

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.deleteNotificationChannel("progress")
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, "עבודה ברקע", NotificationManager.IMPORTANCE_MIN),
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_DONE, "משימות ואירועים חדשים", NotificationManager.IMPORTANCE_DEFAULT),
            )
            // Alerts went (22.10.2026): only tasks and events created, and reminders, are notified.
            nm.deleteNotificationChannel(CHANNEL_ALERT)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_HEALTH, "הרשאות והגדרות חסרות", NotificationManager.IMPORTANCE_DEFAULT),
            )
            Reminders.createChannel(context)
        }
    }

    // Guarded by Jobs: whether a worker thread is draining the queue, and the
    // latest start id (so a finishing worker never stops the service out
    // from under a request that arrived meanwhile — see stopSelf(startId)).
    private var workerRunning = false
    private var lastStartId = 0
    /** The job being done, as saved with the queue (Jobs.save): its flags are taken off the queue as it starts. */
    private var currentSaved: org.json.JSONObject? = null
    @Volatile private var pipeline: Pipeline? = null
    @Volatile private var summarizer: Summarizer? = null
    @Volatile private var imageReader: ImageReader? = null
    @Volatile private var callStartMs = 0L
    @Volatile private var liveSession: LiveSession? = null
    // Worker thread only: when the last background piece ended, and since
    // when it's been waiting for the phone to cool down (0: it isn't).
    private var backgroundEndedAt = 0L
    private var coolingSince = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    /** Memory is short: free the summary model once it's idle. Since Android
     *  14 only TRIM_MEMORY_BACKGROUND gets here of these (the app leaving
     *  view isn't one); SummaryModel watches free memory itself. */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW && level != TRIM_MEMORY_UI_HIDDEN) SummaryModel.freeWhenIdle()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        SummaryModel.freeWhenIdle()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Device.watch(this)
        createChannels(this)
        try {
            startForeground(
                NOTIF_PROGRESS, workingNotification(),
                // No daily time limit (see AndroidManifest.xml).
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } catch (e: Exception) {
            // Android refused (e.g. a time limit): don't crash. Anything not
            // done is picked up next time, as after-call recordings are.
            Log.e(TAG, "can't run in the foreground", e)
            synchronized(Jobs) { if (!workerRunning) stopSelf(startId) }
            return START_NOT_STICKY
        }
        synchronized(Jobs) {
            lastStartId = startId
            when (intent?.action) {
                ACTION_ENQUEUE -> {
                    val ids = intent.getLongArrayExtra(EXTRA_IDS)?.toList() ?: emptyList()
                    if (intent.getBooleanExtra(EXTRA_SUMMARY_ONLY, false)) {
                        Jobs.summaryOnly.value = Jobs.summaryOnly.value + ids
                    }
                    if (intent.getBooleanExtra(EXTRA_NAMES_ONLY, false)) {
                        Jobs.namesOnly.value = Jobs.namesOnly.value + ids
                    }
                    if (intent.getBooleanExtra(EXTRA_WHOLE, false)) {
                        Jobs.whole.value = Jobs.whole.value + ids
                    }
                    if (intent.getBooleanExtra(EXTRA_REPAIR, false)) {
                        Jobs.repair.value = Jobs.repair.value + ids
                    }
                    if (intent.getBooleanExtra(EXTRA_AUTO, false)) {
                        Jobs.autoQueued.value = Jobs.autoQueued.value + ids
                    } else {
                        // Asked for: no longer one the user took off.
                        Jobs.unskip(this, ids)
                    }
                    // Asked for now (e.g. "לסכם עכשיו" on a call that was waiting its turn): not background any more.
                    Jobs.background.value =
                        if (intent.getBooleanExtra(EXTRA_BACKGROUND, false)) Jobs.background.value + ids else Jobs.background.value - ids.toSet()
                    Jobs.queue.value = (Jobs.queue.value + ids.filter { it != Jobs.running.value?.recordingId }).distinct()
                    if (!intent.getBooleanExtra(EXTRA_BACKGROUND, false)) hurry()
                }
                ACTION_CALL -> {
                    hurry()
                    // Switching to a waiting call (or back) also reports "off
                    // hook"; the running session already follows every call
                    // until the phone is idle.
                    if (liveSession?.followingCall != true) {
                        // Jump the queue: the call's audio is being written now.
                        callStartMs = intent.getLongExtra(EXTRA_CALL_START, System.currentTimeMillis())
                        Jobs.queue.value = listOf(Jobs.LIVE_CALL) + (Jobs.queue.value - Jobs.LIVE_CALL)
                    }
                }
                ACTION_CHAT -> {
                    val job = Jobs.ChatJob(
                        intent.getStringExtra(EXTRA_CHAT), intent.getLongExtra(EXTRA_SINCE, 0), intent.getBooleanExtra(EXTRA_AUTO, false),
                        intent.getLongExtra(EXTRA_UNTIL, Long.MAX_VALUE), intent.getBooleanExtra(EXTRA_BACKGROUND, false),
                        intent.getBooleanExtra(EXTRA_TOPICS, false),
                    )
                    // A chat's earlier messages (CatchUp) are summarized apart from its new ones.
                    Jobs.chats.value = Jobs.chats.value.filter { it.chat != job.chat || it.auto != job.auto || it.topics != job.topics } + job
                    if (!job.background) hurry()
                }
                ACTION_CANCEL -> {
                    skip(Jobs.queue.value, Jobs.chats.value)
                    Jobs.queue.value = emptyList()
                    Jobs.chats.value = emptyList()
                    Jobs.summaryOnly.value = emptySet()
                    Jobs.namesOnly.value = emptySet()
                    Jobs.whole.value = emptySet()
                    Jobs.repair.value = emptySet()
                    Jobs.background.value = emptySet()
                    stopCurrent()
                    SummaryModel.freeWhenIdle()  // and free the summary model
                }
                ACTION_STOP -> stopCurrent()
                ACTION_REMOVE -> {
                    val ids = intent.getLongArrayExtra(EXTRA_IDS)?.toSet().orEmpty()
                    val keys = intent.getStringArrayExtra(EXTRA_KEYS)?.toSet().orEmpty()
                    val chats = Jobs.chats.value.filter { it.key in keys }
                    skip(ids.filter { it in Jobs.queue.value }, chats)
                    Jobs.queue.value = Jobs.queue.value - ids
                    Jobs.chats.value = Jobs.chats.value - chats.toSet()
                    Jobs.summaryOnly.value = Jobs.summaryOnly.value - ids
                    Jobs.namesOnly.value = Jobs.namesOnly.value - ids
                    Jobs.whole.value = Jobs.whole.value - ids
                    Jobs.repair.value = Jobs.repair.value - ids
                    Jobs.background.value = Jobs.background.value - ids
                    Jobs.autoQueued.value = Jobs.autoQueued.value - ids
                }
            }
            if (!workerRunning) {
                workerRunning = true
                Thread(::work, "transcribe").start()
            }
            Jobs.save(this, currentSaved)
        }
        return START_NOT_STICKY
    }

    /** What the user stopped or took off the queue isn't picked up again by
     *  itself: calls (Jobs.skip), and a chat's messages up to the job's end. */
    private fun skip(ids: Collection<Long>, chats: Collection<Jobs.ChatJob>) {
        Jobs.skip(this, ids.filter { it >= 0 })
        val now = System.currentTimeMillis()
        // A "לסכם מחדש" stopped: what it took away is back, and its messages
        // are summarized as they were. Otherwise they're left unsummarized.
        for (c in chats) c.chat?.let { if (!Chats.undoRedo(this, it)) Chats.skip(this, it, minOf(c.until, now)) }
    }

    /** Stops the job being done now (not a call going on: that one isn't shown to stop). */
    private fun stopCurrent() {
        when (val job = Jobs.current.value) {
            is Long -> skip(listOf(job), emptyList())
            is Jobs.ChatJob -> skip(emptyList(), listOf(job))
        }
        pipeline?.cancel()
        summarizer?.cancel()
        imageReader?.cancel()
    }

    /**
     * Something new came (a call, a recording, a chat): what's being done
     * from before finishes at full speed, rather than keep it waiting. Jobs
     * run one at a time, and at 2 threads one from before can take minutes
     * (a picture took 5, 15.10.2026), so new calls and chats felt slower.
     */
    private fun hurry() {
        if (Device.gentleThread == null) return
        Log.i(TAG, "something new: the work from before goes on at full speed")
        Device.gentleThread = null
    }

    private fun work() {
        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CallTranscripts:transcribe")
            .apply { setReferenceCounted(false) }
        wakeLock.acquire(6 * 60 * 60 * 1000L)
        try {
            while (true) {
                // A call going on now, call recordings, then WhatsApp chats;
                // what was brought in from before (Jobs.background) after
                // all that, gently. With nothing left, stop: the summary model
                // stays loaded without the service (SummaryModel).
                val job: Any = synchronized(Jobs) {
                    val next = Jobs.next(::backgroundReady) ?: run {
                        workerRunning = false
                        Jobs.running.value = null
                        currentSaved = null
                        Jobs.save(this, null)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf(lastStartId)
                        return
                    }
                    // Saved with what it was asked for, before runJob takes its flags off.
                    if (next !== Jobs.WAIT) {
                        currentSaved = when (next) {
                            is Jobs.ChatJob -> org.json.JSONObject().put("chat", Jobs.chatJson(next))
                            is Long -> if (next >= 0) org.json.JSONObject().put("call", Jobs.callJson(next, Jobs.flagsOf(next))) else null
                            else -> null
                        }
                        Jobs.save(this, currentSaved)
                    }
                    next
                }
                if (job === Jobs.WAIT) {
                    // Idle, not asleep: the pause is short, and the work goes on after it.
                    wakeLock.acquire(6 * 60 * 60 * 1000L)
                    val work = if (coolingSince != 0L) Jobs.Work.COOLING else Jobs.Work.PAUSE
                    Jobs.running.value = Jobs.Running(Jobs.CHAT, "", work.text, 0f, work = work)
                    Thread.sleep(WAIT_POLL_MS)
                    continue
                }
                wakeLock.acquire(6 * 60 * 60 * 1000L)
                val gentle = if (job is Jobs.ChatJob) job.background else synchronized(Jobs) { job in Jobs.background.value }
                Device.gentleThread = if (gentle) Thread.currentThread() else null
                Jobs.currentSince.value = SystemClock.elapsedRealtime()
                Jobs.current.value = job
                try {
                    runJob(job)
                    Jobs.finished(this)
                } finally {
                    Jobs.current.value = null
                    synchronized(Jobs) {
                        currentSaved = null
                        Jobs.save(this, null)
                    }
                    Device.gentleThread = null
                    if (gentle) {
                        backgroundEndedAt = SystemClock.elapsedRealtime()
                        if (job is Long) synchronized(Jobs) { Jobs.background.value = Jobs.background.value - job }
                    }
                }
            }
        } finally {
            wakeLock.release()
        }
    }

    /** Background work may go on: a minute after its last piece, and not
     *  while the phone is warm (Device.hot) — for up to 20 minutes at a time.
     *  With Whisper on the NPU, no minute's pause (asked for, 5.11.2026): it
     *  was for the CPU doing it all (14.10.2026), and an earlier call now
     *  takes 1–2 minutes of work, so the pause added up to half of that. */
    private fun backgroundReady(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (backgroundEndedAt != 0L && now - backgroundEndedAt < BACKGROUND_PAUSE_MS &&
            !Npu.usable(this, Npu.Engine.WHISPER)
        ) return false
        if (Device.hot(this, waiting = coolingSince != 0L) && (coolingSince == 0L || now - coolingSince < MAX_COOLING_MS)) {
            if (coolingSince == 0L) coolingSince = now
            return false
        }
        coolingSince = 0L
        return true
    }

    private fun runJob(job: Any) {
        if (job is Jobs.ChatJob) {
            chat(job)
            return
        }
        val id = job as Long
        if (id == Jobs.LIVE_CALL) {
            transcribeLive()
            return
        }
        val recording = runCatching { Recordings.get(this, id) }.getOrNull() ?: return
        val auto = synchronized(Jobs) {
            (id in Jobs.autoQueued.value).also { Jobs.autoQueued.value = Jobs.autoQueued.value - id }
        }
        if (auto && Store.has(this, recording)) return  // already done live
        val summaryOnly = synchronized(Jobs) {
            (recording.id in Jobs.summaryOnly.value).also { Jobs.summaryOnly.value = Jobs.summaryOnly.value - recording.id }
        }
        val namesOnly = synchronized(Jobs) {
            (recording.id in Jobs.namesOnly.value).also { Jobs.namesOnly.value = Jobs.namesOnly.value - recording.id }
        }
        val whole = synchronized(Jobs) {
            (recording.id in Jobs.whole.value).also { Jobs.whole.value = Jobs.whole.value - recording.id }
        }
        val repair = synchronized(Jobs) {
            (recording.id in Jobs.repair.value).also { Jobs.repair.value = Jobs.repair.value - recording.id }
        }
        if (namesOnly) {
            nameSpeakers(recording)
        } else if (summaryOnly) {
            Store.load(this, recording)?.let { summarize(recording, it, Settings.load(this), force = true) }
        } else {
            transcribe(recording, auto, whole, repair)
        }
    }

    /** Transcribes, then summarizes, a recording: its start only
     *  (Settings.callMinutes), unless `whole`, which then transcribes the rest
     *  of one already cut. Automatic runs give up on a recording after two
     *  runs that were cut short (see Store.startAttempt), so a call that
     *  crashes the app isn't retried again and again. */
    private fun transcribe(recording: Recording, auto: Boolean, whole: Boolean = false, repair: Boolean = false) {
        val settings = Settings.load(this)
        // Still downloading (Models): the call waits, and is transcribed once it's in (DownloadReceiver).
        val model = Models.speech(this) ?: run {
            Log.i(TAG, "${recording.fileName}: waiting for the speech model")
            return
        }
        val cutShort = Store.startAttempt(this, recording)
        if (auto && cutShort >= 2) {
            Log.w(TAG, "giving up on ${recording.fileName}: $cutShort runs cut short")
            Store.saveError(this, recording, "לא הצלחנו לסכם את השיחה הזו. אפשר לנסות שוב.")
            Store.endAttempt(this, recording)
            Jobs.changes.value++
            return
        }
        val p = Pipeline(this)
        pipeline = p
        try {
            // The rest of one cut (whole), or of one that came out short (repair, up to the limit): from where it ends.
            val length = if (repair) CutCalls.trueLengthMs(this, recording) else recording.durationMs
            val resume = if (whole || repair) Store.load(this, recording)?.let { CutCalls.withLength(it, length) }?.takeIf { it.cut } else null
            val limit = if (whole) 0 else settings.callSeconds
            val transcript = MyVoice.label(this, p.run(recording.uri, model, settings, progressFor(recording), limit, resume), recording)
            if (repair) Trail.note(this, "${recording.fileName}: repaired: ${Trail.s(transcript.duration)}, from ${resume?.duration?.let { Trail.s(it) } ?: "the start"}")
            // Save (and show) the transcript first; the summary follows.
            Store.save(this, recording, transcript)
            Jobs.changes.value++
            pipeline = null
            val changes = summarize(recording, transcript, settings, force = false)
            notifyDone(recording, changes)
        } catch (e: CancellationException) {
            Log.i(TAG, "cancelled ${recording.fileName}")
        } catch (e: Throwable) {
            Log.e(TAG, "failed ${recording.fileName}", e)
            Store.saveError(this, recording, e.message ?: e.toString())
        } finally {
            Store.endAttempt(this, recording)
            pipeline = null
            Jobs.changes.value++
        }
    }

    /** Transcribes the call that's going on now (see LiveSession). */
    private fun transcribeLive() {
        val settings = Settings.load(this)
        val model = Models.speech(this) ?: return
        val p = Pipeline(this)
        pipeline = p
        val progress: (String, Float) -> Unit = { stage, fraction ->
            Jobs.running.value = Jobs.Running(Jobs.LIVE_CALL, "", stage, fraction)
        }
        // Each call's transcript is saved as soon as it's ready (a waiting
        // call can end long before the session does); summaries follow after
        // the session, as the summary model is too big to run during a call.
        val done = mutableListOf<LiveSession.Result>()
        try {
            val session = LiveSession(this, settings, model, p)
            liveSession = session
            session.run(callStartMs, progress) { r ->
                val result = r.copy(transcript = MyVoice.label(this, r.transcript, r.recording))
                Store.save(this, result.recording, result.transcript)
                Jobs.changes.value++
                done += result
            }
            Jobs.liveNeedsFileAccess.value = false
        } catch (e: CancellationException) {
            Log.i(TAG, "live transcription cancelled")
        } catch (e: LiveSession.NoAccessException) {
            // Picked up after the call instead, the normal way.
            Log.w(TAG, "live transcription not possible: ${e.message}")
            Jobs.liveNeedsFileAccess.value = true
        } catch (e: Throwable) {
            Log.e(TAG, "live transcription failed", e)
        } finally {
            liveSession = null
            pipeline = null
            Jobs.changes.value++
        }
        for (r in done) {
            // Shorter than the call, and not by the limit: reading it as it was made failed. Its rest first;
            // that run summarizes it (asked for, 24.10.2026: "i still see calls that are not fully transcribed").
            // (Repaired already by a look meanwhile, e.g. the app opened: that run summarizes it too.)
            val length = CutCalls.trueLengthMs(this, r.recording, waitMs = 15_000)
            if (CutCalls.needsRepair(r.transcript, length, settings.callSeconds)) {
                CutCalls.repair(this, r.recording, "transcribed ${Trail.s(r.transcript.duration)} of $length ms, right after the call")
                continue
            }
            Trail.note(this, "${r.recording.fileName}: whole (${Trail.s(r.transcript.duration)} of $length ms)")
            val changes = summarize(r.recording, r.transcript, settings, force = false)
            notifyDone(r.recording, changes)
        }
        // And any other recent one that came out short and wasn't repaired yet.
        runCatching { CutCalls.repairRecent(this) }.onFailure { Log.w(TAG, "couldn't look for calls to repair", it) }
    }

    /** Names the speakers of a transcribed call by the owner's voice. */
    private fun nameSpeakers(recording: Recording) {
        val t = Store.load(this, recording) ?: return
        try {
            progressFor(recording)("מזהים מי מדבר…", 0f)
            val withVoices = MyVoice.withVoices(this, t, recording)
            // Re-read in case it changed meanwhile (e.g. speakers renamed).
            val latest = Store.load(this, recording) ?: t
            Store.save(this, recording, MyVoice.label(this, latest.copy(voices = withVoices.voices), recording))
        } catch (e: Throwable) {
            Log.e(TAG, "naming speakers failed ${recording.fileName}", e)
        } finally {
            Jobs.changes.value++
        }
    }

    /** WhatsApp messages (Chats.kt): find and transcribe voice messages,
     *  then summarize. A voice message that fails keeps its error; a failed
     *  summary leaves the chat as it was. */
    private fun chat(job: Jobs.ChatJob) {
        // Before the summary model is in: kept, as asked, for when it is (Backlog).
        if (job.chat != null && Models.summaryModelFile(this) == null) {
            Backlog.waitFor(this, job)
            return
        }
        val settings = Settings.load(this)
        if (job.topics) {
            job.chat?.let { suggestTopics(it, job.since) }
            return
        }
        val progress = progressForChat(job.chat, Jobs.Work.VOICE)
        try {
            progress("מחפשים הודעות קוליות…", 0f)
            if (Chats.matchVoiceFiles(this) + Chats.matchMediaFiles(this) + WhatsAppLink.downloadPending(this) > 0) Jobs.changes.value++
            // Automatic: everything after the last summary (the watermark).
            val since = if (job.auto && job.chat != null) (Chats.load(this, job.chat)?.watermark ?: 0L) + 1 else job.since
            val chat = job.chat?.let { Chats.load(this, it) }
            if (job.auto && chat != null && Chats.waitingForVoice(chat, since)) {
                Log.i(TAG, "${job.chat}: waiting for a voice message's file")
                ChatSummaryJob.schedule(this, chat.name, 60_000)
                return
            }
            transcribeVoice(job.copy(since = since), settings, progress)
            readLinks(job.copy(since = since), settings, progressForChat(job.chat, Jobs.Work.PICTURES))
            readMedia(job.copy(since = since), settings, progressForChat(job.chat, Jobs.Work.PICTURES))
            job.chat?.let { summarizeChat(it, since, job.until, settings, progressForChat(job.chat, Jobs.Work.MESSAGES)) }
        } catch (e: CancellationException) {
            Log.i(TAG, "cancelled WhatsApp ${job.chat}")
        } catch (e: Throwable) {
            Log.e(TAG, "failed WhatsApp ${job.chat}", e)
            // A "לסכם מחדש" that failed: what it took away is back, rather than
            // that time left with no summary (a week of a group's, 30.10.2026).
            job.chat?.let { if (Chats.undoRedo(this, it)) Log.i(TAG, "${job.chat}: the summaries from before are back") }
        } finally {
            pipeline = null
            summarizer = null
            Jobs.changes.value++
        }
    }

    /** Voice messages, and what's said in short videos: transcribed. */
    private fun transcribeVoice(job: Jobs.ChatJob, settings: Settings, progress: (String, Float) -> Unit) {
        val chats = job.chat?.let { listOfNotNull(Chats.load(this, it)) } ?: Chats.all(this)
        val todo = chats.flatMap { c ->
            c.messages.filter { m ->
                m.time >= job.since && (
                    (m.voice?.file != null && m.voice.transcript == null && m.voice.error == null) ||
                        (m.media?.isVideo == true && m.media.file != null && m.media.speech == null && m.media.error == null)
                    )
            }.map { c.name to it }
        }
        if (todo.isEmpty()) return
        val model = Models.speech(this) ?: return
        val p = Pipeline(this)
        pipeline = p
        val handle = p.openWhisper(model)
        try {
            todo.forEachIndexed { i, (name, m) ->
                progress("מקשיבים להודעות קוליות (${i + 1} מתוך ${todo.size})…", i.toFloat() / todo.size)
                if (m.voice == null) {
                    // Listened to first: updateMessage holds the chats' lock.
                    val video = listenToVideo(p, handle, m.media!!, settings)
                    Chats.updateMessage(this, name, m) { it.copy(media = video) }
                    Jobs.changes.value++
                    return@forEachIndexed
                }
                val voice = try {
                    val text = p.transcribeText(handle, Uri.fromFile(java.io.File(Chats.voiceDir(this), m.voice!!.file!!)), settings)
                    m.voice.copy(transcript = text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "voice message failed: ${m.voice?.file}", e)
                    m.voice!!.copy(error = "לא הצלחנו להקשיב להודעה הזו")
                }
                Chats.updateMessage(this, name, m) { it.copy(voice = voice) }
                Jobs.changes.value++
            }
        } finally {
            p.closeWhisper(handle)
            pipeline = null
        }
    }

    /** What's said in a short video ("" if it has no sound); a longer one isn't listened to. */
    private fun listenToVideo(p: Pipeline, handle: Long, video: MediaNote, settings: Settings): MediaNote {
        val f = java.io.File(Chats.mediaDir(this), video.file!!)
        if ((Chats.durationSeconds(f) ?: 0) > Chats.MAX_VIDEO_SECONDS) return video.copy(error = Chats.VIDEO_TOO_LONG)
        return try {
            video.copy(speech = p.transcribeText(handle, Uri.fromFile(f), settings).trim())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A video without sound: nothing said, its picture is still read.
            if (e.message == "no audio track") video.copy(speech = "")
            else video.copy(error = "לא הצלחנו להקשיב לסרטון").also { Log.e(TAG, "video failed: ${video.file}", e) }
        }
    }

    /** Google documents linked in the messages (Links), opened: their text; a
     *  Drive PDF or picture is read next, by readMedia. Not if it's turned off. */
    private fun readLinks(job: Jobs.ChatJob, settings: Settings, progress: (String, Float) -> Unit) {
        if (!settings.openLinks) return
        val chats = job.chat?.let { listOfNotNull(Chats.load(this, it)) } ?: Chats.all(this)
        val todo = chats.flatMap { c ->
            c.messages.filter { m -> m.time >= job.since && m.media == null && m.voice == null }
                .mapNotNull { m -> Links.find(m.text)?.let { Triple(c.name, m, it) } }
        }
        todo.forEachIndexed { i, (name, m, url) ->
            progress("פותחים קישורים (${i + 1} מתוך ${todo.size})…", i.toFloat() / todo.size)
            val note = Links.open(this, m.time, url)
            Chats.updateMessage(this, name, m) { it.copy(media = note) }
            Jobs.changes.value++
        }
        // The sign-up sheets linked lately, as they are now: "להירשם" comes and goes with them.
        chats.forEach { c -> runCatching { Links.refreshSignUps(this, c.name) }.onFailure { Log.w(TAG, "couldn't read the sign-up sheets again", it) } }
    }

    /** Pictures and documents: their text, by Gemma's vision part; a video by
     *  its middle frame; Word, Excel and PowerPoint files without it (Documents). */
    private fun readMedia(job: Jobs.ChatJob, settings: Settings, progress: (String, Float) -> Unit) {
        val chats = job.chat?.let { listOfNotNull(Chats.load(this, it)) } ?: Chats.all(this)
        val all = chats.flatMap { c ->
            c.messages.filter { m ->
                m.time >= job.since && m.media?.file != null && m.media.text == null && m.media.error == null
            }.map { c.name to it }
        }
        val (texts, todo) = all.partition { (_, m) -> Documents.canRead(m.media!!.file!!) }
        texts.forEach { (name, m) ->
            val f = java.io.File(Chats.mediaDir(this), m.media!!.file!!)
            val text = runCatching { Documents.read(f) }.onFailure { Log.w(TAG, "couldn't read ${f.name}", it) }.getOrNull()
            Chats.updateMessage(this, name, m) {
                it.copy(media = it.media!!.copy(
                    text = text?.takeIf { t -> t.isNotBlank() },
                    error = when {
                        text == null -> Chats.UNREADABLE
                        text.isBlank() -> "אין בו טקסט לקרוא"
                        else -> null
                    },
                ))
            }
            Jobs.changes.value++
        }
        if (todo.isEmpty()) return
        val model = Models.summaryModelFile(this) ?: return
        val vision = Models.visionModelFile(this) ?: return
        // A video is read by its middle frame; one without a frame can't be.
        val frames = todo.associate { (_, m) ->
            m to m.media!!.takeIf { it.isVideo }?.let { Chats.videoFrame(this, java.io.File(Chats.mediaDir(this), it.file!!)) }
        }
        val readable = todo.filter { (_, m) -> !m.media!!.isVideo || frames[m] != null }
        (todo - readable.toSet()).forEach { (name, m) ->
            Chats.updateMessage(this, name, m) { it.copy(media = it.media!!.copy(error = "לא הצלחנו לראות את הסרטון")) }
        }
        if (readable.isEmpty()) return
        val r = ImageReader(this, model, vision, Device.summaryThreads())
        imageReader = r
        try {
            val results = r.read(readable.map { (_, m) -> frames[m] ?: java.io.File(Chats.mediaDir(this), m.media!!.file!!) }, progress)
            readable.zip(results).forEach { (item, result) ->
                val (name, m) = item
                Chats.updateMessage(this, name, m) {
                    it.copy(media = it.media!!.copy(
                        text = result.getOrNull(),
                        error = result.exceptionOrNull()?.let { Chats.UNREADABLE },
                    ))
                }
            }
        } finally {
            frames.values.forEach { it?.delete() }
            imageReader = null
            Jobs.changes.value++
        }
    }

    /** The topics `name`'s messages from `since` are about, offered in their settings (TopicAlerts.suggest). */
    private fun suggestTopics(name: String, since: Long) {
        val modelFile = Models.summaryModelFile(this) ?: return
        val chat = Chats.load(this, name) ?: return
        val messages = chat.messages.filter { it.time >= since }
        try {
            if (messages.isEmpty()) {
                TopicAlerts.saveSuggested(this, name, emptyList())
                return
            }
            val (_, lines) = Chats.summaryInput(chat, messages, true, "", emptyList(), MyVoice.load(this).name)
            val s = Summarizer(this, modelFile, Device.summaryThreads())
            summarizer = s
            progressForChat(name, Jobs.Work.MESSAGES)("מחפשים נושאים בהודעות…", 0.5f)
            TopicAlerts.saveSuggested(this, name, TopicAlerts.suggest(TopicAlerts.where(chat), lines) { system, user -> s.ask(system, user, 120, Summarizer.CONTEXT_TOKENS) })
        } catch (e: CancellationException) {
            Log.i(TAG, "finding topics cancelled $name")
        } catch (e: Throwable) {
            Log.e(TAG, "finding topics failed $name", e)
            TopicAlerts.saveSuggested(this, name, emptyList())
        } finally {
            summarizer = null
            Jobs.changes.value++
        }
    }

    private fun summarizeChat(name: String, since: Long, until: Long, settings: Settings, progress: (String, Float) -> Unit) {
        val modelFile = Models.summaryModelFile(this) ?: return
        val chat = Chats.load(this, name) ?: return
        val messages = chat.messages.filter { it.time in since..until }
        if (messages.isEmpty()) return
        // Always Hebrew, the app's language: English messages too.
        val hebrew = true
        val profile = Profiles.load(this, name)
        if (profile.show == ContactProfile.Show.ALERT && profile.focus.isNotBlank()) {
            watchChat(chat, messages, profile, modelFile, settings, progress)
            return
        }
        // What's saved, numbered: the messages may cancel or move some of it.
        val open = Chats.openItems(chat, source = "", from = messages.first().time, to = messages.last().time)
        // A group about family members: what's for them is the user's.
        val family = if (chat.group) Family.of(this, name) else emptyList()
        // Whose lines of a long document come first: the user's, their family's.
        val names = MyVoice.load(this).name.split(' ') + family.ifEmpty { Family.all(this) }.flatMap { it.names }
        // A minute's quiet is enough (ChatSummaryJob): the conversation's earlier part, summarized
        // already, is read with these. Going on from a summary of the last half hour, it's written
        // again whole (rolling); otherwise its last messages are context. (The user's, 4.11.2026.)
        val rolling = Chats.rolling(chat, messages)
        val earlier = Chats.earlier(chat, messages, rolling)
        // With a line at each break of an hour, so talks hours apart aren't read as one (7.11.2026, TopicsMacTest).
        val (header, lines) = Chats.summaryInput(
            chat, messages, hebrew, profile.about, open, MyVoice.load(this).name, profile.shopping, Family.describe(family), names, earlier,
            breaks = true,
        )
        val s = Summarizer(this, modelFile, Device.summaryThreads())
        summarizer = s
        // "רק התראות על נושאים": the new messages looked through for the topics first (TopicAlerts).
        if (profile.alertsOn) TopicAlerts.check(this, s, name, chat, profile, Chats.newLines(lines)) { TopicAlerts.timeOf(it, messages) ?: messages.last().time }
        val asEarlier = when {
            rolling != null -> Summarizer.Earlier.ROLLING
            earlier.isNotEmpty() -> Summarizer.Earlier.CONTEXT
            else -> Summarizer.Earlier.NONE
        }
        // Today's, or the Planner's (agents, a beta in מתקדם), with the same prompt.
        val (system, user) = Summarizer.chatPrompt(header, lines, hebrew, profile.summaryFocus, "", open.isNotEmpty(), chat.group, chat.service, asEarlier)
        val r = io.github.tpinchasi.perfectspouse.agents.Agents.chat(this, s, name, system, user, open, hebrew, { progress("מסכמים…", it) }) {
            s.summarizeChat(
                header, lines, hebrew, profile.summaryFocus, "", progress, changes = open.isNotEmpty(), group = chat.group, service = chat.service,
                earlier = asEarlier,
            )
        }
        val (text, parsedAll) = Chats.parseTasks(r.text)
        // Only the new messages': the earlier ones' were made when they were summarized.
        val read = Chats.notFromEarlier(parsedAll, earlier, messages, MyVoice.load(this).name)
        // What names them, asked about on its own (Family).
        val about = Family.aboutThem(messages, family)
        val all = if (about.isEmpty()) read else try {
            Family.withAnswer(read, Family.ask(this, family, chat, about), family)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "asking about the family failed", e)
            read
        }
        // A service's: only what its message asks (ServiceTasks), not its buttons and options.
        val sent = Chats.withoutSent(all, messages, MyVoice.load(this).name)
            .let { if (chat.service && !profile.noReminders) ServiceTasks.check(s, lines, it) else it }
        // Words heard or read rather than typed (voice notes, pictures, videos):
        // misheard ones repaired, or the item left out (Misheard).
        val heardOrRead = messages.any { it.voice?.transcript != null || it.media?.text != null || !it.media?.speech.isNullOrEmpty() }
        val parsed = (if (heardOrRead) Misheard.items(this, s, sent, emptyList(), name) else sent)
            // None of its words in what was read: the summary's own, left out (Grounded) — before a list or the shopping list takes it.
            .let { Grounded.check(this, it, header + "\n" + lines.joinToString("\n"), name) }
        // A cancellation only if the messages say one (the model may see one that isn't): in a word, or
        // asked (SavedChanges.backed). What the summary lists again at a time they say: moved (relisted).
        val said = Chats.newLines(lines).joinToString("\n")
        val asked = mutableListOf<String>()
        val changes = (
            SavedChanges.backed(Misheard.asker(s), Chats.parseChanges(r.text, open), said, asked::add) +
                if (earlier.isEmpty()) emptyList() else SavedChanges.relisted(parsedAll, open, earlier.first().time, messages.first().time, said)
            ).distinctBy { it.task.id }
        if (asked.isNotEmpty()) Trail.note(this, "changes ($name): " + asked.joinToString("; "))
        Chats.applyChanges(this, name, changes)
        // Their sentences while their shopping list is open: what they add to it (Shopping.fromSentences).
        if (!chat.group && !chat.service) Shopping.fromSentences(this, s, name, messages)
        // What one of the user's lists takes, on it; things to buy, if
        // they're marked, on the shopping list; both instead of tasks.
        val listed = if (profile.noReminders) Chats.withoutChanged(parsed, changes)
        else Lists.fromTasks(this, s, name, Chats.withoutChanged(parsed, changes), MyVoice.load(this).name, messages.last().time)
        val kept = Shopping.fromTasks(
            this, name, listed, MyVoice.load(this).name, messages.last().time,
            messages.filter { it.sender != null }.joinToString("\n") { it.voice?.transcript ?: it.text },
            header + "\n" + lines.joinToString("\n"),
        )
        // "רק סיכומים", "בלי התראות": no reminders from them.
        val tasks = if (profile.noReminders) emptyList() else kept.filter(profile::keepsKind)
        // Each with the messages it came from; an event the same as one saved
        // on its day (anyone's) isn't made again (Dedup).
        val sourced = Chats.withSources(tasks, messages, MyVoice.load(this).name)
        // Who's to do each, and whether a time was said for it (MessageTasks).
        val day = java.time.Instant.ofEpochMilli(messages.last().time).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val me = MyVoice.load(this).name
        val whose = MessageTasks.check(this, s, sourced, chat, open, me, day)
        // The last check, on each of the user's (RealTask): a task, not sure (to review), or not one.
        val sure = RealTask.check(this, Misheard.asker(s), whose, me, name) { t -> t.sources.map { l -> if (me.isNotBlank() && l.startsWith("$me: ")) "אני: " + l.removePrefix("$me: ") else l } }
            // From a forwarded message only: the user's only if the one who passed it on asked so (Forwarded).
            .let { Forwarded.check(this, Misheard.asker(s), it, messages, me, name) }
            // "אילו אירועים / משימות לשמור?": each asked about the words written for its kind (Wanted).
            .let { Wanted.check(this, Misheard.asker(s), it, profile, me, name) }
            // An event over already (a chat summarized late): nothing to remember it for (Over).
            .let { Over.check(this, it, name) }
        val checked = Dedup.run(this, s, name, sure, progress = { progress(it, 0.97f) }) {
            it.person == name && it.task.source == "" && it.task.from >= messages.first().time && it.task.to <= messages.last().time
        }
        Dedup.apply(this, checked.changed)
        val had = Chats.load(this, name)?.tasks.orEmpty().map { it.id }.toSet()
        Chats.saveSummary(
            this, name,
            ChatSummary(
                text, r.model, r.ms, r.passes, rolling?.from ?: messages.first().time, messages.last().time,
                (rolling?.messages ?: 0) + messages.size, r.loadMs,
            ),
            checked.tasks,
            Chats.parseNotes(r.text),
            family.flatMap { it.names }.toSet(),
            replaces = rolling, tasksFrom = messages.first().time, tasksTo = messages.last().time,
        )
        // New ones a sharing group's rule takes: shared with it (Sharing).
        Sharing.assign(this, s, name, Chats.load(this, name)?.tasks.orEmpty().filter { it.id !in had })
        notifyChatDone(name, changes, from = messages.first().time)
    }

    /**
     * "רק מה שביקשתי לדעת" (Watch): instead of a summary, every message about
     * what the user asked to know, on their page. No reminders, events or
     * details, and no notification: only tasks and events created are
     * notified, and reminders (22.10.2026: an alert on "הבית, הילדים, קניות
     * ותוכניות משותפות" was a summary by another name).
     */
    private fun watchChat(chat: Chat, messages: List<ChatMessage>, profile: ContactProfile, modelFile: java.io.File, settings: Settings, progress: (String, Float) -> Unit) {
        val (_, lines) = Chats.summaryInput(chat, messages, true, profile.about, emptyList(), MyVoice.load(this).name)
        val s = Summarizer(this, modelFile, Device.summaryThreads())
        summarizer = s
        val t0 = SystemClock.elapsedRealtime()
        val found = Watch.ask(s, profile.focus, chat, lines) { f -> progress("מחפשים את מה שביקשת לדעת…", f) }
        Chats.saveSummary(
            this, chat.name,
            ChatSummary(Watch.summaryText(found), modelFile.name, SystemClock.elapsedRealtime() - t0, Watch.parts(lines).size,
                messages.first().time, messages.last().time, messages.size),
            emptyList(),
        )
        Log.i(TAG, "watched ${messages.size} messages: ${found.size} found")
    }

    private fun progressForChat(chat: String?, work: Jobs.Work): (String, Float) -> Unit = { stage, fraction ->
        Jobs.running.value = Jobs.Running(Jobs.CHAT, chat ?: "", stage, fraction, chat = chat ?: "", work = work)
    }

    /** `changes`: what the messages cancelled or moved, said in the notification. */
    /** `from`: where these messages begin, in a summary written again whole (rolling): what came
     *  before was told of then. */
    private fun notifyChatDone(chat: String, changes: List<Change> = emptyList(), from: Long? = null) {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_CHAT, chat)
            .putExtra(MainActivity.EXTRA_SUMMARY, true)
        val open = PendingIntent.getActivity(
            this, chat.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val c = Chats.load(this, chat) ?: return
        val summary = c.summary ?: return
        val since = from ?: summary.from
        val owner = MyVoice.load(this).name
        // What's for an event goes with it (Chats.eventFor): not a reminder of its own.
        val fromThis = c.tasks.filter {
            !it.done && it.source.isEmpty() && it.from >= since && it.to <= summary.to && Reminders.isMine(it, owner) && Chats.eventOf(it, c.tasks) == null
        }
        val those = c.messages.filter { it.time in since..summary.to }
        val email = those.isNotEmpty() && those.all { it.email }
        if (c.service) {
            notifyServiceDone(chat, fromThis, c.tasks, open, changedLines(changes), email)
            return
        }
        // A sign-up sheet to sign up in (Links.offered: free rows, no turn taken here, not ignored), not told of yet.
        val sheets = Links.offered(c).filter { it.media?.notified == false }
        val signUp = sheets.map { Links.offer(it) }
        val changed = changedLines(changes) + listOfNotNull(Shopping.line(Shopping.addedFrom(this, chat, since, summary.to))) +
            Lists.lines(Lists.addedFrom(this, chat, since, summary.to)) + signUp
        val profile = Profiles.load(this, chat)
        // "רק מה שביקשתי לדעת" creates nothing (watchChat); "בלי התראות": none.
        if (profile.show == ContactProfile.Show.ALERT || Watch.saysNoNotifications(profile.remind)) return
        // Only a task or an event created, whatever was chosen: a summary with
        // nothing to do was "simply annoying" (18.10.2026); and only that, not
        // a change (22.10.2026: "only notifications about created events, and
        // about events and tasks scheduled to now"). The rest is on their page
        // and in "מה חדש". The one exception, asked for on 24.10.2026: a sheet
        // to sign up in, told of once, on its own when nothing was created.
        if (fromThis.isEmpty()) {
            sheets.forEach { notifySignUp(chat, it) }
            told(chat, sheets)
            return
        }
        val sms = those.all { it.sms }
        val id = 2_000_000 + (chat.hashCode() and 0xFFFF)
        val fromSummary = c.tasks.filter { it.source.isEmpty() && it.from >= since && it.to <= summary.to }
        val signUpAction = if (sheets.isEmpty()) null else Notification.Action.Builder(
            null, "להירשם",
            PendingIntent.getActivity(
                this, 6_000 + (chat.hashCode() and 0xFFF),
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(MainActivity.EXTRA_CHAT, chat),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        ).build()
        notifyNew(
            Dates.bidi(chat) + if (email) " · מייל" else if (sms) " · SMS" else " · וואטסאפ",
            fromThis, c.tasks, open, id, changed, listOfNotNull(remindAction(fromThis), signUpAction) + shareActions(chat, fromSummary, id),
        )
        told(chat, sheets)
    }

    /** `sheets` told of (in a notification of their own, or a summary's): not again (MediaNote.notified). */
    private fun told(chat: String, sheets: List<ChatMessage>) {
        sheets.forEach { m -> Chats.updateMessage(this, chat, m) { it.copy(media = it.media?.copy(notified = true)) } }
    }

    /**
     * A sheet to sign up in, linked in `chat`'s messages (Links.offered), on
     * its own: its name, what's free, who's down already; "להירשם" opens it
     * (MainActivity.EXTRA_SIGN_UP). Once per sheet (`told`). Asked for,
     * 24.10.2026: until then it was only a line in a summary's notification.
     */
    private fun notifySignUp(chat: String, m: ChatMessage) {
        if (!Settings.load(this).notifySummaries) return
        val id = 7_000_000 + (GoogleSheets.id(m.media?.source.orEmpty()).hashCode() and 0xFFFF)
        val open = PendingIntent.getActivity(
            this, id,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_CHAT, chat).putExtra(MainActivity.EXTRA_SIGN_UP, m.time),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val free = Dates.plural(m.media?.free ?: 0, "מקום פנוי אחד", "2 מקומות פנויים", "{n} מקומות פנויים")
        val lines = listOfNotNull(free, m.media?.mine?.let { "כבר רשומים: $it" }, Dates.bidi(chat))
        val n = Notification.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.launcher_bg))
            .setContentTitle("אפשר להירשם בגיליון ״${m.media?.name ?: "שנשלח"}״")
            .setContentText(free + " · " + Dates.bidi(chat))
            .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "להירשם", open).build())
            .build()
        getSystemService(NotificationManager::class.java).notify(id, n)
    }

    /** What changed, for a notification: an event's only, in the designer's words (UX review round 3,
     *  27.10.2026: NT4): "לא מתקיים …", "מועד … השתנה · יום ראשון 18.10". */
    private fun changedLines(changes: List<Change>): List<String> = changes.filter { it.task.event }.map { ch ->
        if (ch.cancelled) "לא מתקיים " + ch.task.what
        else "מועד " + ch.task.what + " השתנה · " + (if (ch.timed) Dates.dayAndTime(ch.at!!) else Dates.day(ch.at!!))
    }

    /** A service's SMS or email (a clinic's appointment) became reminders:
     *  say what was added, and when they'll be reminded — nothing if nothing
     *  was; with "להפסיק לנטר", to stop reading the sender and delete what was kept (BlockSender). */
    private fun notifyServiceDone(
        chat: String, added: List<ChatTask>, all: List<ChatTask>, open: PendingIntent, changed: List<String> = emptyList(), email: Boolean = false,
    ) {
        if (added.isEmpty() || !Settings.notifies(this)) return
        fun line(t: ChatTask) = itemLine(t, all)
        val first = added.sortedBy { if (it.event) 0 else 1 }.firstOrNull()
        val text = Dates.bidi(chat) + if (email) " · במייל" else " · ב-SMS"
        val id = 2_000_000 + (chat.hashCode() and 0xFFFF)
        val block = PendingIntent.getBroadcast(
            this, id, Intent(this, BlockSender::class.java).putExtra(BlockSender.EXTRA_SENDER, chat).putExtra(BlockSender.EXTRA_NOTIFICATION, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // The first time: why a sender nobody chose is read, and how to stop it
        // (it's read until blocked, not chosen first; asked for, 19.10.2026).
        val hints = getSharedPreferences("hints", MODE_PRIVATE)
        val hint = if (hints.getBoolean("serviceBlock", false)) null
        else "מכל שולח שלא בחרת נקראים רק תורים, תשלומים ומועדים. לא צריך את ההודעות שלו? ״להפסיק לנטר״ כאן למטה."
        if (hint != null) hints.edit().putBoolean("serviceBlock", true).apply()
        val n = Notification.Builder(this, Reminders.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.launcher_bg))
            .setContentTitle(first?.let { "נוסף: " + line(it) } ?: changed.first())
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText((added.map { "נוסף: " + line(it) } + changed + text + listOfNotNull(hint)).joinToString("\n")))
            .setAutoCancel(true)
            .setContentIntent(open)
            .apply { remindAction(added)?.let { addAction(it) } }
            .addAction(Notification.Action.Builder(null, "להפסיק לנטר", block).build())
            .build()
        getSystemService(NotificationManager::class.java).notify(id, n)
    }

    /** What's being done, in "מה קורה עכשיו" (not in the notification: workingNotification). */
    private fun progressFor(recording: Recording, summarizing: Boolean = false): (String, Float) -> Unit {
        val who = Settings.load(this).personFor(recording.contact ?: recording.title)
        return { stage, fraction -> Jobs.running.value = Jobs.Running(recording.id, who, stage, fraction, summarizing = summarizing) }
    }

    /** Adds an on-device summary to a saved transcript, if summaries are on
     *  (or `force`, for the Summarize button) and the model is downloaded.
     *  A failure leaves the transcript as it is. */
    /** Returns what the call cancelled or moved (said in its notification). */
    private fun summarize(recording: Recording, transcript: Transcript, settings: Settings, force: Boolean): List<Change> {
        var changes = emptyList<Change>()
        if (!force && !settings.summaries) return changes
        val modelFile = Models.summaryModelFile(this) ?: return changes
        val s = Summarizer(this, modelFile, Device.summaryThreads())
        summarizer = s
        try {
            // The contact's About text, and their reminders list (Chats), by
            // their name in the user's contacts.
            val contact = recording.contact?.let { settings.contactFor(it) ?: it } ?: recording.title
            val profile = Profiles.load(this, contact)
            // What's saved with them: the call may cancel or move some of it.
            val open = Chats.load(this, contact)?.let { Chats.openItems(it, source = Chats.callSource(recording)) }.orEmpty()
            val r = s.summarize(recording, transcript, profile, MyVoice.load(this).name, progressFor(recording, summarizing = true), open)
            val (text, read) = Chats.parseTasks(r.text)
            // What I said is background, not mine to do.
            val said = Chats.withoutSaid(read, transcript.segments, transcript.speakers, MyVoice.load(this).name)
            // Misheard words: repaired, written again from what was said, or left out (Misheard);
            // then who's to do each, and whether a time was said for it (CallTasks).
            val sentences = Misheard.sentences(transcript, MyVoice.load(this).name)
            val parsed = CallTasks.check(
                this, s, Misheard.items(this, s, said, sentences, recording.fileName), sentences, recording.time.toLocalDate(), recording.fileName, open,
                recording.time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
            ).let { checkedTasks ->
                // The last check, on each of the user's (RealTask), with the sentences it came from.
                RealTask.check(this, Misheard.asker(s), checkedTasks, MyVoice.load(this).name, recording.fileName) { t -> CallTasks.lines(t, sentences) }
            }
            // A cancellation only if the call says one: in a word, or asked (SavedChanges.backed).
            val words = transcript.segments.joinToString(" ") { it.text }
            val asked = mutableListOf<String>()
            changes = SavedChanges.backed(Misheard.asker(s), Chats.parseChanges(r.text, open), words, asked::add)
            if (asked.isNotEmpty()) Trail.note(this, "changes (${recording.fileName}): " + asked.joinToString("; "))
            Chats.applyChanges(this, contact, changes)
            val start = recording.time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val listed = if (profile.noReminders) Chats.withoutChanged(parsed, changes)
            else Lists.fromTasks(this, s, contact, Chats.withoutChanged(parsed, changes), MyVoice.load(this).name, start)
            val kept = Shopping.fromTasks(this, contact, listed, MyVoice.load(this).name, start)
            // An event the same as one saved on its day (anyone's) isn't made again (Dedup).
            val checked = Dedup.run(this, s, contact, if (profile.noReminders) emptyList() else Over.check(this, Wanted.check(this, Misheard.asker(s), kept.filter(profile::keepsKind), profile, MyVoice.load(this).name, recording.fileName), recording.fileName), progress = { progressFor(recording, summarizing = true)(it, 0.97f) }) {
                it.person == contact && it.task.source == Chats.callSource(recording)
            }
            Dedup.apply(this, checked.changed)
            val tasks = checked.tasks
            // "רק התראות על נושאים": the call looked through for the topics (TopicAlerts).
            if (profile.alertsOn) {
                val (_, callLines) = Summarizer.callInput(recording.title, recording.time, transcript, Summarizer.isHebrew(transcript), profile.about, MyVoice.load(this).name, emptyList())
                TopicAlerts.check(this, s, contact, Chats.load(this, contact) ?: Chat(contact), profile, callLines) { start }
            }
            // "רק התראה על מה שחשוב לי": what the call said about it, on top (Watch).
            val found = if (profile.show == ContactProfile.Show.ALERT && profile.focus.isNotBlank()) {
                val (_, callLines) = Summarizer.callInput(recording.title, recording.time, transcript, Summarizer.isHebrew(transcript), profile.about, MyVoice.load(this).name, emptyList())
                Watch.ask(s, profile.focus, Chat(contact), callLines)
            } else {
                emptyList()
            }
            // Re-read in case the transcript changed meanwhile (e.g. speakers renamed).
            val latest = Store.load(this, recording) ?: transcript
            val shown = if (found.isEmpty()) text else Watch.summaryText(found) + "\n\n" + text
            Store.save(this, recording, latest.copy(summary = Summary(shown, r.model, r.ms, r.passes)))
            val had = Chats.load(this, contact)?.tasks.orEmpty().map { it.id }.toSet()
            Chats.saveCallReminders(this, contact, recording, tasks, Chats.parseNotes(r.text))
            Sharing.assign(this, s, contact, Chats.load(this, contact)?.tasks.orEmpty().filter { it.id !in had })
        } catch (e: CancellationException) {
            Log.i(TAG, "summary cancelled ${recording.fileName}")
        } catch (e: Throwable) {
            Log.e(TAG, "summary failed ${recording.fileName}", e)
            Store.saveSummaryError(this, recording, e.message ?: e.toString())
        } finally {
            summarizer = null
            Jobs.changes.value++
        }
        return changes
    }

    /** "מה קורה עכשיו" (ui/WorkScreen.kt). */
    private fun openWorkIntent(): PendingIntent = PendingIntent.getActivity(
        this, 2,
        Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_WORK, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openAppIntent(recording: Recording?): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        recording?.let { intent.putExtra(MainActivity.EXTRA_RECORDING_ID, it.id) }
        return PendingIntent.getActivity(
            this, recording?.id?.toInt() ?: 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /**
     * The notification Android requires while the app works in the
     * background (a foreground service): one quiet line, the same throughout,
     * at the least importance (no icon in the status bar). Until 21.10.2026 it
     * said what was being done and for whom ("מסכמים את השיחה… · חיים שלי"),
     * with a progress bar — "annoying, and of no value". What's being done is
     * in "מה קורה עכשיו", a tap away (and "לעצור הכול" there). Deferred:
     * work done within 10 seconds never shows it.
     */
    private fun workingNotification(): Notification =
        Notification.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.launcher_bg))
            .setContentTitle(getString(R.string.app_name))
            .setContentText(WORKING)
            .setOngoing(true)
            .setContentIntent(openWorkIntent())
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_DEFERRED) }
            .build()

    /** A call's summary is ready: its first sentence, and how many reminders it brought. */
    private fun notifyDone(recording: Recording, changes: List<Change> = emptyList()) {
        val summary = Store.load(this, recording)?.summary ?: return  // not summarized (yet): nothing to tell
        val settings = Settings.load(this)
        val person = settings.personFor(recording.contact ?: recording.title)
        val owner = MyVoice.load(this).name
        val source = Chats.callSource(recording)
        // The call's reminders and events for the user. A reminder that goes
        // with an event (Chats.eventOf) is told with it, unless the event is
        // from an earlier call or chat: then only this tells of it.
        val mine = Chats.load(this, person)?.tasks
            ?.let { all -> all.filter { !it.done && it.source == source && Reminders.isMine(it, owner) && Chats.eventOf(it, all)?.source != source } }.orEmpty()
        val start = recording.time.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val changed = changedLines(changes) + listOfNotNull(Shopping.line(Shopping.addedFrom(this, person, start, start + recording.durationMs))) +
            Lists.lines(Lists.addedFrom(this, person, start, start + recording.durationMs))
        // The user was on the call: what was said isn't news, only what it
        // brought them (a reminder, an event, a change) is. A summary alone
        // ("השיחה הייתה קצרה מאוד ולא התקיימה שיחה משמעותית", five of seven
        // on 14.10.2026) is in "מה חדש" and on their page — "רק סיכומים"
        // too, since 18.10.2026, as with messages.
        val profile = Profiles.load(this, person)
        // "רק מה שביקשתי לדעת": what the call said about it is on their page; nothing is created, so nothing notified.
        if (profile.show == ContactProfile.Show.ALERT) return
        if (Watch.saysNoNotifications(profile.remind)) return
        if (mine.isEmpty()) return
        val id = recording.id.toInt() + 1000
        val all = Chats.load(this, person)?.tasks.orEmpty()
        val fromCall = all.filter { it.source == source }
        notifyNew(Dates.bidi(person) + " · שיחה", mine, all, openAppIntent(recording), id, changed, listOfNotNull(remindAction(mine)) + shareActions(person, fromCall, id))
    }

    /**
     * "להזכיר לי" on a notification that told of new tasks without a reminder
     * (a task rings only if the user wants it to, 19.10.2026): one, its sheet
     * asking when; more, the list, at the first of them.
     */
    private fun remindAction(tasks: List<ChatTask>): Notification.Action? {
        val bare = tasks.filter { !it.event && !it.done && it.due == null }
        val first = bare.firstOrNull() ?: return null
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_REMINDER, first.id)
            .putExtra(MainActivity.EXTRA_ASK, bare.size == 1)
        val pi = PendingIntent.getActivity(this, 3_000 + (first.id.hashCode() and 0xFFFF), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(null, if (bare.size == 1) "להזכיר לי" else "להוסיף תזכורות", pi).build()
    }

    /**
     * "לשתף עם ״הבית״": of the summary's new tasks, what a sharing group's
     * rule suggests (Sharing.suggest), shared with one tap (SharingReceiver);
     * nothing is shared by a rule without it (20.10.2026). Two groups at most.
     */
    private fun shareActions(chat: String, tasks: List<ChatTask>, notificationId: Int): List<Notification.Action> =
        Sharing.suggestedAmong(this, tasks.map { Sharing.taskRef(chat, it.id) }).take(2).mapIndexed { i, (g, refs) ->
            val intent = Intent(this, SharingReceiver::class.java).setAction(SharingReceiver.ACTION_SHARE)
                .putExtra(SharingReceiver.EXTRA_GROUP, g.id).putExtra(SharingReceiver.EXTRA_REFS, refs.toTypedArray())
                .putExtra(SharingReceiver.EXTRA_NOTIFICATION, notificationId)
            val pi = PendingIntent.getBroadcast(this, 5_000 + (notificationId and 0xFFF) * 2 + i, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            Notification.Action.Builder(null, "לשתף עם ״${g.name}״", pi).build()
        }

    /** A task or an event, for a notification: "פיקניק משפחות · יום שישי 11:00", with what's for it
     *  under it (`part`: "◦", indented, in a list of items, so it isn't taken for one of them). */
    private fun itemLine(t: ChatTask, all: List<ChatTask>, part: String = "\n• "): String = t.what + when {
        t.at != null -> " · " + (if (t.timed) Dates.dayAndTime(t.at) else Dates.day(t.at))
        t.due != null -> " · עד " + if (t.timed) Dates.dayAndTime(t.due) else Dates.day(t.due)
        else -> ""
    } + Chats.parts(t, all).filter { !it.done }.joinToString("") { part + it.what }

    /**
     * What the user has to do, from a chat or a call (`from`: "רזיאל ח 3 · וואטסאפ"):
     * the new tasks and events themselves ("אירוע חדש: פיקניק משפחות · יום שישי
     * 11:00"), then `extra` (what was cancelled or moved, added to a list, a
     * sheet to sign up in). Not the summary: until 21.10.2026 it led with the
     * summary's first sentence ("סיכום וואטסאפ · …"), "annoying, and of no
     * value"; the summary is on their page.
     */
    private fun notifyNew(
        from: String, items: List<ChatTask>, all: List<ChatTask>, open: PendingIntent, id: Int, extra: List<String> = emptyList(),
        actions: List<Notification.Action> = emptyList(),
    ) {
        if (!Settings.load(this).notifySummaries) return
        // Created ones only: `extra` is said with them, never alone.
        if (items.isEmpty()) return
        val sorted = items.sortedBy { if (it.event) 0 else 1 }
        val title = when {
            sorted.size == 1 -> (if (sorted[0].event) "אירוע חדש: " else "משימה חדשה: ") + itemLine(sorted[0], all).lineSequence().first()
            // "אירוע חדש ומשימה חדשה": "2 משימות ואירועים חדשים" for one of each read as two of each.
            else -> {
                val events = sorted.count { it.event }
                val e = Dates.plural(events, "אירוע חדש", "2 אירועים חדשים", "{n} אירועים חדשים")
                val t = Dates.plural(sorted.size - events, "משימה חדשה", "2 משימות חדשות", "{n} משימות חדשות")
                when (events) {
                    0 -> t
                    sorted.size -> e
                    else -> e + (if (t.first().isDigit()) " ו-" else " ו") + t
                }
            }
        }
        val lines = (if (sorted.size == 1) itemLine(sorted[0], all).lines().drop(1) else sorted.map { "• " + itemLine(it, all, "\n    ◦ ") }) +
            extra + from
        val n = Notification.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.launcher_bg))
            .setContentTitle(title)
            .setContentText(from)
            .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
            .setAutoCancel(true)
            .setContentIntent(open)
            .apply { actions.take(3).forEach { addAction(it) } }
            .build()
        getSystemService(NotificationManager::class.java).notify(id, n)
    }
}

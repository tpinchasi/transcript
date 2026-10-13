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
        private const val EXTRA_IDS = "ids"
        private const val EXTRA_SUMMARY_ONLY = "summary_only"
        private const val EXTRA_NAMES_ONLY = "names_only"
        private const val EXTRA_AUTO = "auto"
        private const val ACTION_CALL = "call"
        private const val EXTRA_CALL_START = "call_start"
        private const val ACTION_CHAT = "chat"
        private const val EXTRA_CHAT = "chat"
        private const val EXTRA_SINCE = "since"
        private const val EXTRA_UNTIL = "until"
        const val CHANNEL_PROGRESS = "progress"
        const val CHANNEL_DONE = "done"
        const val CHANNEL_HEALTH = "health"
        private const val NOTIF_PROGRESS = 1
        /** While the summary model is kept loaded with nothing to do: check
         *  for new work this often. */
        private const val IDLE_POLL_MS = 1000L
        /** The ongoing notification's text when there's nothing more to say. */
        private const val WORKING = "פועל ברקע"

        fun enqueue(context: Context, ids: List<Long>, auto: Boolean = false) {
            context.startForegroundService(
                Intent(context, TranscribeService::class.java)
                    .setAction(ACTION_ENQUEUE)
                    .putExtra(EXTRA_IDS, ids.toLongArray())
                    .putExtra(EXTRA_AUTO, auto),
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
        fun summarize(context: Context, ids: List<Long>) {
            context.startForegroundService(
                Intent(context, TranscribeService::class.java)
                    .setAction(ACTION_ENQUEUE)
                    .putExtra(EXTRA_IDS, ids.toLongArray())
                    .putExtra(EXTRA_SUMMARY_ONLY, true),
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
         *  up to `until` — or, `auto`, the ones after its last summary. */
        fun chat(context: Context, chat: String?, since: Long = 0, auto: Boolean = false, until: Long = Long.MAX_VALUE) {
            context.startForegroundService(
                Intent(context, TranscribeService::class.java)
                    .setAction(ACTION_CHAT)
                    .putExtra(EXTRA_CHAT, chat)
                    .putExtra(EXTRA_SINCE, since)
                    .putExtra(EXTRA_UNTIL, until)
                    .putExtra(EXTRA_AUTO, auto),
            )
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, TranscribeService::class.java).setAction(ACTION_CANCEL))
        }

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, "עבודה ברקע", NotificationManager.IMPORTANCE_LOW),
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_DONE, "סיכומים חדשים", NotificationManager.IMPORTANCE_DEFAULT),
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_HEALTH, "דברים שצריך לתקן", NotificationManager.IMPORTANCE_DEFAULT),
            )
            Reminders.createChannel(context)
        }
    }

    // Guarded by Jobs: whether a worker thread is draining the queue, and the
    // latest start id (so a finishing worker never stops the service out
    // from under a request that arrived meanwhile — see stopSelf(startId)).
    private var workerRunning = false
    private var lastStartId = 0
    @Volatile private var pipeline: Pipeline? = null
    @Volatile private var summarizer: Summarizer? = null
    @Volatile private var imageReader: ImageReader? = null
    @Volatile private var callStartMs = 0L
    @Volatile private var liveSession: LiveSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    /** Memory is short: free the summary model now rather than when its time is up. */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW && level != TRIM_MEMORY_UI_HIDDEN) {
            SummaryModel.keepUntil = 0
            SummaryModel.freeIfIdle()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        SummaryModel.keepUntil = 0
        SummaryModel.freeIfIdle()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannels(this)
        try {
            startForeground(
                NOTIF_PROGRESS, progressNotification("מתחילים…", null, 0f),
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
                    if (intent.getBooleanExtra(EXTRA_AUTO, false)) {
                        Jobs.autoQueued.value = Jobs.autoQueued.value + ids
                    }
                    Jobs.queue.value = (Jobs.queue.value + ids.filter { it != Jobs.running.value?.recordingId }).distinct()
                }
                ACTION_CALL -> {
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
                        intent.getLongExtra(EXTRA_UNTIL, Long.MAX_VALUE),
                    )
                    // A chat's earlier messages (CatchUp) are summarized apart from its new ones.
                    Jobs.chats.value = Jobs.chats.value.filter { it.chat != job.chat || it.auto != job.auto } + job
                }
                ACTION_CANCEL -> {
                    Jobs.queue.value = emptyList()
                    Jobs.chats.value = emptyList()
                    Jobs.summaryOnly.value = emptySet()
                    Jobs.namesOnly.value = emptySet()
                    pipeline?.cancel()
                    summarizer?.cancel()
                    imageReader?.cancel()
                    SummaryModel.keepUntil = 0  // and free the summary model
                }
            }
            if (!workerRunning) {
                workerRunning = true
                Thread(::work, "transcribe").start()
            }
        }
        return START_NOT_STICKY
    }

    private fun work() {
        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CallTranscripts:transcribe")
            .apply { setReferenceCounted(false) }
        wakeLock.acquire(6 * 60 * 60 * 1000L)
        var idleShownUntil = 0L
        try {
            while (true) {
                // Call recordings first, then WhatsApp chats. With nothing
                // left, wait while the summary model is kept loaded.
                val job: Any? = synchronized(Jobs) {
                    Jobs.queue.value.firstOrNull()?.also { Jobs.queue.value = Jobs.queue.value.drop(1) }
                        ?: Jobs.chats.value.firstOrNull()?.also { Jobs.chats.value = Jobs.chats.value.drop(1) }
                        ?: if (SummaryModel.warm()) null else run {
                            SummaryModel.freeIfIdle()
                            workerRunning = false
                            Jobs.running.value = null
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf(lastStartId)
                            return
                        }
                }
                if (job == null) {
                    // Waiting costs no CPU: let the phone sleep meanwhile.
                    wakeLock.release()
                    Jobs.running.value = null
                    if (idleShownUntil != SummaryModel.keepUntil) {
                        idleShownUntil = SummaryModel.keepUntil
                        getSystemService(NotificationManager::class.java).notify(NOTIF_PROGRESS, modelLoadedNotification(idleShownUntil))
                    }
                    Thread.sleep(IDLE_POLL_MS)
                    continue
                }
                wakeLock.acquire(6 * 60 * 60 * 1000L)
                idleShownUntil = 0L
                if (job is Jobs.ChatJob) {
                    chat(job)
                    continue
                }
                val id = job as Long
                if (id == Jobs.LIVE_CALL) {
                    transcribeLive()
                    continue
                }
                val recording = runCatching { Recordings.get(this, id) }.getOrNull() ?: continue
                val auto = synchronized(Jobs) {
                    (id in Jobs.autoQueued.value).also { Jobs.autoQueued.value = Jobs.autoQueued.value - id }
                }
                if (auto && Store.has(this, recording)) continue  // already done live
                val summaryOnly = synchronized(Jobs) {
                    (recording.id in Jobs.summaryOnly.value).also { Jobs.summaryOnly.value = Jobs.summaryOnly.value - recording.id }
                }
                val namesOnly = synchronized(Jobs) {
                    (recording.id in Jobs.namesOnly.value).also { Jobs.namesOnly.value = Jobs.namesOnly.value - recording.id }
                }
                if (namesOnly) {
                    nameSpeakers(recording)
                } else if (summaryOnly) {
                    Store.load(this, recording)?.let { summarize(recording, it, Settings.load(this), force = true) }
                } else {
                    transcribe(recording, auto)
                }
            }
        } finally {
            wakeLock.release()
        }
    }

    /** Transcribes, then summarizes, a recording. Automatic runs give up on a
     *  recording after two runs that were cut short (see Store.startAttempt),
     *  so a call that crashes the app isn't retried again and again. */
    private fun transcribe(recording: Recording, auto: Boolean) {
        val settings = Settings.load(this)
        val model = Models.speech(this)
        if (model == null) {
            Store.saveError(this, recording, "חסר חלק מהאפליקציה. כדאי להתקין אותה מחדש.")
            Jobs.changes.value++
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
            val transcript = MyVoice.label(this, p.run(recording.uri, model, settings, progressFor(recording)), recording)
            // Save (and show) the transcript first; the summary follows.
            Store.save(this, recording, transcript)
            Jobs.changes.value++
            pipeline = null
            summarize(recording, transcript, settings, force = false)
            notifyDone(recording)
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
        // A call is going on: don't hold gigabytes of memory meanwhile.
        SummaryModel.freeIfIdle()
        val settings = Settings.load(this)
        val model = Models.speech(this) ?: return
        val p = Pipeline(this)
        pipeline = p
        var lastUpdate = 0L
        val progress: (String, Float) -> Unit = { stage, fraction ->
            Jobs.running.value = Jobs.Running(Jobs.LIVE_CALL, "", stage, fraction)
            val now = SystemClock.elapsedRealtime()
            if (now - lastUpdate > 1000) {
                lastUpdate = now
                // Neutral on purpose: the person isn't known yet, and
                // "transcribing" on screen during a call alarms people.
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIF_PROGRESS, progressNotification(WORKING, null, 0f))
            }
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
            summarize(r.recording, r.transcript, settings, force = false)
            notifyDone(r.recording)
        }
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
        val settings = Settings.load(this)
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
            readMedia(job.copy(since = since), settings, progressForChat(job.chat, Jobs.Work.PICTURES))
            job.chat?.let { summarizeChat(it, since, job.until, settings, progressForChat(job.chat, Jobs.Work.MESSAGES)) }
        } catch (e: CancellationException) {
            Log.i(TAG, "cancelled WhatsApp ${job.chat}")
        } catch (e: Throwable) {
            Log.e(TAG, "failed WhatsApp ${job.chat}", e)
        } finally {
            pipeline = null
            summarizer = null
            Jobs.changes.value++
        }
    }

    private fun transcribeVoice(job: Jobs.ChatJob, settings: Settings, progress: (String, Float) -> Unit) {
        val chats = job.chat?.let { listOfNotNull(Chats.load(this, it)) } ?: Chats.all(this)
        val todo = chats.flatMap { c ->
            c.messages.filter { m ->
                m.time >= job.since && m.voice?.file != null && m.voice.transcript == null && m.voice.error == null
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

    /** Pictures and documents: their text, by Gemma's vision part. */
    private fun readMedia(job: Jobs.ChatJob, settings: Settings, progress: (String, Float) -> Unit) {
        val chats = job.chat?.let { listOfNotNull(Chats.load(this, it)) } ?: Chats.all(this)
        val todo = chats.flatMap { c ->
            c.messages.filter { m ->
                m.time >= job.since && m.media?.file != null && m.media.text == null && m.media.error == null
            }.map { c.name to it }
        }
        if (todo.isEmpty()) return
        val model = Models.summaryModelFile(this) ?: return
        val vision = Models.visionModelFile(this) ?: return
        val r = ImageReader(model, vision, Device.transcriptionThreads(), settings.keepModelMs)
        imageReader = r
        try {
            val results = r.read(todo.map { (_, m) -> java.io.File(Chats.mediaDir(this), m.media!!.file!!) }, progress)
            todo.zip(results).forEach { (item, result) ->
                val (name, m) = item
                Chats.updateMessage(this, name, m) {
                    it.copy(media = it.media!!.copy(
                        text = result.getOrNull(),
                        error = result.exceptionOrNull()?.let { "לא הצלחנו לקרוא את הקובץ הזה" },
                    ))
                }
            }
        } finally {
            imageReader = null
            Jobs.changes.value++
        }
    }

    private fun summarizeChat(name: String, since: Long, until: Long, settings: Settings, progress: (String, Float) -> Unit) {
        val modelFile = Models.summaryModelFile(this) ?: return
        val chat = Chats.load(this, name) ?: return
        val messages = chat.messages.filter { it.time in since..until }
        if (messages.isEmpty()) return
        val hebrew = Chats.isHebrew(messages)
        val profile = Profiles.load(this, name)
        val (header, lines) = Chats.summaryInput(chat, messages, hebrew, profile.about)
        val s = Summarizer(modelFile, Device.transcriptionThreads(), settings.keepModelMs)
        summarizer = s
        val r = s.summarizeChat(header, lines, hebrew, profile.focus, profile.remind, progress)
        val (text, tasks) = Chats.parseTasks(r.text)
        Chats.saveSummary(
            this, name,
            ChatSummary(text, r.model, r.ms, r.passes, messages.first().time, messages.last().time, messages.size, r.loadMs),
            tasks,
            Chats.parseNotes(r.text),
        )
        notifyChatDone(name)
    }

    private fun progressForChat(chat: String?, work: Jobs.Work): (String, Float) -> Unit {
        var lastUpdate = 0L
        return { stage, fraction ->
            Jobs.running.value = Jobs.Running(Jobs.CHAT, chat ?: "", stage, fraction, chat = chat ?: "", work = work)
            val now = SystemClock.elapsedRealtime()
            if (now - lastUpdate > 1000) {
                lastUpdate = now
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIF_PROGRESS, progressNotification(work.text + "…", chat?.let(Dates::bidi), fraction))
            }
        }
    }

    private fun notifyChatDone(chat: String) {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_CHAT, chat)
            .putExtra(MainActivity.EXTRA_SUMMARY, true)
        val open = PendingIntent.getActivity(
            this, chat.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val c = Chats.load(this, chat) ?: return
        val summary = c.summary ?: return
        val owner = MyVoice.load(this).name
        val fromThis = c.tasks.filter { !it.done && it.source.isEmpty() && it.from >= summary.from && it.to <= summary.to && Reminders.isMine(it, owner) }
        if (c.service) {
            notifyServiceDone(chat, fromThis, open)
            return
        }
        val sms = c.messages.filter { it.time in summary.from..summary.to }.all { it.sms }
        notifySummary(
            (if (sms) "סיכום SMS · " else "סיכום וואטסאפ · ") + Dates.bidi(chat), summary.text,
            fromThis.count { !it.event }, open, 2_000_000 + (chat.hashCode() and 0xFFFF),
        )
    }

    /** A service's SMS (a clinic's appointment) became reminders: say what
     *  was added, and when they'll be reminded — nothing if nothing was. */
    private fun notifyServiceDone(chat: String, added: List<ChatTask>, open: PendingIntent) {
        if (added.isEmpty()) return
        fun line(t: ChatTask) = t.what + when {
            t.at != null -> " · " + (if (t.timed) Dates.dayAndTime(t.at) else Dates.day(t.at))
            t.due != null -> " · עד " + Dates.dayAndTime(t.due)
            else -> ""
        }
        val first = added.sortedBy { if (it.event) 0 else 1 }.first()
        val text = Dates.bidi(chat) + " · ב-SMS"
        val n = Notification.Builder(this, Reminders.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.launcher_bg))
            .setContentTitle("נוסף: " + line(first))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText((added.map(::line) + text).joinToString("\n")))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        getSystemService(NotificationManager::class.java).notify(2_000_000 + (chat.hashCode() and 0xFFFF), n)
    }

    private fun progressFor(recording: Recording, summarizing: Boolean = false): (String, Float) -> Unit {
        var lastUpdate = 0L
        val who = Settings.load(this).personFor(recording.contact ?: recording.title)
        return { stage, fraction ->
            Jobs.running.value = Jobs.Running(recording.id, who, stage, fraction, summarizing = summarizing)
            val now = SystemClock.elapsedRealtime()
            if (now - lastUpdate > 1000) {  // notifications are rate-limited
                lastUpdate = now
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIF_PROGRESS, progressNotification("מסכמים את השיחה…", Dates.bidi(who), fraction))
            }
        }
    }

    /** Adds an on-device summary to a saved transcript, if summaries are on
     *  (or `force`, for the Summarize button) and the model is downloaded.
     *  A failure leaves the transcript as it is. */
    private fun summarize(recording: Recording, transcript: Transcript, settings: Settings, force: Boolean) {
        if (!force && !settings.summaries) return
        val modelFile = Models.summaryModelFile(this) ?: return
        val s = Summarizer(modelFile, Device.transcriptionThreads(), settings.keepModelMs)
        summarizer = s
        try {
            // The contact's About text, and their reminders list (Chats), by
            // their name in the user's contacts.
            val contact = recording.contact?.let { settings.contactFor(it) ?: it } ?: recording.title
            val profile = Profiles.load(this, contact)
            val r = s.summarize(recording, transcript, profile, MyVoice.load(this).name, progressFor(recording, summarizing = true))
            val (text, tasks) = Chats.parseTasks(r.text)
            // Re-read in case the transcript changed meanwhile (e.g. speakers renamed).
            val latest = Store.load(this, recording) ?: transcript
            Store.save(this, recording, latest.copy(summary = Summary(text, r.model, r.ms, r.passes)))
            Chats.saveCallReminders(this, contact, recording, tasks, Chats.parseNotes(r.text))
        } catch (e: CancellationException) {
            Log.i(TAG, "summary cancelled ${recording.fileName}")
        } catch (e: Throwable) {
            Log.e(TAG, "summary failed ${recording.fileName}", e)
            Store.saveSummaryError(this, recording, e.message ?: e.toString())
        } finally {
            summarizer = null
            Jobs.changes.value++
        }
    }

    private fun openAppIntent(recording: Recording?): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        recording?.let { intent.putExtra(MainActivity.EXTRA_RECORDING_ID, it.id) }
        return PendingIntent.getActivity(
            this, recording?.id?.toInt() ?: 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /** Nothing to do for a moment, the summary model kept loaded for the
     *  next job: shown like any other work, nothing to act on. */
    @Suppress("UNUSED_PARAMETER")
    private fun modelLoadedNotification(until: Long): Notification = progressNotification(WORKING, null, 0f)

    private fun progressNotification(stage: String, title: String?, fraction: Float): Notification {
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, TranscribeService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.launcher_bg))
            .setContentTitle(title ?: getString(R.string.app_name))
            .setContentText(stage)
            .apply { if (stage != WORKING) setProgress(100, (fraction * 100).toInt(), fraction == 0f) }
            .setOngoing(true)
            .setContentIntent(openAppIntent(null))
            .addAction(Notification.Action.Builder(null, "לעצור", cancel).build())
            .build()
    }

    /** A call's summary is ready: its first sentence, and how many reminders it brought. */
    private fun notifyDone(recording: Recording) {
        val summary = Store.load(this, recording)?.summary ?: return  // not summarized (yet): nothing to tell
        val settings = Settings.load(this)
        val person = settings.personFor(recording.contact ?: recording.title)
        val owner = MyVoice.load(this).name
        val newTasks = Chats.load(this, person)?.tasks
            ?.count { !it.done && !it.event && it.source == Chats.callSource(recording) && Reminders.isMine(it, owner) } ?: 0
        notifySummary("סיכום שיחה · " + Dates.bidi(person), summary.text, newTasks, openAppIntent(recording), recording.id.toInt() + 1000)
    }

    /** Not for a summary that says nothing ("אין"), unless it brought reminders: then those. */
    private fun notifySummary(title: String, summary: String, newTasks: Int, open: PendingIntent, id: Int) {
        if (!Settings.load(this).notifySummaries) return
        val nothing = Summaries.saysNothing(summary)
        if (nothing && newTasks == 0) return
        val tasks = if (newTasks == 0) null else Dates.plural(newTasks, "תזכורת חדשה", "2 תזכורות חדשות", "{n} תזכורות חדשות")
        val first = if (nothing) tasks!! else Summaries.firstSentence(summary)
        val n = Notification.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.launcher_bg))
            .setContentTitle(title)
            .setContentText(first)
            .setStyle(Notification.BigTextStyle().bigText(listOfNotNull(first, tasks.takeUnless { nothing }).joinToString("\n")))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        getSystemService(NotificationManager::class.java).notify(id, n)
    }
}

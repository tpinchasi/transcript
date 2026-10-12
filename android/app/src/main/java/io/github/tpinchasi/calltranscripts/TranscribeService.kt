package io.github.tpinchasi.calltranscripts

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
        const val CHANNEL_PROGRESS = "progress"
        const val CHANNEL_DONE = "done"
        private const val NOTIF_PROGRESS = 1
        /** While the summary model is kept loaded with nothing to do: check
         *  for new work this often. */
        private const val IDLE_POLL_MS = 1000L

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
         *  — or, `auto`, the ones after its last summary. */
        fun chat(context: Context, chat: String?, since: Long = 0, auto: Boolean = false) {
            context.startForegroundService(
                Intent(context, TranscribeService::class.java)
                    .setAction(ACTION_CHAT)
                    .putExtra(EXTRA_CHAT, chat)
                    .putExtra(EXTRA_SINCE, since)
                    .putExtra(EXTRA_AUTO, auto),
            )
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, TranscribeService::class.java).setAction(ACTION_CANCEL))
        }

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, "Transcribing", NotificationManager.IMPORTANCE_LOW),
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_DONE, "Transcript ready", NotificationManager.IMPORTANCE_DEFAULT),
            )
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
                NOTIF_PROGRESS, progressNotification("Starting…", null, 0f),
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
                    )
                    Jobs.chats.value = Jobs.chats.value.filter { it.chat != job.chat } + job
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
        val model = Models.active(this, settings)
        if (model == null) {
            Store.saveError(this, recording, "No whisper model selected — choose one in Settings.")
            Jobs.changes.value++
            return
        }
        val cutShort = Store.startAttempt(this, recording)
        if (auto && cutShort >= 2) {
            Log.w(TAG, "giving up on ${recording.fileName}: $cutShort runs cut short")
            Store.saveError(this, recording, "The app stopped twice while transcribing this call. Tap Transcribe to try again.")
            Store.endAttempt(this, recording)
            Jobs.changes.value++
            return
        }
        val p = Pipeline(this)
        pipeline = p
        try {
            val transcript = Voice.label(this, p.run(recording.uri, model, settings, progressFor(recording)), recording)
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
        val model = Models.active(this, settings) ?: return
        val p = Pipeline(this)
        pipeline = p
        var lastUpdate = 0L
        val progress: (String, Float) -> Unit = { stage, fraction ->
            Jobs.running.value = Jobs.Running(Jobs.LIVE_CALL, "Call in progress", stage, fraction)
            val now = SystemClock.elapsedRealtime()
            if (now - lastUpdate > 1000) {
                lastUpdate = now
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIF_PROGRESS, progressNotification(stage, "Call in progress", fraction))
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
                val result = r.copy(transcript = Voice.label(this, r.transcript, r.recording))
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
            progressFor(recording)("Naming speakers…", 0f)
            val withVoices = Voice.withVoices(this, t, recording)
            // Re-read in case it changed meanwhile (e.g. speakers renamed).
            val latest = Store.load(this, recording) ?: t
            Store.save(this, recording, Voice.label(this, latest.copy(voices = withVoices.voices), recording))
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
        val progress = progressForChat(job.chat)
        try {
            progress("Finding voice messages…", 0f)
            if (Chats.matchVoiceFiles(this) + Chats.matchMediaFiles(this) > 0) Jobs.changes.value++
            // Automatic: everything after the last summary (the watermark).
            val since = if (job.auto && job.chat != null) (Chats.load(this, job.chat)?.watermark ?: 0L) + 1 else job.since
            val chat = job.chat?.let { Chats.load(this, it) }
            if (job.auto && chat != null && Chats.waitingForVoice(chat, since)) {
                Log.i(TAG, "${job.chat}: waiting for a voice message's file")
                ChatSummaryJob.schedule(this, chat.name, 60_000)
                return
            }
            transcribeVoice(job.copy(since = since), settings, progress)
            readMedia(job.copy(since = since), settings, progress)
            job.chat?.let { summarizeChat(it, since, settings, progress) }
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
        val model = Models.active(this, settings) ?: return
        val p = Pipeline(this)
        pipeline = p
        val handle = p.openWhisper(model)
        try {
            todo.forEachIndexed { i, (name, m) ->
                progress("Transcribing voice message ${i + 1} of ${todo.size}…", i.toFloat() / todo.size)
                val voice = try {
                    val text = p.transcribeText(handle, Uri.fromFile(java.io.File(Chats.voiceDir(this), m.voice!!.file!!)), settings)
                    m.voice.copy(transcript = text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "voice message failed: ${m.voice?.file}", e)
                    m.voice!!.copy(error = "Couldn't transcribe: ${e.message ?: e}")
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
        val r = ImageReader(model, vision, Device.transcriptionThreads(settings), settings.keepModelMinutes * 60_000L)
        imageReader = r
        try {
            val results = r.read(todo.map { (_, m) -> java.io.File(Chats.mediaDir(this), m.media!!.file!!) }, progress)
            todo.zip(results).forEach { (item, result) ->
                val (name, m) = item
                Chats.updateMessage(this, name, m) {
                    it.copy(media = it.media!!.copy(
                        text = result.getOrNull(),
                        error = result.exceptionOrNull()?.let { e -> "Couldn't read it: ${e.message ?: e}" },
                    ))
                }
            }
        } finally {
            imageReader = null
            Jobs.changes.value++
        }
    }

    private fun summarizeChat(name: String, since: Long, settings: Settings, progress: (String, Float) -> Unit) {
        val modelFile = Models.summaryModelFile(this) ?: return
        val chat = Chats.load(this, name) ?: return
        val messages = chat.messages.filter { it.time >= since }
        if (messages.isEmpty()) return
        val hebrew = Chats.isHebrew(messages)
        val profile = Profiles.load(this, name)
        val (header, lines) = Chats.summaryInput(chat, messages, hebrew, profile.about)
        val s = Summarizer(modelFile, Device.transcriptionThreads(settings), settings.keepModelMinutes * 60_000L)
        summarizer = s
        val r = s.summarizeChat(header, lines, hebrew, profile.focus, profile.remind, progress)
        val (text, tasks) = Chats.parseTasks(r.text)
        Chats.saveSummary(
            this, name,
            ChatSummary(text, r.model, r.ms, r.passes, messages.first().time, messages.last().time, messages.size, r.loadMs),
            tasks,
        )
        notifyChatDone(name)
    }

    private fun progressForChat(chat: String?): (String, Float) -> Unit {
        val title = chat ?: "WhatsApp voice messages"
        var lastUpdate = 0L
        return { stage, fraction ->
            Jobs.running.value = Jobs.Running(Jobs.CHAT, title, stage, fraction, chat = chat ?: "")
            val now = SystemClock.elapsedRealtime()
            if (now - lastUpdate > 1000) {
                lastUpdate = now
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIF_PROGRESS, progressNotification(stage, title, fraction))
            }
        }
    }

    private fun notifyChatDone(chat: String) {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_CHAT, chat)
        val open = PendingIntent.getActivity(
            this, chat.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Summary ready")
            .setContentText(chat)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        getSystemService(NotificationManager::class.java).notify(2_000_000 + (chat.hashCode() and 0xFFFF), n)
    }

    private fun progressFor(recording: Recording): (String, Float) -> Unit {
        var lastUpdate = 0L
        return { stage, fraction ->
            Jobs.running.value = Jobs.Running(recording.id, recording.title, stage, fraction)
            val now = SystemClock.elapsedRealtime()
            if (now - lastUpdate > 1000) {  // notifications are rate-limited
                lastUpdate = now
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIF_PROGRESS, progressNotification(stage, recording.title, fraction))
            }
        }
    }

    /** Adds an on-device summary to a saved transcript, if summaries are on
     *  (or `force`, for the Summarize button) and the model is downloaded.
     *  A failure leaves the transcript as it is. */
    private fun summarize(recording: Recording, transcript: Transcript, settings: Settings, force: Boolean) {
        if (!force && !settings.summaries) return
        val modelFile = Models.summaryModelFile(this) ?: return
        val s = Summarizer(modelFile, Device.transcriptionThreads(settings), settings.keepModelMinutes * 60_000L)
        summarizer = s
        try {
            // The contact's About text, and their reminders list (Chats), by
            // their name in the user's contacts.
            val contact = recording.contact?.let { settings.contactFor(it) ?: it } ?: recording.title
            val profile = Profiles.load(this, contact)
            val r = s.summarize(recording, transcript, profile, Voice.load(this).name, progressFor(recording))
            val (text, tasks) = Chats.parseTasks(r.text)
            // Re-read in case the transcript changed meanwhile (e.g. speakers renamed).
            val latest = Store.load(this, recording) ?: transcript
            Store.save(this, recording, latest.copy(summary = Summary(text, r.model, r.ms, r.passes)))
            Chats.saveCallReminders(this, contact, recording, tasks)
        } catch (e: CancellationException) {
            Log.i(TAG, "summary cancelled ${recording.fileName}")
        } catch (e: Throwable) {
            Log.e(TAG, "summary failed ${recording.fileName}", e)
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

    /** Nothing to do, the summary model kept loaded for the next summary. */
    private fun modelLoadedNotification(until: Long): Notification {
        val free = PendingIntent.getService(
            this, 1, Intent(this, TranscribeService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val time = java.time.Instant.ofEpochMilli(until).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        return Notification.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Summary model ready")
            .setContentText("Kept loaded until $time, so the next summary starts right away")
            .setOngoing(true)
            .setContentIntent(openAppIntent(null))
            .addAction(Notification.Action.Builder(null, "Free now", free).build())
            .build()
    }

    private fun progressNotification(stage: String, title: String?, fraction: Float): Notification {
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, TranscribeService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title ?: "Transcribing")
            .setContentText(stage)
            .setProgress(100, (fraction * 100).toInt(), fraction == 0f)
            .setOngoing(true)
            .setContentIntent(openAppIntent(null))
            .addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
            .build()
    }

    private fun notifyDone(recording: Recording) {
        val n = Notification.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Transcript ready")
            .setContentText(recording.title)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(recording))
            .build()
        getSystemService(NotificationManager::class.java).notify(recording.id.toInt() + 1000, n)
    }
}

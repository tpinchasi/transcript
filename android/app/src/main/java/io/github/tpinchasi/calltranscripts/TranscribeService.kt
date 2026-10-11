package io.github.tpinchasi.calltranscripts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
        const val CHANNEL_PROGRESS = "progress"
        const val CHANNEL_DONE = "done"
        private const val NOTIF_PROGRESS = 1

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
    @Volatile private var callStartMs = 0L
    @Volatile private var liveSession: LiveSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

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
                ACTION_CANCEL -> {
                    Jobs.queue.value = emptyList()
                    Jobs.summaryOnly.value = emptySet()
                    Jobs.namesOnly.value = emptySet()
                    pipeline?.cancel()
                    summarizer?.cancel()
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
        wakeLock.acquire(6 * 60 * 60 * 1000L)
        try {
            while (true) {
                val id = synchronized(Jobs) {
                    val next = Jobs.queue.value.firstOrNull()
                    if (next == null) {
                        workerRunning = false
                        Jobs.running.value = null
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf(lastStartId)
                        return
                    }
                    Jobs.queue.value = Jobs.queue.value.drop(1)
                    next
                }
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
        val s = Summarizer(modelFile, Device.transcriptionThreads(settings))
        summarizer = s
        try {
            val r = s.summarize(recording, transcript, progressFor(recording))
            // Re-read in case the transcript changed meanwhile (e.g. speakers renamed).
            val latest = Store.load(this, recording) ?: transcript
            Store.save(this, recording, latest.copy(summary = Summary(r.text, r.model, r.ms, r.passes)))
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

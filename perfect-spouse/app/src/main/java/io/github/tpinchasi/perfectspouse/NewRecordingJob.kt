package io.github.tpinchasi.perfectspouse

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import android.util.Log

/** Android runs this job whenever the audio library changes (e.g. the
 *  Phone app saves a call recording). If auto-transcribe is on, it queues
 *  new, untranscribed call recordings. Content-trigger jobs fire once, so
 *  it re-schedules itself each time. */
class NewRecordingJob : JobService() {
    companion object {
        private const val JOB_ID = 1

        fun schedule(context: Context) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, NewRecordingJob::class.java))
                .addTriggerContentUri(
                    JobInfo.TriggerContentUri(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS,
                    ),
                )
                .setTriggerContentUpdateDelay(3_000)
                .setTriggerContentMaxDelay(30_000)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }

        /** After a call (CallReceiver): a look again in 20 seconds. A recording
         *  whose name doesn't say whose it is may have been listed before
         *  the call was over, when it couldn't yet be told which call it is
         *  (PhoneCalls); nothing else would bring it up again. */
        fun afterCall(context: Context) {
            val job = JobInfo.Builder(AFTER_CALL_ID, ComponentName(context, NewRecordingJob::class.java))
                .setMinimumLatency(20_000)
                .setOverrideDeadline(60_000)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }
        const val AFTER_CALL_ID = 3

        /** Queue new call recordings; returns how many. */
        fun enqueuePending(context: Context): Int {
            val s = Settings.load(context)
            val all = Recordings.list(context)
            if (all.any { it.addedSec * 1000 > System.currentTimeMillis() - 3600_000 }) Health.callRecorded(context)
            if (!s.anyAuto) return 0
            val skipped = Jobs.skipped(context)
            val pending = all.filter {
                s.autoFor(it) && !Store.has(context, it) && !Store.forgotten(context, it) && Store.loadError(context, it) == null && it.id !in skipped &&
                    it.id !in Jobs.queue.value && it.id != Jobs.running.value?.recordingId
            }
            if (pending.isEmpty()) return 0
            try {
                TranscribeService.enqueue(context, pending.map { it.id }, auto = true)
            } catch (e: Exception) {
                // Android 12+ only lets background apps start a foreground
                // service if they're exempt from battery optimisation. If
                // not, ask the user to tap instead.
                if (Build.VERSION.SDK_INT >= 31 && e is ForegroundServiceStartNotAllowedException) {
                    Log.w("NewRecordingJob", "can't start service from background", e)
                    notifyTapToTranscribe(context, pending)
                } else {
                    throw e
                }
            }
            return pending.size
        }

        private fun notifyTapToTranscribe(context: Context, pending: List<Recording>) {
            if (!Settings.notifies(context)) return
            TranscribeService.createChannels(context)
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_TRANSCRIBE_PENDING, true)
            val s = Settings.load(context)
            val names = pending.mapNotNull { it.contact?.let(s::personFor) }.distinct()
            val n = Notification.Builder(context, TranscribeService.CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(context.getColor(R.color.launcher_bg))
                .setContentTitle(
                    if (names.size == 1) "שיחה חדשה עם " + Dates.bidi(names[0])
                    else Dates.plural(pending.size, "שיחה חדשה", "2 שיחות חדשות", "{n} שיחות חדשות"),
                )
                .setContentText("ללחוץ כדי לסכם. כדי שזה יקרה לבד — לאפשר עבודה ברקע.")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, 2, intent, PendingIntent.FLAG_IMMUTABLE))
                .addAction(Notification.Action.Builder(null, "לאפשר עבודה ברקע", Health.batteryIntent(context)).build())
                .build()
            context.getSystemService(NotificationManager::class.java).notify(2, n)
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        schedule(this)
        try {
            TranscribeService.restore(this)
            enqueuePending(this)
            if (params.jobId == AFTER_CALL_ID) checkRecorded(this)
        } catch (e: Exception) {
            Log.e("NewRecordingJob", "enqueue failed", e)
        }
        return false
    }

    /**
     * Another maker's recorder has no switch to read (Samsung's: CallReceiver,
     * LiveSession): a call of over 90 seconds with someone followed that left
     * no recording means auto-record is off, or only for some numbers. Said
     * only where recordings did come, or the user said it's on: a phone that
     * can't record calls at all would be told after every call.
     */
    private fun checkRecorded(context: Context) {
        if (Recorders.kind(context) != Recorders.Kind.OWN) return
        val call = PhoneCalls.calls(context).lastOrNull() ?: return
        if (call.who == null || call.talkMs < 90_000 || System.currentTimeMillis() - call.end > 5 * 60_000) return
        val worked = Health.recordingsSeenRecently(context) ||
            context.getSharedPreferences("onboarding", Context.MODE_PRIVATE).getBoolean("autoRecordConfirmed", false)
        if (worked && Recordings.list(context).none { it.addedSec * 1000 >= call.answered - 60_000 }) Health.callNotRecorded(context)
    }

    override fun onStopJob(params: JobParameters) = false
}

/** Content-trigger jobs and reminders' alarms don't survive a reboot or
 *  app update; re-arm. An update that replaced the summary model, or that
 *  took the speech model out of the bundle (0.9.15), starts its download,
 *  without waiting for the app to be opened. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        NewRecordingJob.schedule(context)
        Reminders.rescheduleAll(context)
        if (Sharing.groups(context).isNotEmpty()) SharingJob.schedule(context)
        if (Gmail.account(context) != null) GmailJob.schedule(context)
        WhatsAppLink.start(context)
        if (Models.wanted(context)) runCatching { Models.ensureDownloads(context) }
        // Listening for requests can't start by itself after a restart or an update: ask to open the app.
        ListenService.notifyStopped(context)
    }
}

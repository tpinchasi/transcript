package io.github.tpinchasi.calltranscripts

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

        /** Queue new call recordings; returns how many. */
        fun enqueuePending(context: Context): Int {
            val s = Settings.load(context)
            if (!s.anyAuto) return 0
            val pending = Recordings.list(context).filter {
                s.autoFor(it) && !Store.has(context, it) && Store.loadError(context, it) == null &&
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
                    notifyTapToTranscribe(context, pending.size)
                } else {
                    throw e
                }
            }
            return pending.size
        }

        private fun notifyTapToTranscribe(context: Context, count: Int) {
            TranscribeService.createChannels(context)
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_TRANSCRIBE_PENDING, true)
            val n = Notification.Builder(context, TranscribeService.CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(if (count == 1) "New call recording" else "$count new call recordings")
                .setContentText("Tap to transcribe. (Set the app's battery use to Unrestricted to do this automatically.)")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, 2, intent, PendingIntent.FLAG_IMMUTABLE))
                .build()
            context.getSystemService(NotificationManager::class.java).notify(2, n)
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        schedule(this)
        try {
            enqueuePending(this)
        } catch (e: Exception) {
            Log.e("NewRecordingJob", "enqueue failed", e)
        }
        return false
    }

    override fun onStopJob(params: JobParameters) = false
}

/** Content-trigger jobs and reminders' alarms don't survive a reboot or
 *  app update; re-arm. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        NewRecordingJob.schedule(context)
        Reminders.rescheduleAll(context)
    }
}

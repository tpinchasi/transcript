package io.github.tpinchasi.calltranscripts

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.util.Log

/**
 * Summarizes a WhatsApp contact's new messages once they've gone quiet:
 * every new message restarts the contact's countdown (a job with the same
 * id replaces the last one), so a conversation is summarized once, [QUIET_MS]
 * after its last message, with everything since the last summary (the
 * chat's watermark) — voice messages included. A chat that never goes
 * quiet is summarized [MAX_WAIT_MS] after its first new message anyway.
 * JobScheduler keeps the countdown even if the app is closed or the phone
 * restarts.
 */
class ChatSummaryJob : JobService() {
    companion object {
        private const val TAG = "ChatSummaryJob"
        const val QUIET_MS = 5 * 60_000L
        private const val MAX_WAIT_MS = 30 * 60_000L
        private const val EXTRA_CHAT = "chat"

        private fun id(chat: String) = 100_000 + (chat.hashCode() and 0xFFFFF)

        /** New messages in `chat`: (re)start its countdown. */
        fun messagesArrived(context: Context, chat: Chat) {
            val first = chat.unsummarized.firstOrNull()?.time ?: return
            val now = System.currentTimeMillis()
            schedule(context, chat.name, minOf(QUIET_MS, first + MAX_WAIT_MS - now).coerceAtLeast(0))
        }

        /** Summarize `chat` in `delayMs` (replacing any countdown it has). */
        fun schedule(context: Context, chat: String, delayMs: Long) {
            val job = JobInfo.Builder(id(chat), ComponentName(context, ChatSummaryJob::class.java))
                .setMinimumLatency(delayMs)
                .setOverrideDeadline(delayMs + 60_000)
                .setPersisted(true)
                .setExtras(PersistableBundle().apply { putString(EXTRA_CHAT, chat) })
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }

        fun cancel(context: Context, chat: String) =
            context.getSystemService(JobScheduler::class.java).cancel(id(chat))

        /** Without battery "Unrestricted", Android may not let the summary
         *  start from the background: ask for a tap instead. */
        private fun notifyTapToSummarize(context: Context, chat: String) {
            TranscribeService.createChannels(context)
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_CHAT, chat)
            val n = Notification.Builder(context, TranscribeService.CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("New messages from $chat")
                .setContentText("Tap to summarize. (Set the app's battery use to Unrestricted to do this automatically.)")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, chat.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE))
                .build()
            context.getSystemService(NotificationManager::class.java).notify(3_000_000 + (chat.hashCode() and 0xFFFF), n)
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        val chat = params.extras.getString(EXTRA_CHAT) ?: return false
        if (chat !in Settings.load(this).autoContacts) return false
        try {
            TranscribeService.chat(this, chat, auto = true)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= 31 && e is ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, "can't start service from background", e)
                notifyTapToSummarize(this, chat)
            } else {
                Log.e(TAG, "couldn't start summarizing $chat", e)
            }
        }
        return false
    }

    override fun onStopJob(params: JobParameters) = false
}

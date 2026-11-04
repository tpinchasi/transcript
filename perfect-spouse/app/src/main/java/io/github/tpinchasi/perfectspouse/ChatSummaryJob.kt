package io.github.tpinchasi.perfectspouse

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
 * id replaces the last one), so a conversation is summarized once, [quietFor]
 * after its last message, with everything since the last summary (the
 * chat's watermark) — voice messages included. A chat that never goes
 * quiet is summarized [MAX_WAIT_MS] after its first new message anyway.
 * JobScheduler keeps the countdown even if the app is closed or the phone
 * restarts.
 */
class ChatSummaryJob : JobService() {
    companion object {
        private const val TAG = "ChatSummaryJob"
        /** A minute, a group's and a person's (asked for, 4.11.2026: a beta
         *  tester waited about an hour for a few messages). Until then a group
         *  waited half an hour and a person 5 minutes, because shorter cut a
         *  conversation with pauses into parts; now a part going on from the
         *  last half hour's is summarized again with it (Chats.rolling). */
        const val GROUP_QUIET_MS = 60_000L
        const val PERSON_QUIET_MS = 60_000L
        private const val MAX_WAIT_MS = 3 * 60 * 60_000L
        private const val EXTRA_CHAT = "chat"

        private fun id(chat: String) = 100_000 + (chat.hashCode() and 0xFFFFF)

        /** How long `chat` is to be quiet before it's summarized. */
        fun quietFor(chat: Chat): Long = if (chat.group) GROUP_QUIET_MS else PERSON_QUIET_MS

        /** New messages in `chat`: (re)start its countdown. */
        fun messagesArrived(context: Context, chat: Chat, quietMs: Long = quietFor(chat)) {
            val first = chat.unsummarized.firstOrNull()?.time ?: return
            val now = System.currentTimeMillis()
            schedule(context, chat.name, minOf(quietMs, first + MAX_WAIT_MS - now).coerceAtLeast(0))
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
            if (!Settings.notifies(context)) return
            TranscribeService.createChannels(context)
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_CHAT, chat)
                .putExtra(MainActivity.EXTRA_SUMMARIZE, true)
            val n = Notification.Builder(context, TranscribeService.CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(context.getColor(R.color.launcher_bg))
                .setContentTitle("הודעות חדשות · " + Dates.bidi(chat))
                .setContentText("ללחוץ כדי לסכם.")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, chat.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE))
                .addAction(Notification.Action.Builder(null, "לאפשר עבודה ברקע", Health.batteryIntent(context)).build())
                .build()
            context.getSystemService(NotificationManager::class.java).notify(3_000_000 + (chat.hashCode() and 0xFFFF), n)
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        val chat = params.extras.getString(EXTRA_CHAT) ?: return false
        val s = Settings.load(this)
        if (chat !in s.autoContacts && !(s.serviceReminders && chat !in s.ignoredSenders && Chats.load(this, chat)?.service == true)) return false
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

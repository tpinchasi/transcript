package io.github.tpinchasi.perfectspouse

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Work that waits: calls and chats saved before the summary model finished
 * downloading (transcribed already, as the speech model is in the APK), and
 * the past week's calls with the people chosen during setup.
 */
object Backlog {
    private const val TAG = "Backlog"
    private const val WEEK_SEC = 7 * 24 * 3600L

    /** Transcribed calls of the people followed that have no summary yet. */
    private fun unsummarizedCalls(context: Context): List<Recording> {
        val s = Settings.load(context)
        return Recordings.list(context).filter { r ->
            r.contact?.let(s::contactFor) != null && Store.has(context, r) && Store.load(context, r)?.summary == null
        }
    }

    /** The models are ready: summarize everything that waited for them. Returns how many. */
    fun summarizeWaiting(context: Context): Int {
        if (Models.summaryModelFile(context) == null) return 0
        val s = Settings.load(context)
        val calls = unsummarizedCalls(context)
        // Chats still in their quiet period are left to ChatSummaryJob.
        val now = System.currentTimeMillis()
        val chats = Chats.all(context).filter {
            (it.name in s.autoContacts || (it.service && s.smsReminders && it.name !in s.ignoredSenders)) &&
                it.unsummarized.lastOrNull()?.let { m -> now - m.time > ChatSummaryJob.QUIET_MS } == true
        }
        try {
            if (calls.isNotEmpty()) TranscribeService.summarize(context, calls.map { it.id })
            chats.forEach { TranscribeService.chat(context, it.name, auto = true) }
        } catch (e: Exception) {
            // Not allowed from the background (battery not unrestricted): done
            // the next time the app is opened (MainActivity calls this too).
            Log.w(TAG, "couldn't start the waiting summaries", e)
            return 0
        }
        return calls.size + chats.size
    }

    /** Calls from the past week with the people followed, not transcribed yet. */
    fun pastWeek(context: Context): List<Recording> {
        val s = Settings.load(context)
        val since = System.currentTimeMillis() / 1000 - WEEK_SEC
        return runCatching {
            Recordings.list(context).filter { r ->
                r.addedSec >= since && r.contact?.let(s::contactFor) != null && !Store.has(context, r) && Store.loadError(context, r) == null
            }
        }.getOrDefault(emptyList())
    }

    fun summarizePastWeek(context: Context) {
        val ids = pastWeek(context).map { it.id }
        if (ids.isNotEmpty()) TranscribeService.enqueue(context, ids, auto = true)
    }

    /** "הכול מוכן!", once, when the downloads finish after setup. */
    fun announceReady(context: Context, waiting: Int) {
        val p = context.getSharedPreferences("backlog", Context.MODE_PRIVATE)
        if (p.getBoolean("announced", false)) return
        p.edit().putBoolean("announced", true).apply()
        TranscribeService.createChannels(context)
        val open = PendingIntent.getActivity(
            context, 9, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val text = "מעכשיו נסכם ונזכיר לך בזמן." +
            if (waiting > 0) " מסכמים עכשיו " + Dates.plural(waiting, "שיחה או הודעה אחת שחיכתה", "2 שיחות והודעות שחיכו", "{n} שיחות והודעות שחיכו") + "." else ""
        val n = Notification.Builder(context, TranscribeService.CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.launcher_bg))
            .setContentTitle("הכול מוכן!")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(5_000_002, n)
    }
}

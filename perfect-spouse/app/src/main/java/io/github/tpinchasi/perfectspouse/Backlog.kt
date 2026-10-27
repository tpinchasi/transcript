package io.github.tpinchasi.perfectspouse

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Work that waits: calls and chats saved before the summary model finished
 * downloading (transcribed already, as the speech model is in the APK).
 *
 * Chat work asked for meanwhile (TranscribeService.chat) is kept as it was
 * asked, its days too, and done first when the model is in: it was dropped,
 * unseen, and what was brought in from before ("להביא מה שכבר היה", right
 * after adding someone during first start's download) was never summarized
 * (17.10.2026). Shown meanwhile in "מה קורה עכשיו", with the calls waiting.
 */
object Backlog {
    private const val TAG = "Backlog"

    private fun prefs(context: Context) = context.getSharedPreferences("backlog", Context.MODE_PRIVATE)

    /** Chat work that came before the summary model: done when it's in. */
    @Synchronized
    fun waitFor(context: Context, job: Jobs.ChatJob) {
        val all = waitingChats(context)
        if (all.none { it.key == job.key }) save(context, all + job)
        Log.i(TAG, "waiting for the summary model: ${job.chat}")
        Jobs.changes.value++
    }

    fun waitingChats(context: Context): List<Jobs.ChatJob> = runCatching {
        val a = org.json.JSONArray(prefs(context).getString("chats", "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Jobs.ChatJob(
                o.optString("chat").ifEmpty { null }, o.optLong("since"), o.optBoolean("auto"),
                o.optLong("until", Long.MAX_VALUE), o.optBoolean("background"),
            )
        }
    }.getOrDefault(emptyList())

    /** Taken off ("מה קורה עכשיו"). */
    @Synchronized
    fun forget(context: Context, key: String) {
        save(context, waitingChats(context).filter { it.key != key })
        Jobs.changes.value++
    }

    private fun save(context: Context, jobs: List<Jobs.ChatJob>) {
        val a = org.json.JSONArray(jobs.map {
            org.json.JSONObject().put("chat", it.chat ?: "").put("since", it.since).put("auto", it.auto)
                .put("until", it.until).put("background", it.background)
        })
        prefs(context).edit().putString("chats", a.toString()).apply()
    }

    /** Calls waiting for the summary model (transcribed meanwhile): none once it's in. */
    fun waitingCalls(context: Context): List<Recording> =
        if (Models.summaryModelFile(context) != null) emptyList() else unsummarizedCalls(context)

    /** Transcribed calls of the people followed that have no summary yet. */
    private fun unsummarizedCalls(context: Context): List<Recording> {
        val s = Settings.load(context)
        val skipped = Jobs.skipped(context)
        return Recordings.list(context).filter { r ->
            r.contact?.let(s::contactFor) != null && r.id !in skipped && Store.has(context, r) && Store.load(context, r)?.summary == null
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
            (it.name in s.autoContacts || (it.service && s.serviceReminders && it.name !in s.ignoredSenders)) &&
                it.unsummarized.lastOrNull()?.let { m -> now - m.time > ChatSummaryJob.quietFor(it) } == true
        }
        // What was asked for meanwhile, as asked; the rest found as before.
        val asked = waitingChats(context)
        val found = chats.filter { c -> asked.none { it.chat == c.name && it.auto } }
        try {
            asked.forEach { TranscribeService.chat(context, it.chat, it.since, it.auto, it.until, it.background) }
            // All at once after setup (with what was brought in from before): gently.
            if (calls.isNotEmpty()) TranscribeService.summarize(context, calls.map { it.id }, background = true)
            found.forEach { TranscribeService.chat(context, it.name, auto = true, background = true) }
        } catch (e: Exception) {
            // Not allowed from the background (battery not unrestricted): done
            // the next time the app is opened (MainActivity calls this too).
            Log.w(TAG, "couldn't start the waiting summaries", e)
            return 0
        }
        synchronized(this) { save(context, waitingChats(context).filter { w -> asked.none { it.key == w.key } }) }
        return calls.size + asked.count { it.chat != null } + found.size
    }

    /** "הכול מוכן!", once, when the downloads finish after setup. */
    fun announceReady(context: Context, waiting: Int) {
        if (!Settings.notifies(context)) return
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

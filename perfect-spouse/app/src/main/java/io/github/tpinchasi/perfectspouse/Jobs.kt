package io.github.tpinchasi.perfectspouse

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** In-process state shared by TranscribeService and the UI. */
object Jobs {
    data class Running(
        val recordingId: Long,
        val title: String,
        val stage: String,
        val fraction: Float,
        /** Set for WhatsApp work (Chats.kt): the chat's name, if it's for one chat. */
        val chat: String? = null,
        /** Writing the summary (after the transcript is done and saved). */
        val summarizing: Boolean = false,
        /** What it is, in the user's terms. */
        val work: Work = Work.CALL,
    )

    enum class Work(val text: String) {
        CALL("מסכמים את השיחה"),
        MESSAGES("מסכמים הודעות"),
        VOICE("מקשיבים להודעות קוליות"),
        PICTURES("קוראים תמונות ומסמכים"),
        /** Between calls brought in from before (Device.gentle). Neither wait says why: telling of
         *  heat and of going slowly worried people (the user, 5.11.2026). */
        PAUSE("ממשיכים בעוד רגע"),
        /** While the phone is warm (Device.hot). */
        COOLING("ממשיכים בעוד כמה דקות"),
    }

    /** WhatsApp work: transcribe new voice messages (in all followed chats if
     *  `chat` is null), then — for one chat — summarize its messages from
     *  `since` (epoch ms) on, up to `until`; `auto` (ChatSummaryJob): the
     *  ones after its last summary. `background`: brought in from before
     *  (CatchUp): done after the rest, gently (Device.gentle). */
    data class ChatJob(
        val chat: String?, val since: Long = 0, val auto: Boolean = false, val until: Long = Long.MAX_VALUE, val background: Boolean = false,
        /** Only the topics its messages are about, to offer for alerts (TopicAlerts.suggest); no summary. */
        val topics: Boolean = false,
    ) {
        /** Which one, to take it off the queue (TranscribeService.remove). */
        val key: String get() = listOf(chat, since, auto, until, background, topics).joinToString("|")
    }

    val queue = MutableStateFlow<List<Long>>(emptyList())
    /** Queue entry for "transcribe the call that's going on now" (LiveSession). */
    const val LIVE_CALL = -1L
    /** Running.recordingId while working on WhatsApp messages. */
    const val CHAT = -2L
    /** Run after the call recordings in `queue`. */
    val chats = MutableStateFlow<List<ChatJob>>(emptyList())
    /** Queued by automatic pickup: skip if already transcribed (e.g. live). */
    val autoQueued = MutableStateFlow<Set<Long>>(emptySet())
    /** Set when a live session couldn't read the recording mid-call. */
    val liveNeedsFileAccess = MutableStateFlow(false)
    /** Queued ids that only need a (re-)summary, not a transcription. */
    val summaryOnly = MutableStateFlow<Set<Long>>(emptySet())
    /** Queued ids brought in from before (CatchUp): done after the rest, gently (Device.gentle). */
    val background = MutableStateFlow<Set<Long>>(emptySet())
    /** Queued ids that only need their speakers named (MyVoice.kt). */
    val namesOnly = MutableStateFlow<Set<Long>>(emptySet())
    /** Recordings whose whole call is asked for: the rest of one cut at
     *  Settings.callMinutes (CutCalls). */
    val whole = MutableStateFlow<Set<Long>>(emptySet())
    /** Recordings that came out short by failure: the rest, up to the limit (CutCalls.repair). */
    val repair = MutableStateFlow<Set<Long>>(emptySet())
    val running = MutableStateFlow<Running?>(null)
    /** The job being done now, as [next] gave it (a recording id, [LIVE_CALL]
     *  or a [ChatJob]), and since when (SystemClock.elapsedRealtime). */
    val current = MutableStateFlow<Any?>(null)
    val currentSince = MutableStateFlow(0L)

    /** Calls the user stopped or took off the queue: not picked up again by
     *  themselves (NewRecordingJob, Backlog), until asked for ("לסכם"). */
    fun skipped(context: Context): Set<Long> =
        prefs(context).getStringSet(SKIPPED, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun skip(context: Context, ids: Collection<Long>) {
        val add = ids.filter { it >= 0 }
        if (add.isEmpty()) return
        prefs(context).edit().putStringSet(SKIPPED, (skipped(context) + add).map { it.toString() }.toSet()).apply()
    }

    fun unskip(context: Context, ids: Collection<Long>) {
        val now = skipped(context)
        if (ids.none { it in now }) return
        prefs(context).edit().putStringSet(SKIPPED, (now - ids.toSet()).map { it.toString() }.toSet()).apply()
    }

    private const val SKIPPED = "skipped"

    /**
     * The queue, kept on disk as it changes (TranscribeService), and the job
     * being done: what's queued is only in memory, so when the app died
     * (an S25 Ultra's NPU, 5.11.2026) a dozen calls brought in from before
     * went with it — none of them a new call's, the only ones picked up
     * again by themselves (NewRecordingJob). Queued again by
     * TranscribeService.restore.
     */
    private const val SAVED = "saved"

    /** What a queued call was asked for, as TranscribeService.enqueue takes it. */
    internal fun flagsOf(id: Long): List<String> = buildList {
        if (id in autoQueued.value) add(AUTO)
        if (id in summaryOnly.value) add(SUMMARY_ONLY)
        if (id in background.value) add(BACKGROUND)
        if (id in namesOnly.value) add(NAMES_ONLY)
        if (id in whole.value) add(WHOLE)
        if (id in repair.value) add(REPAIR)
    }

    const val AUTO = "auto"
    const val SUMMARY_ONLY = "summaryOnly"
    const val BACKGROUND = "background"
    const val NAMES_ONLY = "namesOnly"
    const val WHOLE = "whole"
    const val REPAIR = "repair"

    fun callJson(id: Long, flags: List<String>): JSONObject = JSONObject().put("id", id).put("flags", JSONArray(flags))

    fun chatJson(c: ChatJob): JSONObject = JSONObject().put("chat", c.chat ?: JSONObject.NULL).put("since", c.since)
        .put("auto", c.auto).put("until", c.until).put("background", c.background).put("topics", c.topics)

    fun chatOf(o: JSONObject) = ChatJob(
        if (o.isNull("chat")) null else o.getString("chat"), o.getLong("since"), o.getBoolean("auto"), o.getLong("until"), o.getBoolean("background"),
        o.optBoolean("topics"),
    )

    /** Saves what's queued, and `current` (the job being done, as [callJson] or [chatJson]). Jobs locked. */
    fun save(context: Context, current: JSONObject?) {
        val calls = JSONArray().apply { queue.value.filter { it >= 0 }.forEach { put(callJson(it, flagsOf(it))) } }
        val cs = JSONArray().apply { chats.value.forEach { put(chatJson(it)) } }
        val p = prefs(context).edit()
        if (calls.length() == 0 && cs.length() == 0 && current == null) p.remove(SAVED)
        else p.putString(SAVED, JSONObject().put("calls", calls).put("chats", cs).put("current", current ?: JSONObject.NULL).toString())
        // On disk at once: the app may die the next moment.
        p.commit()
    }

    /** What was saved, if anything: the calls (id, flags), the chats, and the job that was being done. */
    data class Saved(val calls: List<Pair<Long, List<String>>>, val chats: List<ChatJob>, val current: JSONObject?)

    fun saved(context: Context): Saved? {
        val o = prefs(context).getString(SAVED, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        fun call(c: JSONObject) = c.getLong("id") to c.getJSONArray("flags").let { a -> List(a.length()) { a.getString(it) } }
        val calls = o.getJSONArray("calls").let { a -> List(a.length()) { call(a.getJSONObject(it)) } }
        val chats = o.getJSONArray("chats").let { a -> List(a.length()) { chatOf(a.getJSONObject(it)) } }
        return Saved(calls, chats, o.optJSONObject("current"))
    }

    /** The job being done when the app died, and how many times in a row it was (restore). */
    fun diedDuring(context: Context, key: String): Int {
        val p = prefs(context)
        val n = if (p.getString(DIED, null) == key) p.getInt(DIED_TIMES, 0) + 1 else 1
        p.edit().putString(DIED, key).putInt(DIED_TIMES, n).commit()
        return n
    }

    /** A job done: the count of [diedDuring] starts again. */
    fun finished(context: Context) {
        if (prefs(context).contains(DIED)) prefs(context).edit().remove(DIED).remove(DIED_TIMES).apply()
    }

    private const val DIED = "diedDuring"
    private const val DIED_TIMES = "diedTimes"
    private fun prefs(context: Context) = context.getSharedPreferences("jobs", Context.MODE_PRIVATE)

    /** Returned by [next]: only background work is left, and it's pausing. */
    val WAIT = Any()

    /**
     * The next job, taken off its queue (Jobs locked): a recording id (or
     * [LIVE_CALL]) or a [ChatJob]. What isn't background first, recordings
     * before chats; then background work, if `ready`, else [WAIT]; null
     * when there's nothing.
     */
    fun next(ready: () -> Boolean): Any? {
        val bg = background.value
        queue.value.firstOrNull { it !in bg }?.let { queue.value = queue.value - it; return it }
        chats.value.firstOrNull { !it.background }?.let { chats.value = chats.value - it; return it }
        if (queue.value.isEmpty() && chats.value.isEmpty()) return null
        if (!ready()) return WAIT
        queue.value.firstOrNull()?.let { queue.value = queue.value.drop(1); return it }
        return chats.value.first().also { chats.value = chats.value.drop(1) }
    }
    /** The job being done, in the user's terms ("מסכמים את השיחה עם מיכל"). */
    fun title(job: Running): String = when (job.recordingId) {
        LIVE_CALL -> "מתמללים את השיחה שמתנהלת עכשיו"
        CHAT -> job.work.text + if (job.title.isNotEmpty()) " · " + Dates.bidi(job.title) else ""
        // "עוברים על", the designer's (UX review round 3, 27.10.2026: N1).
        else -> (if (job.summarizing) "מסכמים את השיחה עם " else "עוברים על השיחה עם ") + Dates.bidi(job.title)
    }

    /** A chat waiting in the queue: whose. */
    fun chatTitle(c: ChatJob): String = c.chat?.let { "ההודעות עם " + Dates.bidi(it) } ?: "הודעות קוליות חדשות"

    /** …and what's to be done with it. */
    fun chatDetail(c: ChatJob): String = when {
        c.chat == null -> "לתמלל הודעות קוליות שהגיעו"
        c.background -> "הודעות מלפני שהוספת, אחרי השאר"
        c.auto -> "הודעות חדשות לסכם"
        else -> "סיכום שביקשת"
    }

    /** How much longer, going by how far it got in `elapsedMs`; null while
     *  that says too little (under a tenth done, or under 10 seconds). */
    fun remainingMs(elapsedMs: Long, fraction: Float): Long? =
        if (fraction < 0.1f || fraction >= 0.99f || elapsedMs < 10_000) null else (elapsedMs * (1 - fraction) / fraction).toLong()

    /** Bumped whenever a transcript is saved or fails, so lists refresh. */
    val changes = MutableStateFlow(0)
}

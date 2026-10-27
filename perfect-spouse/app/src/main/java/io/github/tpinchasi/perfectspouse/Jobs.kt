package io.github.tpinchasi.perfectspouse

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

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
        /** Between calls brought in from before (Device.gentle). */
        PAUSE("הפסקה קצרה, כדי שהטלפון לא יתחמם"),
        COOLING("מחכים שהטלפון יתקרר"),
    }

    /** WhatsApp work: transcribe new voice messages (in all followed chats if
     *  `chat` is null), then — for one chat — summarize its messages from
     *  `since` (epoch ms) on, up to `until`; `auto` (ChatSummaryJob): the
     *  ones after its last summary. `background`: brought in from before
     *  (CatchUp): done after the rest, gently (Device.gentle). */
    data class ChatJob(
        val chat: String?, val since: Long = 0, val auto: Boolean = false, val until: Long = Long.MAX_VALUE, val background: Boolean = false,
    ) {
        /** Which one, to take it off the queue (TranscribeService.remove). */
        val key: String get() = listOf(chat, since, auto, until, background).joinToString("|")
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

    /** Why the job may take long, if it's held back. */
    fun whySlow(work: Work, gentle: Boolean, powerSaving: Boolean): String? = when {
        work == Work.PAUSE -> "הפסקה של דקה בין עבודות מלפני שהוספת, כדי שהטלפון לא יתחמם."
        work == Work.COOLING -> "הטלפון חם, אז מחכים שיתקרר (עד 20 דקות) לפני שממשיכים."
        powerSaving -> "חיסכון בסוללה פועל: רבע מהמעבד, ולכן לאט יותר."
        gentle -> "עבודה מלפני שהוספת: ברבע מהמעבד, כדי שהטלפון לא יתחמם. כשמגיע משהו חדש, היא מסיימת במלוא המהירות."
        else -> null
    }

    /** How much longer, going by how far it got in `elapsedMs`; null while
     *  that says too little (under a tenth done, or under 10 seconds). */
    fun remainingMs(elapsedMs: Long, fraction: Float): Long? =
        if (fraction < 0.1f || fraction >= 0.99f || elapsedMs < 10_000) null else (elapsedMs * (1 - fraction) / fraction).toLong()

    /** Bumped whenever a transcript is saved or fails, so lists refresh. */
    val changes = MutableStateFlow(0)
}

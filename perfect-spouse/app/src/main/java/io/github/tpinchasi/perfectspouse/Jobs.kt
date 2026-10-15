package io.github.tpinchasi.perfectspouse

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
    )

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
    val running = MutableStateFlow<Running?>(null)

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
    /** Bumped whenever a transcript is saved or fails, so lists refresh. */
    val changes = MutableStateFlow(0)
}

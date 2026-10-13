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
    }

    /** WhatsApp work: transcribe new voice messages (in all followed chats if
     *  `chat` is null), then — for one chat — summarize its messages from
     *  `since` (epoch ms) on, up to `until`; `auto` (ChatSummaryJob): the
     *  ones after its last summary. */
    data class ChatJob(val chat: String?, val since: Long = 0, val auto: Boolean = false, val until: Long = Long.MAX_VALUE)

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
    /** Queued ids that only need their speakers named (MyVoice.kt). */
    val namesOnly = MutableStateFlow<Set<Long>>(emptySet())
    val running = MutableStateFlow<Running?>(null)
    /** Bumped whenever a transcript is saved or fails, so lists refresh. */
    val changes = MutableStateFlow(0)
}

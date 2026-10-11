package io.github.tpinchasi.calltranscripts

import kotlinx.coroutines.flow.MutableStateFlow

/** In-process state shared by TranscribeService and the UI. */
object Jobs {
    data class Running(val recordingId: Long, val title: String, val stage: String, val fraction: Float)

    val queue = MutableStateFlow<List<Long>>(emptyList())
    /** Queue entry for "transcribe the call that's going on now" (LiveSession). */
    const val LIVE_CALL = -1L
    /** Queued by automatic pickup: skip if already transcribed (e.g. live). */
    val autoQueued = MutableStateFlow<Set<Long>>(emptySet())
    /** Set when a live session couldn't read the recording mid-call. */
    val liveNeedsFileAccess = MutableStateFlow(false)
    /** Queued ids that only need a (re-)summary, not a transcription. */
    val summaryOnly = MutableStateFlow<Set<Long>>(emptySet())
    /** Queued ids that only need their speakers named (Voice.kt). */
    val namesOnly = MutableStateFlow<Set<Long>>(emptySet())
    val running = MutableStateFlow<Running?>(null)
    /** Bumped whenever a transcript is saved or fails, so lists refresh. */
    val changes = MutableStateFlow(0)
}

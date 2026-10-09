package io.github.tpinchasi.calltranscripts

import kotlinx.coroutines.flow.MutableStateFlow

/** In-process state shared by TranscribeService and the UI. */
object Jobs {
    data class Running(val recordingId: Long, val title: String, val stage: String, val fraction: Float)

    val queue = MutableStateFlow<List<Long>>(emptyList())
    /** Queued ids that only need a (re-)summary, not a transcription. */
    val summaryOnly = MutableStateFlow<Set<Long>>(emptySet())
    val running = MutableStateFlow<Running?>(null)
    /** Bumped whenever a transcript is saved or fails, so lists refresh. */
    val changes = MutableStateFlow(0)
}

package io.github.tpinchasi.perfectspouse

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
import android.util.Log

/**
 * Calls only partly transcribed (Settings.callMinutes: the first 5 minutes,
 * unless the user chose otherwise), and the rest of them, asked for: on a
 * call's page, or from בקרוב's line about the last 48 hours' (asked for,
 * 19.10.2026). The rest is transcribed from where the start ended, with the
 * speakers found again over the whole call, then summarized again. A long
 * rest works the phone hard for minutes, so it can wait for the charger.
 */
object CutCalls {
    /** The calls offered on בקרוב: cut in these last hours. */
    private const val WINDOW_MS = 48 * 3600_000L
    /** More than this left to transcribe, a call is long: the phone works
     *  for minutes, warms up and uses battery. */
    private const val LONG_REST_SECONDS = 15 * 60
    /** Work per second of a call, when the call's own timings don't say:
     *  about four times faster than the call (S25, whole calls). */
    private const val DEFAULT_MS_PER_SECOND = 250.0

    /** `failed`: shorter than its recording without being cut at the limit (it's repaired by itself, [repair]). */
    data class Call(val person: String, val recording: Recording, val transcript: Transcript, val failed: Boolean = false) {
        val rest: Double get() = rest(transcript)
        val long: Boolean get() = long(transcript)
    }

    /** Shorter than its recording by more than this, a transcript is only part of the call. */
    private const val SHORT_SECONDS = 2.0

    /** How much of a call wasn't transcribed, in seconds. */
    fun rest(t: Transcript): Double = ((t.wholeDuration ?: t.duration) - t.duration).coerceAtLeast(0.0)

    /**
     * `t` as cut, if it's shorter than its recording (`recordingMs` long): a call read only in part
     * as it went (before 0.9.13, LiveSession; on 21.10.2026 a 42-second call
     * came out as its first 8, and a task was lost), so its rest is offered
     * like that of a call cut at the limit, and transcribed from where it ends.
     */
    fun withLength(t: Transcript, recordingMs: Long): Transcript {
        val whole = recordingMs / 1000.0
        return if (!t.cut && whole - t.duration > SHORT_SECONDS) t.copy(wholeDuration = whole) else t
    }

    fun long(t: Transcript): Boolean = rest(t) > LONG_REST_SECONDS

    /** The calls cut in the last 48 hours, newest first. */
    fun recent(context: Context, settings: Settings = Settings.load(context), now: Long = System.currentTimeMillis()): List<Call> =
        People.calls(context, settings, null, since = now - WINDOW_MS).mapNotNull { e ->
            val t = e.transcript ?: return@mapNotNull null
            withLength(t, e.recording.durationMs).takeIf { it.cut }?.let { Call(e.person, e.recording, it, failed = !t.cut) }
        }

    /** The ones to offer on בקרוב: not set aside, not on their way already;
     *  one that came out short by failure only once repairing it didn't help
     *  (until then it's being repaired, [repairRecent]). */
    fun offered(context: Context): List<Call> {
        val aside = prefs(context).getStringSet(ASIDE, emptySet())!!
        val waiting = waiting(context) + Jobs.queue.value + listOfNotNull(Jobs.running.value?.recordingId)
        return recent(context).filter {
            it.recording.fileName !in aside && it.recording.id !in waiting && (!it.failed || repaired(context, it.recording.fileName))
        }
    }

    /**
     * Whether `t` came out shorter than its call (`recordingMs` long) by more
     * than [SHORT_SECONDS] without being cut at the limit (`limitSeconds`, 0
     * for none) on purpose: reading the recording as it was made failed (a
     * 16-second call came out as its first 4 seconds, 24.10.2026). Such a
     * call isn't offered for the user to finish; it's finished by itself.
     */
    fun needsRepair(t: Transcript, recordingMs: Long, limitSeconds: Int): Boolean {
        if (t.cut || recordingMs <= 0) return false
        val target = (recordingMs / 1000.0).let { if (limitSeconds > 0) minOf(it, limitSeconds.toDouble()) else it }
        return target - t.duration > SHORT_SECONDS
    }

    /** A recording's true length: the media store's, or its own index's if
     *  that says more (right after a call the store can still be behind),
     *  waited for up to `waitMs` while the index isn't readable. */
    fun trueLengthMs(context: Context, recording: Recording, waitMs: Long = 0): Long {
        val store = runCatching { Recordings.get(context, recording.id)?.durationMs }.getOrNull() ?: recording.durationMs
        val deadline = android.os.SystemClock.elapsedRealtime() + waitMs
        while (true) {
            val index = runCatching {
                android.media.MediaMetadataRetriever().run {
                    try {
                        setDataSource(context, recording.uri)
                        extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    } finally {
                        release()
                    }
                }
            }.getOrNull()
            if (index != null && index > 0) return maxOf(index, store)
            if (android.os.SystemClock.elapsedRealtime() >= deadline) return store
            Thread.sleep(1_000)
        }
    }

    /** Whether `fileName` was repaired once already (so it isn't again, whatever came of it). */
    fun repaired(context: Context, fileName: String): Boolean =
        fileName in prefs(context).getStringSet(REPAIRED, emptySet())!!

    /**
     * The rest of a call that came out short ([needsRepair]), transcribed up
     * to the limit and summarized again, by itself — once per call, so one
     * that keeps failing is offered instead. False if it was repaired before.
     */
    @Synchronized
    fun repair(context: Context, recording: Recording, why: String): Boolean {
        val done = prefs(context).getStringSet(REPAIRED, emptySet())!!
        if (recording.fileName in done) return false
        prefs(context).edit().putStringSet(REPAIRED, done + recording.fileName).apply()
        Trail.note(context, "${recording.fileName}: repairing it — $why")
        TranscribeService.enqueue(context, listOf(recording.id), repair = true)
        return true
    }

    /** The calls of the last 48 hours that came out short and weren't repaired yet: repaired now. */
    fun repairRecent(context: Context, now: Long = System.currentTimeMillis()) {
        val settings = Settings.load(context)
        val busy = waiting(context) + Jobs.queue.value + listOfNotNull(Jobs.running.value?.recordingId)
        for (e in People.calls(context, settings, null, since = now - WINDOW_MS)) {
            val t = e.transcript ?: continue
            if (e.recording.id in busy || repaired(context, e.recording.fileName)) continue
            if (needsRepair(t, e.recording.durationMs, settings.callSeconds)) {
                repair(context, e.recording, "transcribed ${Trail.s(t.duration)} of ${e.recording.durationMs} ms (found later)")
            }
        }
    }

    /** About how long the rest takes, by how fast this call's start went. */
    fun estimateMs(t: Transcript): Long {
        val perSecond = t.timings?.total?.toDouble()?.div(t.duration)?.takeIf { it > 0 && t.duration >= 60 } ?: DEFAULT_MS_PER_SECOND
        return (rest(t) * perSecond).toLong()
    }

    fun estimateMs(calls: List<Call>): Long = calls.sumOf { estimateMs(it.transcript) }

    /** Now, ahead of the rest of the work. */
    fun now(context: Context, calls: List<Call>) {
        TranscribeService.enqueue(context, calls.map { it.recording.id }, whole = true)
    }

    /** When the phone is next on the charger (now, if it is). */
    fun whenCharging(context: Context, calls: List<Call>) {
        val ids = waiting(context) + calls.map { it.recording.id }
        prefs(context).edit().putStringSet(WAITING, ids.map { it.toString() }.toSet()).apply()
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, WholeCallsJob::class.java))
            .setRequiresCharging(true)
            .setPersisted(true)
            .build()
        context.getSystemService(JobScheduler::class.java).schedule(job)
    }

    /** "לא צריך": not offered on בקרוב again (their pages still offer the rest). */
    fun setAside(context: Context, calls: List<Call>) {
        val aside = prefs(context).getStringSet(ASIDE, emptySet())!! + calls.map { it.recording.fileName }
        prefs(context).edit().putStringSet(ASIDE, aside).apply()
    }

    /** Waiting for the charger. */
    fun waiting(context: Context): Set<Long> =
        prefs(context).getStringSet(WAITING, emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet()

    internal fun takeWaiting(context: Context): List<Long> =
        waiting(context).toList().also { prefs(context).edit().remove(WAITING).apply() }

    private fun prefs(context: Context) = context.getSharedPreferences("cutCalls", Context.MODE_PRIVATE)
    private const val ASIDE = "aside"
    private const val WAITING = "whenCharging"
    private const val REPAIRED = "repaired"
    internal const val JOB_ID = 4
}

/** The calls whose rest waits for the charger (CutCalls.whenCharging). */
class WholeCallsJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val ids = CutCalls.takeWaiting(this)
        if (ids.isEmpty()) return false
        try {
            TranscribeService.enqueue(this, ids, whole = true)
        } catch (e: Exception) {
            // Not allowed from the background (battery not unrestricted): a tap does it.
            Log.w("WholeCallsJob", "couldn't start", e)
            if (!Settings.notifies(this)) return false
            TranscribeService.createChannels(this)
            val open = PendingIntent.getActivity(
                this, 10, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val n = Notification.Builder(this, TranscribeService.CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(getColor(R.color.launcher_bg))
                .setContentTitle("הטלפון בטעינה")
                .setContentText("ללחוץ כדי לתמלל את שאר השיחות שבחרת.")
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            // No longer waiting, so בקרוב offers them again, where a tap starts them.
            getSystemService(NotificationManager::class.java).notify(10, n)
        }
        return false
    }

    override fun onStopJob(params: JobParameters) = false
}

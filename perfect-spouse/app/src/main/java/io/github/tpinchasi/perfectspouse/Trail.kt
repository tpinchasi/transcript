package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * What the transcription of a call decided, step by step, written down
 * (asked for, 24.10.2026: a 16-second call came out as its first 4 seconds,
 * and the phone keeps none of the app's own log, so where it went wrong
 * couldn't be told). One file a day in the app's own folder on shared
 * storage — Android/data/<the app>/files/trail/yyyy-MM-dd.txt, which a
 * computer can read over USB and other apps can't — kept for two weeks.
 * Recordings' names and lengths; and, since 28.10.2026, a task or event
 * that seemed to come of misheard words, with the sentences it came from
 * and what was done (Misheard): asked for, to look into why.
 */
object Trail {
    private const val DAYS = 14L
    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private var pruned: LocalDate? = null

    @Synchronized
    fun note(context: Context, text: String) {
        Log.i("Trail", text)
        runCatching {
            val dir = File(context.getExternalFilesDir(null) ?: return, "trail").apply { mkdirs() }
            val now = LocalDateTime.now()
            File(dir, now.format(DAY) + ".txt").appendText(now.format(TIME) + "  " + text + "\n")
            if (pruned != now.toLocalDate()) {
                pruned = now.toLocalDate()
                val oldest = now.toLocalDate().minusDays(DAYS).format(DAY)
                dir.listFiles()?.filter { it.name.endsWith(".txt") && it.name.removeSuffix(".txt") < oldest }?.forEach { it.delete() }
            }
        }.onFailure { Log.w("Trail", "couldn't write the trail", it) }
    }

    /** Seconds, to a tenth: "15.7s". */
    fun s(seconds: Double): String = "%.1fs".format(seconds)
}

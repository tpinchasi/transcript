package io.github.tpinchasi.perfectspouse

import android.content.Context
import java.time.Instant
import java.time.ZoneId

/**
 * An event already over when it's saved: left out, there's nothing to remember it for. A call of
 * 5.11 with תומר עקירב, transcribed only on 11.11 (the queue caught up), made "פגישה משפחתית עם
 * הילדים" on 5.11 from "רביעי חמישי עם הילדים אחר הצהריים, נצא עם הילדים" (S25; the user removed
 * it). He said it; CallTasks' event question let it through at 0.39 (the bar is 0.35): "נצא" may
 * include the user. Over by then.
 *
 * Over: of a day only, a day before today (tonight's is still on); at an hour, an hour after it.
 * Tasks aren't: one late is still to do.
 */
object Over {
    private const val GRACE_MS = 3600_000L

    internal fun over(t: ParsedTask, now: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val at = t.due ?: return false
        if (!t.event) return false
        return if (t.timed) at + GRACE_MS < now
        else Instant.ofEpochMilli(at).atZone(zone).toLocalDate().isBefore(Instant.ofEpochMilli(now).atZone(zone).toLocalDate())
    }

    /** `items` without events over already (over), each noted in the trail by its size and day. */
    fun check(context: Context, items: List<ParsedTask>, where: String, now: Long = System.currentTimeMillis()): List<ParsedTask> {
        val (out, kept) = items.partition { over(it, now) }
        if (out.isNotEmpty()) Trail.note(context, "over already? ($where):\n" + out.joinToString("\n") { t ->
            "  an event of ${t.what.split(' ').size} words, on ${Instant.ofEpochMilli(t.due!!).atZone(ZoneId.systemDefault()).toLocalDate()}: over — left out"
        })
        return kept
    }
}

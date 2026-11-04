package io.github.tpinchasi.perfectspouse

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * What new words change in what's saved, beyond the summary's "ביטולים
 * ושינויים" (Chats.parseChanges). With a minute's quiet before a summary
 * (ChatSummaryJob, 4.11.2026) a conversation is summarized in parts, its
 * earlier part read again with each (Chats.rolling, Chats.earlier): what
 * it decided is changed more often by what follows. On the Mac's Gemma
 * (RollingMacTest): a meeting moved to 20:00 was listed again at 20:00
 * while its number in the changes was another's; "let it go, I bought it
 * already" was a new reminder, and a cancellation in other words than
 * Chats.saysCancelled's would have been dropped.
 */
object SavedChanges {
    private const val SYSTEM = "אתה עוזר לעקוב אחרי משימות ואירועים שנקבעו בהודעות ובשיחות."
    private const val GONE = "{m}\n\nהאם נאמר כאן ש\"{t}\" בוטל, או שכבר אין בו צורך (כבר נעשה, או שביקשו לוותר עליו)? ענה רק \"כן\" או \"לא\"."
    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** The cancellations `words` back: all if they say "cancelled" (Chats.saysCancelled);
     *  otherwise each asked about — done by someone else, or let go, is said in other words. */
    fun backed(a: Misheard.Asker, changes: List<Change>, words: String, log: (String) -> Unit = {}): List<Change> {
        if (changes.none { it.cancelled } || Chats.saysCancelled(words)) return changes
        return changes.filter { c ->
            if (!c.cancelled) return@filter true
            val p = a.yes(SYSTEM, GONE.replace("{m}", words).replace("{t}", c.task.what))
            log("cancelled ${c.task.id}? ${"%.2f".format(p)}")
            p >= 0.5f
        }
    }

    /**
     * Saved ones from the earlier part (made from `since` until `until`, when
     * the new messages begin) the summary lists again at another time: moved,
     * if `said` (the new messages, dates written in) has the new day, or the
     * new hour. An event as an event, in the same words, or else one saying
     * all the other does (Chats.alike); on another day too (merge looks at the
     * same day only). The model lists them again however it's asked not to,
     * at the time last said, and misses their number or the changes section.
     */
    fun relisted(parsed: List<ParsedTask>, open: List<ChatTask>, since: Long, until: Long, said: String, zone: ZoneId = ZoneId.systemDefault()): List<Change> {
        fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val earlier = open.filter { it.source.isEmpty() && it.to >= since && it.from < until }
        return parsed.mapNotNull { p ->
            val new = p.due ?: return@mapNotNull null
            val t = earlier.filter { it.event == p.event }.let { ts -> ts.firstOrNull { key(it.what) == key(p.what) } ?: ts.firstOrNull { Chats.alike(it.what, p.what) } }
                ?: return@mapNotNull null
            val old = t.at ?: t.due ?: return@mapNotNull null
            val newAt = Instant.ofEpochMilli(new).atZone(zone)
            val oldAt = Instant.ofEpochMilli(old).atZone(zone)
            val moved = when {
                newAt.toLocalDate() != oldAt.toLocalDate() -> newAt.format(DAY) in said
                !p.timed || t.timed && new == old -> false
                else -> hour(newAt.hour, newAt.minute).containsMatchIn(said)
            }
            if (moved) Change(t, cancelled = false, at = new, timed = p.timed) else null
        }.distinctBy { it.task.id }
    }

    /** An hour as written: "20:00", "8:30", "ב-8". */
    private fun hour(h: Int, m: Int) = if (m == 0) Regex("""(?<![\d:])0?$h(?::00)?(?!\d|:\d)""")
    else Regex("""(?<![\d:])0?$h:${"%02d".format(m)}(?!\d)""")
}

package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/**
 * One event, not three: the events a summary proposes are set beside the
 * events already saved on the same day — anyone's, and the user's own —
 * and the summary model is asked which are the same, and for one line for
 * each such group with the fullest name and time it can put together from
 * them. A proposed event that's the same as a saved one isn't created, and
 * the saved one takes what it lacked (a time, a fuller name, the sources);
 * proposed ones that are the same become one. Asked for on 22.10.2026: a
 * wedding's Save the Date, sent twice as pictures (the second read badly),
 * came out as two events beside the user's own entry for it, and no words
 * rule could tell the three apart from three different events. The model
 * sees each one's source (Chats.withSources), and told them together, every
 * run, on the Mac's Gemma; asked at temperature 0, so the same events get
 * the same answer every time. A proposed event left out of every group on
 * a day with saved events is then asked about on its own, yes or no.
 * Chats.merge's word rule still runs first; this is for what it can't see.
 */
object Dedup {
    private const val TAG = "Dedup"
    /** Days checked per summary, and the most an answer needs. */
    private const val MAX_DAYS = 6
    private const val MAX_OUTPUT_TOKENS = 300
    private const val MAX_SOURCES = 5
    private const val SOURCE_CHARS = 160
    /** The most pairs asked about one by one on a day (second question). */
    private const val MAX_PAIRS = 4

    /** An event already saved, with whose it is. */
    data class Saved(val person: String, val task: ChatTask)

    /** What a summary's items come to after the check: the ones to create, and saved events to change. */
    data class Outcome(val tasks: List<ParsedTask>, val changed: List<Saved>)

    /** A group the model found: the items' numbers, and its merged line. */
    internal data class Group(val numbers: List<Int>, val what: String?, val at: Long?, val timed: Boolean)

    private const val SYSTEM = "אתה מזהה כפילויות בין אירועים ביומן של משפחה. כתוב בעברית בלבד, בדיוק במבנה שהתבקש."

    /**
     * `tasks` after the check, with `s` loaded: `person`'s summary; `replaced`
     * says which saved events this summary writes anew (Chats.merge takes
     * them off and puts the new ones in), not to be matched against.
     */
    fun run(
        context: Context, s: Summarizer, person: String, tasks: List<ParsedTask>,
        zone: ZoneId = ZoneId.systemDefault(), progress: (String) -> Unit = {}, replaced: (Saved) -> Boolean,
    ): Outcome {
        val proposed = tasks.filter { it.event && it.due != null }
        if (proposed.isEmpty()) return Outcome(tasks, emptyList())
        val days = proposed.map { day(it.due!!, zone) }.toSet()
        val saved = People.items(context)
            .filter { it.task.event && !it.task.done && !it.task.cancelled && it.task.at != null && day(it.task.at, zone) in days }
            .map { Saved(it.person, it.task) }.filterNot(replaced)
        var out = tasks
        val changed = mutableListOf<Saved>()
        for (d in days.sorted().take(MAX_DAYS)) {
            val mine = out.filter { it.event && it.due != null && day(it.due, zone) == d }
            val old = saved.filter { day(it.task.at!!, zone) == d }
            if (mine.size + old.size < 2) continue
            progress("משווים לאירועים שכבר שמורים…")
            val reply = try {
                // Deterministic: the same events get the same answer every time (asked for, 22.10.2026).
                s.ask(SYSTEM, prompt(d, old, mine, zone), MAX_OUTPUT_TOKENS, temperature = 0f)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "asking about $d failed", e)
                continue
            }
            val groups = parse(reply, old.size + mine.size, zone)
            Log.i(TAG, "$d: ${old.size} saved, ${mine.size} proposed; ${groups.size} the same: " + reply.replace('\n', ' '))
            for (g in groups) {
                val savedIn = g.numbers.filter { it <= old.size }.map { old[it - 1] }
                val newIn = g.numbers.filter { it > old.size }.map { mine[it - old.size - 1] }
                if (newIn.isEmpty() || (savedIn.isEmpty() && newIn.size < 2)) continue
                if (savedIn.isNotEmpty()) {
                    // The saved one stays, fuller; the new ones aren't created.
                    val keep = savedIn.first()
                    val fuller = enriched(latest(changed, keep), g, newIn, d, zone)
                    if (fuller != keep.task) { changed.removeAll { it.task.id == keep.task.id }; changed += keep.copy(task = fuller) }
                    Log.i(TAG, "$d: ${newIn.size} proposed the same as \"${keep.task.what}\"")
                } else {
                    val first = newIn.first()
                    val timed = newIn.firstOrNull { it.timed } ?: first
                    val at = g.at?.takeIf { g.timed && day(it, zone) == d } ?: timed.due!!
                    val merged = first.copy(
                        what = g.what ?: first.what, due = at, timed = g.timed && g.at != null || timed.timed,
                        why = first.why ?: newIn.firstNotNullOfOrNull { it.why },
                        sources = newIn.flatMap { it.sources }.distinct().take(MAX_SOURCES),
                    )
                    out = out.map { if (it === first) merged else it }
                    Log.i(TAG, "$d: ${newIn.size} proposed as one, \"${merged.what}\"")
                }
                out = out.filterNot { t -> newIn.drop(if (savedIn.isEmpty()) 1 else 0).any { it === t } }
            }
            // A proposed one the model left out of every group, on a day with
            // saved events: asked about one by one, yes or no (one run of
            // three grouped one of two pictures' events with the user's own
            // and left the other, 22.10.2026).
            var pairs = 0
            for (t in out.filter { it.event && it.due != null && day(it.due, zone) == d }) {
                if (old.isEmpty() || pairs >= MAX_PAIRS) break
                val keep = old.firstOrNull { o ->
                    pairs++ < MAX_PAIRS && sameOne(s, d, o, t, zone)
                } ?: continue
                val fuller = enriched(latest(changed, keep), Group(emptyList(), null, null, false), listOf(t), d, zone)
                if (fuller != keep.task) { changed.removeAll { it.task.id == keep.task.id }; changed += keep.copy(task = fuller) }
                out = out.filterNot { it === t }
                Log.i(TAG, "$d: \"${t.what}\" the same as \"${keep.task.what}\", asked on its own")
            }
        }
        return Outcome(out, changed)
    }

    /** Whether `t` is `o` again: one question about the two, "כן" or "לא". */
    private fun sameOne(s: Summarizer, d: LocalDate, o: Saved, t: ParsedTask, zone: ZoneId): Boolean {
        val reply = try {
            s.ask(SYSTEM, pairPrompt(d, o, t, zone), 10, temperature = 0f)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "asking about a pair failed", e)
            return false
        }
        Log.i(TAG, "$d: \"${t.what}\" vs \"${o.task.what}\": $reply")
        return isYes(reply)
    }

    internal fun isYes(reply: String): Boolean = reply.trim().trimStart('-', '*', ' ', '"', '״').let { it.startsWith("כן") || it.lowercase().startsWith("yes") }

    internal fun pairPrompt(d: LocalDate, o: Saved, t: ParsedTask, zone: ZoneId): String {
        fun time(ms: Long, timed: Boolean) = if (timed) Instant.ofEpochMilli(ms).atZone(zone).format(AT) else d.toString()
        fun source(sources: List<String>, fallback: String) = (sources.firstOrNull() ?: fallback).let { if (it.length > SOURCE_CHARS) it.take(SOURCE_CHARS).trimEnd() + "…" else it }
        val from = when {
            o.task.source == Reminders.MANUAL -> "הוספתי בעצמי"
            o.task.source == Reminders.VOICE -> "${o.person} ביקש/ה בקול"
            o.task.source.startsWith("call:") -> "שיחה עם ${o.person}"
            else -> "הודעות עם ${o.person}"
        }
        return "אירוע שכבר שמור אצלי: ${o.task.what} | ${time(o.task.at!!, o.task.timed)} | מקור: ${source(o.task.sources, from)}\n" +
            "אירוע חדש שעלה מהודעות: ${t.what} | ${time(t.due!!, t.timed)} | מקור: ${source(t.sources, "הודעות")}\n" +
            "שניהם ב${d.format(DAY)}. האם זה אותו אירוע? ענה במילה אחת בלבד: כן או לא."
    }

    /** `keep` as changed so far this time, or as saved. */
    private fun latest(changed: List<Saved>, keep: Saved): ChatTask = changed.firstOrNull { it.task.id == keep.task.id }?.task ?: keep.task

    /** `changed` written, their alarms following. */
    fun apply(context: Context, changed: List<Saved>) {
        for ((person, task) in changed) {
            var before = emptyList<ChatTask>()
            val after = Chats.update(context, person) { c ->
                before = c.tasks
                c.copy(tasks = c.tasks.map { if (it.id == task.id) task else it })
            }.tasks
            Reminders.sync(context, person, before, after)
        }
    }

    /** A saved event with what the group adds: a time it lacked, a fuller
     *  name (not one the user wrote), the new ones' reason and sources. */
    private fun enriched(t: ChatTask, g: Group, newIn: List<ParsedTask>, d: LocalDate, zone: ZoneId): ChatTask {
        var out = t
        if (!t.timed) {
            val at = g.at?.takeIf { g.timed && day(it, zone) == d } ?: newIn.firstOrNull { it.timed }?.due
            if (at != null) out = out.copy(at = at, timed = true, due = Chats.eventReminder(at, true, zone))
        }
        if (t.source != Reminders.MANUAL && t.original == null && g.what != null && words(g.what) > words(t.what)) out = out.copy(what = g.what)
        return out.copy(
            why = t.why ?: newIn.firstNotNullOfOrNull { it.why },
            sources = (t.sources + newIn.flatMap { it.sources }).distinct().take(MAX_SOURCES),
        )
    }

    private fun words(s: String) = s.split(Regex("""\s+""")).count { it.length > 1 }

    private fun day(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    private val DAY = DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd", Locale.forLanguageTag("he"))
    private val AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** The question: the saved events first, then the proposed, numbered from 1. */
    internal fun prompt(d: LocalDate, old: List<Saved>, mine: List<ParsedTask>, zone: ZoneId): String {
        fun time(ms: Long, timed: Boolean) = if (timed) Instant.ofEpochMilli(ms).atZone(zone).format(AT) else d.toString()
        fun source(sources: List<String>, fallback: String) = (sources.firstOrNull() ?: fallback).let { if (it.length > SOURCE_CHARS) it.take(SOURCE_CHARS).trimEnd() + "…" else it }
        val lines = old.mapIndexed { i, (person, t) ->
            val from = when {
                t.source == Reminders.MANUAL -> "הוספתי בעצמי"
                t.source == Reminders.VOICE -> "$person ביקש/ה בקול"
                t.source.startsWith("call:") -> "שיחה עם $person"
                else -> "הודעות עם $person"
            }
            "${i + 1}. ${t.what} | ${time(t.at!!, t.timed)} | שמור | מקור: ${source(t.sources, from)}"
        } + mine.mapIndexed { i, t ->
            "${old.size + i + 1}. ${t.what} | ${time(t.due!!, t.timed)} | חדש | מקור: ${source(t.sources, "הודעות")}"
        }
        return "אלה אירועים שכבר שמורים אצלי, ואירועים חדשים שעלו עכשיו מהודעות — כולם ב${d.format(DAY)}. ליד כל אחד: מאיפה הוא הגיע.\n" +
            lines.joinToString("\n") +
            "\n\nאילו מהם הם אותו אירוע? לכל קבוצה של אירועים שהם אותו אירוע כתוב שורה אחת בלבד, בצורה: \"- מספרים: שם מלא לאירוע (מה, של מי, איפה) | מועד YYYY-MM-DD HH:MM\" — " +
            "השם והמועד המלאים ביותר שאפשר להרכיב מכל האירועים בקבוצה, בלי להמציא. אירוע שאין לו כפיל — אל תכתוב בכלל. אם אין כפילויות — \"0\". בלי שום דבר נוסף."
    }

    private val LINE = Regex("""^\s*[-*•]?\s*((?:\d+\s*,\s*)*\d+)\s*[:：]\s*(.*)$""")
    private val WHEN = Regex("""(\d{4}-\d{2}-\d{2})(?:[ T](\d{1,2}:\d{2}))?""")

    /** The groups in the answer: two or more of the `n` items each; a merged
     *  name and time when the line has them. A group of one (the model
     *  listed the odd ones out too, once in three runs) is no group. */
    internal fun parse(reply: String, n: Int, zone: ZoneId = ZoneId.systemDefault()): List<Group> =
        reply.lines().mapNotNull { line ->
            val m = LINE.find(line) ?: return@mapNotNull null
            val numbers = m.groupValues[1].split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..n }.distinct()
            if (numbers.size < 2) return@mapNotNull null
            val parts = m.groupValues[2].split('|').map { it.trim() }
            val what = parts.first().replace(WHEN, "").trim().trimEnd('|', ' ', ',', '.').takeIf { it.isNotEmpty() && !Chats.isNothing(it) }
            val w = parts.drop(1).firstNotNullOfOrNull { WHEN.find(it) }
            val at = w?.let { runCatching {
                val date = LocalDate.parse(it.groupValues[1])
                val time = it.groupValues[2].takeIf { t -> t.isNotEmpty() && t != "00:00" && t != "0:00" }
                (time?.let { t -> date.atTime(java.time.LocalTime.parse(t.padStart(5, '0'))) } ?: date.atStartOfDay()).atZone(zone).toInstant().toEpochMilli() to (time != null)
            }.getOrNull() }
            Group(numbers, what, at?.first, at?.second == true)
        }
}

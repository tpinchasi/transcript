package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException

/**
 * A call's tasks, checked against what was said (Misheard.sentences): who's
 * to do each, and whether a time was said for it. The summary got both wrong
 * on its own (28.10.2026): "חיים שלי: … | 2026-10-27" for "אתה יכול לחסוך
 * את מה שנותר מהאננה, בבקשה?" — hers, though she asked him; and today's
 * date, taken from "אתה רוצה שנשב היום…", said about something else. Asked
 * in the prompt, it went on doing both (4 of 6 pickups hers, every task of
 * a call dated that day).
 *
 * - Who: a task the other side said, asked about on its own — "her, or the
 *   phone's owner?" (11 of 12 right on the Mac; a third person named keeps
 *   the summary's).
 * - When: kept if a sentence it came from has a day or an hour in it, or
 *   it's the day of an event of the same call or one saved (a cake for
 *   Friday's party); otherwise none.
 * - Real: each of the owner's, asked about the sentences it came from — were
 *   they asked to do it after the call, or did they say they would? Each
 *   event — one that hasn't been, that they or theirs take part in, not one
 *   told of? A beta tester (0.9.35, 4.11.2026): a call's tasks were "mostly
 *   not real or not relevant"; "most calls … should produce no new task or
 *   event". Tuned on the Mac (MessageTasksMacTest).
 */
object CallTasks {
    private const val TAG = "CallTasks"
    private const val SYSTEM = "אתה קורא משפטים משיחות טלפון בעברית."
    private const val WHO = "{who} אמר/ה בשיחה עם בעל הטלפון: \"{s}\"\nמי צריך לעשות את זה: \"{what}\"? ענה רק \"{who}\" או \"בעל הטלפון\"."
    private const val OWNER = "בעל הטלפון"
    private const val FROM_CALL = "משיחת טלפון של בעל הטלפון עם {who}:\n{lines}\n\n"
    private const val REAL_TASK = FROM_CALL + "האם בעל הטלפון צריך לעשות את זה אחרי השיחה: \"{what}\" — כי ביקשו ממנו, או כי אמר שיעשה? ענה רק כן או לא."
    private const val REAL_EVENT = FROM_CALL + "האם \"{what}\" הוא אירוע שבעל הטלפון צריך לזכור כי הוא או משפחתו ישתתפו בו או הוזמנו אליו — ולא אירוע של אחרים, או כזה שכבר היה? ענה רק כן או לא."
    /** P("כן") under these: not real. On the Mac, of 22 tasks: every one asked or promised at 0.65 or
     *  more, every one only talked about at 0.28 or less; of 10 events, theirs at 0.48 or more, others'
     *  (one they said they won't go to, one that's been) at 0.26 or less. */
    private const val MIN_REAL_TASK = 0.5f
    private const val MIN_REAL_EVENT = 0.35f

    /** An hour said: "17:00", "בחמש", "עד שש וחצי", "בערב", "בעוד שעה". */
    private val HOUR = Regex(
        """\d{1,2}:\d{2}|(?:^|[\s,])(?:ב|עד |מ|ל)(?:אחת|שתיים|שתים|שלוש|ארבע|חמש|שש|שבע|שמונה|תשע|עשר|אחת עשרה|שתים עשרה)(?=$|[\s,.?!])|""" +
            """בבוקר|בצהריים|אחר הצהריים|אחה"צ|בערב|הערב|בלילה|הלילה|בשעה|בעוד שעה|בעוד חצי שעה|בעוד \S+ דקות|בעוד \S+ שעות""",
    )

    /** Whether `sentence` says a day or an hour. */
    internal fun saysWhen(sentence: String, day: LocalDate): Boolean =
        Chats.annotateDates(sentence, day) != sentence || HOUR.containsMatchIn(sentence)

    /** The tasks with no time said for them, undated (see the object). Events as they are. */
    internal fun undated(
        items: List<ParsedTask>, said: List<Misheard.Said>, day: LocalDate, zone: ZoneId = ZoneId.systemDefault(),
        saved: Set<LocalDate> = emptySet(), log: (String) -> Unit = {},
    ): List<ParsedTask> {
        val eventDays = saved + items.filter { it.event }.mapNotNull { e -> e.due?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } }
        return items.map { t ->
            if (t.event || t.due == null) return@map t
            val (from, _) = Misheard.traced(t.what, said)
            if (from.isEmpty()) return@map t
            val tDay = Instant.ofEpochMilli(t.due).atZone(zone).toLocalDate()
            if (tDay in eventDays || from.any { saysWhen(it.sentence, day) }) return@map t
            log("«${t.who}: ${t.what}»: no time said for it (${from.joinToString(" + ") { "«${it.sentence}»" }}) — undated")
            t.copy(due = null, timed = false)
        }
    }

    /** Who's to do `t`, asked about the sentence of `who`'s it came from; null: as it is. */
    internal fun doer(a: Misheard.Asker, t: ParsedTask, said: List<Misheard.Said>): String? {
        val who = t.who.trim()
        if (t.event || who.isEmpty() || who == "אני") return null
        val (from, _) = Misheard.traced(t.what, said)
        val theirs = from.firstOrNull { it.who == who } ?: return null
        val r = a.ask(SYSTEM, WHO.replace("{who}", who).replace("{s}", theirs.sentence).replace("{what}", t.what), 8).trim().trim('"', '.')
        return if (OWNER in r) "אני" else null
    }

    /** Where `t` came from: each sentence it's traced to, with the one before and the one after; the owner as OWNER. */
    internal fun around(t: ParsedTask, said: List<Misheard.Said>): List<String> {
        val at = Misheard.traced(t.what, said).first.map { said.indexOf(it) }
        return at.flatMap { listOf(it - 1, it, it + 1) }.filter { it in said.indices }.distinct().sorted()
            .map { i -> said[i].let { (if (it.who == "אני") OWNER else it.who.ifEmpty { "?" }) + ": " + it.sentence } }
    }

    /** Where `t` came from, as RealTask asks: [around], the user as "אני". */
    internal fun lines(t: ParsedTask, said: List<Misheard.Said>): List<String> =
        around(t, said).map { if (it.startsWith("$OWNER: ")) "אני: " + it.removePrefix("$OWNER: ") else it }

    /** Whether `t` is real (see the object): one of the owner's asked of them or promised; an event they
     *  or theirs take part in, not one told of. null: not asked — another's task, or no sentence it's from. */
    internal fun real(a: Misheard.Asker, t: ParsedTask, said: List<Misheard.Said>): Boolean? {
        if (!t.event && t.who.trim() != "אני") return null
        val lines = around(t, said)
        if (lines.isEmpty()) return null
        val other = said.firstOrNull { it.who != "אני" && it.who.isNotEmpty() }?.who ?: "מישהו"
        val q = (if (t.event) REAL_EVENT else REAL_TASK).replace("{who}", other).replace("{lines}", lines.joinToString("\n")).replace("{what}", t.what)
        return a.yes(SYSTEM, q) >= if (t.event) MIN_REAL_EVENT else MIN_REAL_TASK
    }

    fun check(
        context: Context, s: Summarizer, items: List<ParsedTask>, said: List<Misheard.Said>, day: LocalDate, where: String,
        saved: List<ChatTask> = emptyList(), saidAt: Long = System.currentTimeMillis(),
    ): List<ParsedTask> {
        if (items.isEmpty() || said.isEmpty()) return items
        val a = Misheard.asker(s)
        val notes = mutableListOf<String>()
        // A day's name said on that day, left by the model with both days.
        val settled = items.map { t -> Chats.settle(t, saidAt, Misheard.traced(t.what, said).first.map { it.turn }) }
        val whose = settled.map { t ->
            try {
                doer(a, t, said)?.let { me -> notes += "«${t.who}: ${t.what}»: asked of the user — mine"; t.copy(who = me) } ?: t
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "asking who failed", e)
                t
            }
        }
        // Talked about, not asked, promised or attended: left out.
        val kept = whose.filter { t ->
            try {
                real(a, t, said) != false || false.also { notes += "«${t.who}: ${t.what}»: ${if (t.event) "only told of" else "not asked or promised"} — left out" }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "asking if real failed", e)
                true
            }
        }
        val zone = ZoneId.systemDefault()
        val savedDays = saved.filter { it.event }.mapNotNull { e -> (e.at ?: e.due)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } }.toSet()
        val out = undated(kept, said, day, zone, savedDays) { notes += it }
        if (notes.isNotEmpty()) Trail.note(context, "a call's tasks ($where):\n" + notes.joinToString("\n") { "  $it" })
        return out
    }
}

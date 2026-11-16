package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import kotlin.coroutines.cancellation.CancellationException

/**
 * The last check on a task of the user's, whatever made it (messages, a
 * call, an email, a service), asked about what it came from: something to
 * remember and do afterwards, and said clearly? Each source's own checks
 * (MessageTasks, CallTasks, ServiceTasks) ask who and whether it was asked
 * for; this one asks of every task, also those the user's own words are
 * behind, which none of them did (asked for, 10.11.2026: "many irrelevant
 * tasks are created, and sometimes purely wrong").
 *
 * What got through on the S25 (1–10.11.2026): a rule to keep ("לא להשתמש
 * בחלב רגיל"), an offer in a newsletter, a misunderstanding ("לשלוח את
 * הסנדיסק לתומר" from "ראית סנדיסק? 880"), and words that say nothing clear
 * ("לדעת מתי צריך להיות משהו"). The questions are general (no kinds of
 * actions or senders in them).
 *
 * Its answer is a [Verdict]: kept; for the user to look at ("לבדיקה":
 * shown apart, not notified until kept); or left out.
 */
object RealTask {
    private const val SYSTEM = "אתה בודק משימות שנכתבו אוטומטית משיחות והודעות של בעל הטלפון."
    private const val LATER = "מתוך השיחה (\"אני\" הוא בעל הטלפון):\n{lines}\n\nנכתבה מזה משימה של בעל הטלפון: \"{what}\".\n" +
        "האם זה משהו שבעל הטלפון צריך לזכור ולעשות אחרי השיחה, כי ביקשו ממנו או כי אמר שיעשה — ולא משהו שכבר נעשה בשיחה עצמה, " +
        "כלל שצריך להקפיד עליו, או הצעה שאפשר להיענות לה אם רוצים? ענה רק כן או לא."
    private const val CLEAR = "משימה שנכתבה אוטומטית: \"{what}\".\nהאם היא אומרת איזו פעולה לעשות, במילים מוכרות שיש להן משמעות — גם אם חסר בה מתי, איפה או למי? ענה רק כן או לא."
    /** For a time or a thing, not a way to behave from now on ("לא לחנות שם מחר" is; "לא להשתמש בחלב רגיל" isn't). */
    private const val ONCE = "משימה שנכתבה אוטומטית: \"{what}\".\nהאם היא על פעם מסוימת או דבר מסוים שצריך לעשות — ולא הנחיה כללית איך להתנהג תמיד מעכשיו? ענה רק כן או לא."

    /** P("כן") to keep it; between [OUT] and this: for the user to look at. Set on the Mac (RealTaskMacTest). */
    internal var KEEP = 0.6f
    /** P("כן") under this: left out. */
    internal var OUT = 0.2f
    /** P("כן") of [ONCE] under this: a rule, for the user to look at. On the Mac, rules at 0.15 or
     *  less, tasks at 0.53 or more ("לכבות את הדוד"; "לא לחנות בחניה של השכן מחר" 0.93). */
    internal var ONCE_KEEP = 0.4f

    enum class Verdict { KEEP, REVIEW, OUT }

    /** P("כן") of each question, for the trail and the Mac. */
    data class Asked(val later: Float, val clear: Float, val once: Float = 1f)

    fun ask(a: Misheard.Asker, what: String, lines: List<String>): Asked {
        val clear = a.yes(SYSTEM, CLEAR.replace("{what}", what))
        // Not clear at all: no need to ask more.
        if (clear < OUT) return Asked(1f, clear)
        val once = a.yes(SYSTEM, ONCE.replace("{what}", what))
        val later = if (lines.isEmpty()) 1f else a.yes(SYSTEM, LATER.replace("{lines}", lines.joinToString("\n")).replace("{what}", what))
        return Asked(later, clear, once)
    }

    /** Left out only when it's unclear, or not to do; a rule rather than a task goes to the user (a
     *  "don't" for one day reads like one). */
    /**
     * The user's tasks among `items` asked about (others' and events as they are): kept, marked for
     * review, or left out. `lines`: what each came from, "who: what was said", the user as "אני".
     * The words of one left out aren't kept in the trail: left out, they're nowhere else either.
     */
    fun check(context: Context, a: Misheard.Asker, items: List<ParsedTask>, owner: String, where: String, lines: (ParsedTask) -> List<String>): List<ParsedTask> {
        val notes = mutableListOf<String>()
        val out = items.mapNotNull { t ->
            if (t.event || !Reminders.isMine(t.who, owner) && t.who.trim() != Chats.EVERYONE) return@mapNotNull t
            try {
                val p = ask(a, t.what, lines(t))
                val said = "later %.2f, clear %.2f, once %.2f".format(p.later, p.clear, p.once)
                when (verdict(p)) {
                    Verdict.KEEP -> t
                    Verdict.REVIEW -> t.copy(review = true).also { notes += "«${t.who}: ${t.what}»: not sure ($said) — to review" }
                    Verdict.OUT -> null.also { notes += "a task of ${t.what.split(' ').size} words: not a task ($said) — left out" }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "asking failed", e)
                // Kept, but said: a release build keeps no log (a task of brackets alone got through, 14.11.2026).
                t.also { notes += "a task of ${t.what.split(' ').size} words: couldn't ask (${e.javaClass.simpleName}: ${e.message?.take(80)}) — kept" }
            }
        }
        if (notes.isNotEmpty()) Trail.note(context, "real tasks? ($where):\n" + notes.joinToString("\n") { "  $it" })
        return out
    }

    private const val TAG = "RealTask"

    fun verdict(p: Asked): Verdict = when {
        minOf(p.later, p.clear) < OUT -> Verdict.OUT
        minOf(p.later, p.clear) >= KEEP && p.once >= ONCE_KEEP -> Verdict.KEEP
        else -> Verdict.REVIEW
    }
}

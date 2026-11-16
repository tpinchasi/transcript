package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import kotlin.coroutines.cancellation.CancellationException

/**
 * "אילו אירועים לשמור?", "אילו משימות לשמור?" (the user, 11.11.2026: a prompt
 * per kind, per contact, set by what they are and changed by hand): each event
 * and task of theirs asked about the words written for its kind
 * (ContactProfile.wanted). Kept; not sure, for the user to look at
 * ("לבדיקה", as RealTask's); or left out. None written ("", "הכול"): kept
 * without asking. The question is general: the user's words are the only
 * thing in it that's about them.
 */
object Wanted {
    private const val SYSTEM = "אתה עוזר לבעל הטלפון לשמור רק את מה שהוא רוצה מתוך מה שנכתב אוטומטית מהשיחות וההודעות שלו."
    private const val ASK = "בעל הטלפון רוצה לשמור {from}רק {kinds} כאלה: \"{wanted}\".\n{item}\n" +
        "האם זה מתאים למה שהוא רוצה לשמור? ענה רק כן או לא."

    /** P("כן") to keep it; between [OUT] and this: for the user to look at. Set on the Mac (WantedMacTest). */
    internal var KEEP = 0.5f
    /** P("כן") under this: left out. Low: what's left out the user never sees, what's to review they
     *  do. On the Mac (42 cases) a wanted one was at 0.04 ("לקנות לאבא תרופות" with "במה צריך לעזור",
     *  from mother's messages), unwanted ones at 0.05 and 0.15; the rest at 0.02 or less. Asking for
     *  "roughly" kept every wanted one but 4 of 14 unwanted ones too. */
    internal var OUT = 0.03f

    /** The question about `t`, with `wanted` the words written for its kind; `with`: who the messages
     *  are with ("אמא שלי"), so that "אירועים" from a child takes their classmate's party in. Who's to do
     *  it said in full: "של כולם" read as nobody's, a group's "להביא כובע לטיול" at 0.00 on the Mac. */
    internal fun question(t: ParsedTask, wanted: String, owner: String, with: String = ""): String {
        val who = t.who.trim()
        val item = when {
            t.event -> "אירוע: \"${t.what}\""
            who == Chats.EVERYONE -> "משימה שכל אחד צריך לעשות, גם בעל הטלפון: \"${t.what}\""
            Reminders.isMine(who, owner) -> "משימה שבעל הטלפון צריך לעשות: \"${t.what}\""
            else -> "משימה ש$who צריך לעשות (לא בעל הטלפון): \"${t.what}\""
        }
        return ASK.replace("{from}", if (with.isBlank()) "" else "מהשיחות וההודעות עם ${with.trim()} ")
            .replace("{kinds}", if (t.event) "אירועים" else "משימות").replace("{wanted}", wanted.replace('\n', ' ')).replace("{item}", item)
    }

    /** Who `profile`'s messages are with, in a few words: the first of "who are they" ("אשתי. עובדת…": "אשתי"). */
    internal fun with(profile: ContactProfile): String =
        profile.about.lineSequence().firstOrNull().orEmpty().substringBefore('.').trim().takeIf { it.split(' ').size <= 6 }.orEmpty()

    fun verdict(p: Float): RealTask.Verdict = when {
        p >= KEEP -> RealTask.Verdict.KEEP
        p < OUT -> RealTask.Verdict.OUT
        else -> RealTask.Verdict.REVIEW
    }

    /** `items` of `person`'s, each kept as its kind's words say. Its own words aren't kept in the
     *  trail when left out: left out, they're nowhere else either. */
    fun check(context: Context, a: Misheard.Asker, items: List<ParsedTask>, profile: ContactProfile, owner: String, where: String): List<ParsedTask> {
        val notes = mutableListOf<String>()
        val out = items.mapNotNull { t ->
            val wanted = profile.wanted(t) ?: return@mapNotNull t
            try {
                val p = a.yes(SYSTEM, question(t, wanted, owner, with(profile)))
                val kind = if (t.event) "an event" else "a task"
                when (verdict(p)) {
                    RealTask.Verdict.KEEP -> t
                    RealTask.Verdict.REVIEW -> t.copy(review = true).also { notes += "$kind «${t.what}»: not sure it's wanted (%.2f) — to review".format(p) }
                    RealTask.Verdict.OUT -> null.also { notes += "$kind of ${t.what.split(' ').size} words: not wanted (%.2f) — left out".format(p) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "asking failed", e)
                t.also { notes += "${if (t.event) "an event" else "a task"} of ${t.what.split(' ').size} words: couldn't ask (${e.javaClass.simpleName}: ${e.message?.take(80)}) — kept" }
            }
        }
        if (notes.isNotEmpty()) Trail.note(context, "wanted? ($where):\n" + notes.joinToString("\n") { "  $it" })
        return out
    }

    private const val TAG = "Wanted"
}

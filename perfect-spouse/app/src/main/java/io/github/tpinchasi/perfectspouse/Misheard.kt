package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import kotlin.coroutines.cancellation.CancellationException

/**
 * A task or event that came out of misheard words: found, repaired when a
 * word a letter away makes sense of it, left out when it can't be made sense
 * of (asked for, 28.10.2026: a call with the user's wife made "חיים שלי:
 * להספיק מה שנשאר מהאננה לקניון איילון" from "אתה יכול לחסוך את מה שנותר
 * מהאננה, בבקשה?" — she asked him to cut up what was left of the pineapple —
 * and the voice button saved "להחליף את השואב הידני הארחוטי").
 *
 * Gemma can't repair a word itself: asked, it copied the transcript back,
 * or guessed ("אננה" → "איילון"). It can tell a word that doesn't fit, and
 * which of a few sentences makes sense. So the words come from a word list
 * (Words: the real words a letter away) and from its own spelling of the
 * sentence, and it only chooses:
 *
 * 1. Suspects: words the list doesn't have, or has as much rarer than a word
 *    a letter away; and a word the model says doesn't fit the sentence and
 *    then, asked about that word alone, confirms.
 * 2. For each, the sentence with each candidate, scored by how sure the
 *    model is it makes sense ("כן", Summarizer.yes); the best kept only if
 *    it beats the sentence as it is — and, for a word that may be real,
 *    only if a second question agrees.
 * 3. Left out only if a word that isn't one is left that the model also
 *    says is wrong, and the sentence as a whole doesn't make sense.
 *
 * Asked only in general terms: nothing about kinds of words or tasks.
 */
object Misheard {

    /** What it asks: the summary model on the phone, llama-server on the Mac (MisheardMacTest). */
    interface Asker {
        fun ask(system: String, user: String, maxTokens: Int): String
        /** 0..1: how sure it is its answer starts with "כן". */
        fun yes(system: String, user: String): Float
    }

    fun asker(s: Summarizer) = object : Asker {
        override fun ask(system: String, user: String, maxTokens: Int) = s.ask(system, user, maxTokens, temperature = 0f)
        override fun yes(system: String, user: String) = s.yes(system, user)
    }

    /** `text`: as it is, repaired, or null to leave the item out. `fixed`: each word changed, to what.
     *  `likelier`: a suspect not changed, and the word that made more sense of it, if one did (too little to repair it). */
    data class Result(
        val text: String?, val fixed: Map<String, String> = emptyMap(), val suspects: List<String> = emptyList(), val wrong: List<String> = emptyList(),
        val likelier: Map<String, String> = emptyMap(),
    ) {
        val changed get() = fixed.isNotEmpty()
    }

    private const val CHECK = "אתה בודק משפטים שנכתבו מתמלול אוטומטי של שיחה."
    private const val FIXER = "אתה מתקן שגיאות של תמלול אוטומטי בעברית."
    private const val SPOT = """השורה הזאת נכתבה מתמלול אוטומטי של שיחה. בתמלול כזה יש לפעמים מילה שנשמעה לא נכון — מילה שלא קיימת בעברית, או מילה שהמשפט איתה לא הגיוני.
"{t}"
קרא אותה כמו שאדם היה קורא, ושאל אם כל מילה בה היא מילה רגילה שמתאימה למשפט. ענה "תקין" או "שגוי — " והמילה. בלי הסברים."""
    private const val CONFIRM = "משפט מתמלול אוטומטי: \"{t}\".\nהאם \"{w}\" היא מילה שאנשים באמת אומרים, והמשפט איתה מובן? ענה רק \"כן\" או \"לא\"."
    private const val CHOOSE = "בתמלול אוטומטי נכתב: \"{t}\". ייתכן שהמילה \"{w}\" נשמעה לא נכון.\nאיזו מהמילים האלה נאמרה, כנראה?\n{opts}\nכתוב רק את המספר."
    private const val SPELL = "כתוב את המשפט הזה בכתיב תקני, ותקן מילים שנשמעו לא נכון בתמלול. כתוב רק את המשפט.\n\"{t}\""
    private const val SENSE = "האם המשפט הזה הגיוני ומובן? ענה רק \"כן\" או \"לא\".\n\n\"{t}\""
    private const val NAME = "במשפט \"{t}\", האם \"{w}\" הוא שם של אדם, מקום, חברה, מותג או מוצר? ענה רק \"כן\" או \"לא\"."
    private val WORD = Regex("[א-ת'\"׳״]+")

    /**
     * `text` checked, and repaired or left out (see the class). `around`:
     * what the sentence is part of, for judging it (a call's turn: the
     * sentence with what was said around it); none for a line on its own.
     */
    fun check(a: Asker, words: Words, text: String, around: (String) -> String = { it }, log: (String) -> Unit = {}): Result {
        val toks = WORD.findAll(text).map { it.value }.toList()
        // A name, a place or a brand the list lacks, or has as rarer than a word a letter away
        // ("מטרנה", "הירקון"; "עומרי", not "עומר"): not misheard. Garbles scored under 28 on the Mac.
        val nameLike = HashMap<String, Float>()
        fun name(w: String) = nameLike.getOrPut(w) { a.yes(FIXER, NAME.replace("{t}", text).replace("{w}", w)) * 100 }
        val unknown = toks.filter { !words.known(it) }.filter { name(it) < 30 }
        val nonwords = unknown + toks.filter { it !in unknown && words.known(it) && words.doubtful(it) && name(it) < 20 }
        val spot = spotted(a, text)
        if (nonwords.isEmpty() && spot == null) return Result(text)
        log("suspects: not words $unknown, doubtful ${nonwords - unknown.toSet()}, didn't fit ${spot ?: "-"}")

        fun sense(t: String) = a.yes(CHECK, SENSE.replace("{t}", around(t))) * 100
        // Its own spelling of the sentence: a word changed in it is a candidate.
        val rt = WORD.findAll(a.ask(FIXER, SPELL.replace("{t}", text), 80).trim().trim('"')).map { it.value }.toList()
        val reread = if (rt.size == toks.size) toks.zip(rt).filter { (x, y) -> x != y }.toMap() else emptyMap()
        if (reread.isNotEmpty()) log("its own spelling: $reread")

        var cur = text
        val todo = ArrayDeque((nonwords + listOfNotNull(spot)).distinct())
        val done = mutableSetOf<String>()
        val fixed = linkedMapOf<String, String>()
        val wrong = mutableListOf<String>()
        val likelier = linkedMapOf<String, String>()
        var again = 0
        while (todo.isNotEmpty()) {
            val w = todo.removeFirst()
            done += w
            val cands = (words.near(Words.bare(w)) + words.commoner(w) + listOfNotNull(reread[w]))
                .distinct().filter { Words.bare(it) != Words.bare(w) }
            val base = sense(cur)
            val scores = cands.map { sense(cur.replace(w, it)) to it }.sortedByDescending { it.first }
            val (top, pick) = scores.firstOrNull() ?: (0f to w)
            fun agreed() = pick == reread[w] || chosen(a, cur, w, cands) == pick
            val ok = when {
                w in unknown -> top >= 70 && (top >= base + 5 || pick == reread[w] || (top >= base && chosen(a, cur, w, cands) == pick))
                // Or a small win that both its own spelling and its pick of the words agree on ("מהאננס": 96 to 95).
                w in nonwords -> top >= 70 && ((top >= base + 5 && agreed()) || (top >= base && pick == reread[w] && chosen(a, cur, w, cands) == pick))
                else -> top >= 70 && top >= base + 25 && ((base < 20 && top >= 90) || chosen(a, cur, w, cands) == pick)
            }
            log("$w (${base.toInt()}): " + scores.take(3).joinToString { "${it.second} ${it.first.toInt()}" } + if (ok) " -> $pick" else " -> kept")
            if (ok) {
                cur = cur.replace(w, pick)
                fixed[w] = pick
                // Once: a word that didn't fit only next to the one now repaired.
                if (again++ < 1) spotted(a, cur)?.takeIf { it !in done && it != pick }?.let { todo += it }
            } else {
                if (top > base && pick != w) likelier[w] = pick
                if (w in unknown && confirmed(a, cur, w)) wrong += w
            }
        }
        if (wrong.isNotEmpty()) {
            val whole = sense(cur)
            log("still wrong: $wrong; the sentence makes sense: ${whole.toInt()}")
            // Never for what may be a name ("ומטרנה": 15 to be one).
            if (whole < 50 && wrong.all { name(it) < 15 }) return Result(null, fixed, nonwords + listOfNotNull(spot), wrong, likelier)
        }
        return Result(cur, fixed, nonwords + listOfNotNull(spot), wrong, likelier)
    }

    /** The word the model says doesn't fit, if it confirms it about that word alone. */
    private fun spotted(a: Asker, t: String): String? {
        val r = a.ask(FIXER, SPOT.replace("{t}", t), 20).trim()
        if (!r.startsWith("שגוי") || "—" !in r) return null
        val said = r.substringAfter("—").trim().trim('"', '.', '״')
        if (said.isEmpty()) return null
        val w = WORD.findAll(t).map { it.value }.firstOrNull { it == said || it.endsWith(said) || said.endsWith(it) } ?: return null
        return w.takeIf { confirmed(a, t, it) }
    }

    private fun confirmed(a: Asker, t: String, w: String) =
        a.ask(FIXER, CONFIRM.replace("{t}", t).replace("{w}", w), 3).trim().startsWith("לא")

    private fun chosen(a: Asker, t: String, w: String, cands: List<String>): String {
        val opts = listOf(w) + cands
        val r = a.ask(FIXER, CHOOSE.replace("{t}", t).replace("{w}", w).replace("{opts}", opts.mapIndexed { i, o -> "${i + 1}. $o" }.joinToString("\n")), 4)
        val n = r.filter { it.isDigit() }.toIntOrNull() ?: 0
        return opts.getOrElse(n - 1) { w }
    }

    // ---- On the phone: a call's, the messages', the voice button's ----

    private const val TAG = "Misheard"
    /** The user, as the questions call them. */
    private const val OWNER = "בעל הטלפון"
    private const val REDO = "{who} אמר/ה בשיחה עם בעל הטלפון: \"{t}\"\nכתוב את המשימה שעולה מזה, בשורה אחת בצורה \"מי: מה לעשות\" — \"מי\" הוא \"אני\" אם בעל הטלפון צריך לעשות את זה, או \"{who}\" אם {who}. בלי הסברים."

    /** A sentence of a call, who said it, and it with the sentence after it in their turn (to judge it in: "…מהאננה, בבקשה? שיהיה לנו מה לנשנש."). */
    data class Said(val who: String, val sentence: String, val turn: String)

    /** A call's sentences: each speaker's turns cut at . ? !; the owner (`me`) as "אני". */
    fun sentences(t: Transcript, me: String): List<Said> {
        if (t.segments.isEmpty()) return emptyList()
        val turns = mutableListOf<Pair<String, String>>()
        var prev: Int? = -1
        for (seg in t.segments) {
            val name = seg.speaker?.let { t.speakers.getOrNull(it) }.orEmpty()
            val who = if (me.isNotBlank() && name.trim() == me.trim()) "אני" else name
            if (turns.isNotEmpty() && seg.speaker == prev) turns[turns.size - 1] = turns.last().first to turns.last().second + " " + seg.text.trim()
            else turns += who to seg.text.trim()
            prev = seg.speaker
        }
        return turns.flatMap { (who, turn) ->
            val parts = turn.split(Regex("(?<=[.?!])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
            parts.mapIndexed { i, p -> Said(who, p, (listOf(p) + parts.getOrNull(i + 1)).filterNotNull().joinToString(" ")) }
        }
    }

    private fun stem(w: String) = w.replace(Regex("^[והבלמשכ]{1,2}(?=[\u05D0-\u05EA]{3})"), "")

    /** The sentences an item's words come from (each word: the last sentence that has it), and its words none has. */
    internal fun traced(what: String, said: List<Said>): Pair<List<Said>, List<String>> {
        val words = WORD.findAll(what).map { Words.bare(it.value) }.filter { it.length > 2 }.toList()
        val from = mutableListOf<Said>()
        val none = mutableListOf<String>()
        for (w in words) {
            val hit = said.lastOrNull { s -> WORD.findAll(s.sentence).any { stem(Words.bare(it.value)) == stem(w) } }
            if (hit == null) none += w else if (hit !in from) from += hit
        }
        return from to none
    }

    /**
     * A summary's items checked (see the class): repaired, or left out. With
     * `said` (a call's sentences), an item with a suspect is traced to what
     * was said; when the words that made it were misheard, or it mixes
     * sentences or has words none of them has (the summary's own), it's
     * written again from the sentence, repaired, with who's to do it. Each
     * one found goes in the trail, with why (asked for, to look into).
     */
    fun items(context: Context, s: Summarizer, items: List<ParsedTask>, said: List<Said>, where: String): List<ParsedTask> {
        if (items.isEmpty()) return items
        val words = Words.load(context) ?: return items
        val a = asker(s)
        return items.mapNotNull { item ->
            try {
                one(context, a, words, item, said, where)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "checking failed", e)
                item
            }
        }
    }

    private fun one(context: Context, a: Asker, words: Words, item: ParsedTask, said: List<Said>, where: String): ParsedTask? {
        val (out, trail) = item(a, words, item, said)
        if (trail.isNotEmpty()) Trail.note(context, (listOf(trail[0] + " ($where)") + trail.drop(1)).joinToString("\n"))
        return out
    }

    /** One item, and what was found (for the trail; empty when nothing was suspect). */
    internal fun item(a: Asker, words: Words, item: ParsedTask, said: List<Said>): Pair<ParsedTask?, List<String>> {
        val steps = mutableListOf<String>()
        val r = check(a, words, item.what, log = { steps += it })
        if (r.suspects.isEmpty()) return item to emptyList()
        val (from, none) = traced(item.what, said)
        val trail = mutableListOf("misheard? «${item.who.ifBlank { "-" }}: ${item.what}»")
        if (from.isNotEmpty()) trail += "  from: " + from.joinToString(" + ") { "${it.who}: «${it.sentence}»" }
        if (none.isNotEmpty()) trail += "  words none of them has (the summary's own): $none"
        steps.forEach { trail += "  $it" }
        var out: ParsedTask? = if (r.text == null) null else item.copy(what = r.text)
        // Written again from what was said: a task (not an event) someone else said to the user, from
        // the sentence its suspect word was heard in. Not from another of its sentences: the suspect
        // was the summary's own word, and a sentence sharing only "לבדוק" with it became «תומר עקירב:
        // לבדוק את בעל הטלפון», and "טוב, בסדר." «אני: להמשיך בשיחה» (S25, 3.11.2026).
        val main = from.firstOrNull { f -> r.suspects.any { w -> WORD.findAll(f.sentence).any { stem(Words.bare(it.value)) == stem(Words.bare(w)) } } }
        if (!item.event && main != null && main.who != "אני") {
            val fixedSaid = check(a, words, main.sentence, { t -> main.turn.replace(main.sentence, t) }, log = { trail += "  said: $it" })
            if (fixedSaid.text != null && (fixedSaid.changed || from.size > 1 || none.isNotEmpty())) {
                val redo = a.ask(FIXER, REDO.replace("{who}", main.who).replace("{t}", fixedSaid.text), 60).trim().trim('"').lineSequence().first()
                val who = redo.substringBefore(":", "").trim()
                val what = redo.substringAfter(":", redo).trim().trim('"', '.')
                // The question's name for the user is never in a task: as its doer, it's the user; in its words, it's not
                // what was said («בעל הטלפון: להכין פיצה טעימה», 5.11.2026).
                val again = if (what.isEmpty() || OWNER in what) null else check(a, words, what)
                if (again?.text != null && (again.suspects.isEmpty() || again.changed)) {
                    out = item.copy(who = if (who == "אני" || who == OWNER || who.isEmpty()) "אני" else who, what = again.text)
                    trail += "  said, repaired: «${fixedSaid.text}» → written again"
                }
            }
        }
        trail += if (out == null) "  → left out" else if (out == item) "  → kept as it was" else "  → «${out.who}: ${out.what}»"
        return out to trail
    }

    /** What the voice button heard, repaired where it can be; never left out (the user sees it, and can fix it). */
    fun heard(context: Context, s: Summarizer, text: String): String {
        val words = Words.load(context) ?: return text
        return try {
            val steps = mutableListOf<String>()
            val r = check(asker(s), words, text, log = { steps += it })
            if (r.changed) Trail.note(context, "misheard? «$text» (the voice button)\n" + steps.joinToString("\n") { "  $it" } + "\n  → «${r.text}»")
            if (r.changed) r.text ?: text else text
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "checking failed", e)
            text
        }
    }
}

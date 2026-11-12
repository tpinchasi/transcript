package io.github.tpinchasi.perfectspouse

import android.content.Context

/**
 * A summary's task or event none of whose words is in what the summary read: made up, left out.
 * חיים שלי's shopping list of 30 lines (read as "[רשימת קניות: 30 פריטים — כבר ברשימת הקניות]",
 * Chats.linesOf) gave "להכין צלעות לארוחת הערב", and "ירקות בסוקולוב" on the shopping list: neither
 * word anywhere in her messages (S25, 12.11.2026). Misheard asks about words none of the sentences has
 * only for what was heard or read (voice, pictures); typed messages had no check at all.
 *
 * Lenient on purpose: one word of the item's (of three letters or more, by its stem: "לרופא" is
 * "רופא") in what was read keeps it. Only an item made of the summary's own words is left out.
 */
object Grounded {
    private val WORD = Regex("[א-ת'\"׳״]+")
    private val LATIN = Regex("[A-Za-z]{2,}")

    /** A word without the letters that join it ("ו", "ה", "ב", "ל", "מ", "ש", "כ"), as Misheard's. */
    private fun stem(w: String) = w.replace(Regex("^[והבלמשכ]{1,2}(?=[א-ת]{3})"), "")

    /** Its words of three letters or more; not an abbreviation ("ש״ח", "מע״מ"): the summary may write it otherwise. */
    private fun words(t: String) = WORD.findAll(t).map { Words.bare(it.value).trim('\'', '"', '׳', '״') }
        .filter { it.length > 2 && it.none { c -> c in "'\"׳״" } }.toList()

    /** What was read (`read`: the header and every line, earlier ones too), as stems; null when it isn't
     *  mostly Hebrew: a summary of an English chat is written in Hebrew, its words not the messages'. */
    internal fun stems(read: String): Set<String>? {
        val hebrew = words(read)
        if (hebrew.size < LATIN.findAll(read).count()) return null
        return hebrew.flatMap { listOf(it, stem(it)) }.toSet()
    }

    /** Whether `t` is the summary's own: it has words, and none of them is in `read`. */
    internal fun madeUp(t: ParsedTask, read: Set<String>): Boolean {
        val ws = words(t.what)
        return ws.isNotEmpty() && ws.none { it in read || stem(it) in read }
    }

    /** `items` without the made-up ones (madeUp), each left out noted in the trail by its size alone
     *  (as RealTask's: left out, its words are nowhere else either). */
    fun check(context: Context, items: List<ParsedTask>, read: String, where: String): List<ParsedTask> {
        val stems = stems(read) ?: return items
        val (out, kept) = items.partition { madeUp(it, stems) }
        if (out.isNotEmpty()) Trail.note(context, "made up? ($where):\n" + out.joinToString("\n") { t ->
            "  ${if (t.event) "an event" else "a task"} of ${t.what.split(' ').size} words: none of its words in the messages — left out"
        })
        return kept
    }
}

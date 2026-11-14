package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import java.io.File
import java.lang.ref.SoftReference

/**
 * Hebrew words and how common they are: to tell a word misheard in a
 * transcript ("הארחוטי") from a real one, and to find the real ones a letter
 * away (Misheard). The list is FrequencyWords' Hebrew (Hermit Dave, from
 * OpenSubtitles 2018, CC BY-SA 4.0), downloaded with the models
 * (Models.wordList). Words seen fewer than [LEAST] times are left out: that
 * far down, a subtitles list is typos as much as words ("שבתא"). Known too:
 * the words of the user's own typed messages (a parents' group's "צהרון",
 * rare in subtitles) and the names of the people followed.
 *
 * The rules were tried on the Mac with the same model, 28.10.2026: of 37
 * everyday tasks none changed, of 23 lightly misheard ones 17 were repaired,
 * of 10 badly garbled ones 8 were left out, and of 12 kept aside until the
 * rules were set, 11 came out right.
 */
class Words(private val freq: Map<String, Int>, private val extra: Set<String> = emptySet()) {

    fun count(w: String): Int = freq[w] ?: 0

    /** The same, but `ws` not known for being typed: a message's own words, to check its spelling
     *  ("צריך חצאת ברבע ל": "חצאת" is known only from that message, Shopping.inSentence). */
    fun without(ws: Collection<String>) = Words(freq, extra - ws.map(::bare).toSet())

    /** How common, as written or with a prefix taken off (a quarter as much). */
    private fun anyCount(w: String): Int {
        var best = count(w)
        for (p in PREFIXES) if (p.isNotEmpty() && w.startsWith(p) && w.length - p.length >= 2) best = maxOf(best, count(w.substring(p.length)) / 4)
        return best
    }

    /** A word: in the list (as written, or with a prefix taken off), one of the user's own, or a name. */
    fun known(w: String): Boolean {
        val b = bare(w)
        if (b in extra || anyCount(b) > 0) return true
        return PREFIXES.any { it.isNotEmpty() && b.startsWith(it) && b.substring(it.length) in extra }
    }

    /** The words one letter away from `w` (swapped, missing or extra), the [count] ones most common. */
    private fun edits(w: String, n: Int): List<String> {
        val base = w.map { FINAL[it] ?: it }.joinToString("")
        val out = HashSet<String>()
        for (i in 0..base.length) {
            for (c in LETTERS) {
                out += base.substring(0, i) + c + base.substring(i)
                if (i < base.length) out += base.substring(0, i) + c + base.substring(i + 1)
            }
            if (i < base.length) out += base.substring(0, i) + base.substring(i + 1)
        }
        return out.asSequence().filter { it.length >= 2 }.map(::norm).filter { it != w && it != norm(base) && anyCount(it) > 0 }
            .sortedByDescending(::anyCount).take(n).toList()
    }

    /** Real words a letter away from the word without its prefix, the prefix kept:
     *  a sound-alike letter swapped first (שולכן → שולחן), then by how common. */
    fun near(w: String, n: Int = 8): List<String> {
        val found = mutableListOf<Triple<Int, Int, String>>()
        for (p in PREFIXES) {
            if (!w.startsWith(p) || w.length - p.length < 2) continue
            val stem = w.substring(p.length)
            for (c in edits(stem, 40)) if (c in freq && kotlin.math.abs(c.length - stem.length) <= 1) found += Triple(kind(stem, c), -count(c), p + c)
        }
        return found.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }.filter { it != w }.distinct().take(n)
    }

    /** Words one swapped letter away, much more common than the word (אננה,
     *  75 times; אננס, 462), the prefix kept. A word the list has as written
     *  is compared as written ("לתדלק", not ל + "הדלק"). */
    fun commoner(w: String): List<String> {
        val b = bare(w)
        val found = mutableListOf<Pair<Int, String>>()
        for (p in if (b in freq) listOf("") else PREFIXES) {
            if (!b.startsWith(p) || b.length - p.length < 2) continue
            val stem = b.substring(p.length)
            val own = count(stem)
            if (own >= 1000) continue
            for (c in edits(stem, 2000)) {
                val n = count(c)
                if (c.length == stem.length && n >= 200 && n >= RARER * maxOf(own, 1)) found += n to p + c
            }
        }
        return found.sortedByDescending { it.first }.map { it.second }.distinct().take(4)
    }

    /** In the list, but likely a mishearing: much rarer than a word a letter
     *  away, or known only with a prefix taken off and a sound-alike letter
     *  away from a word (שולכן: ש + "ולכן", but שולחן). */
    fun doubtful(w: String): Boolean {
        val b = bare(w)
        if (b in extra) return false
        if (count(b) > 0) return commoner(w).isNotEmpty()
        return near(b).any { it.length == b.length && kind(b, it) == 0 && it in freq }
    }

    companion object {
        private const val TAG = "Words"
        const val LEAST = 20
        const val RARER = 5
        private const val LETTERS = "אבגדהוזחטיכלמנסעפצקרשת"
        private val FINAL = mapOf('ך' to 'כ', 'ם' to 'מ', 'ן' to 'נ', 'ף' to 'פ', 'ץ' to 'צ')
        private val TO_FINAL = FINAL.entries.associate { (k, v) -> v to k }
        val PREFIXES = listOf(
            "", "ו", "ה", "ב", "ל", "מ", "ש", "כ", "וה", "וב", "ול", "ומ", "וש", "וכ", "מה", "שה", "שב", "של", "שמ", "כש", "לכש",
            "ובה", "ושה", "מש", "בה", "לה", "כה",
        )
        /** Letters a transcript confuses: they sound alike, or nearly. */
        private val ALIKE = listOf("תטס", "סשצז", "כחק", "בופ", "אעה", "דט", "מנ", "לר", "גק", "יו")
        private const val PUNCT = "'\"׳״"
        private val HEBREW = Regex("[א-ת]+")

        fun bare(w: String) = w.trim { it in PUNCT }

        /** Final letters as written: a final form only at the end. */
        fun norm(w: String): String {
            if (w.isEmpty()) return w
            val plain = w.map { FINAL[it] ?: it }.joinToString("")
            return plain.dropLast(1) + (TO_FINAL[plain.last()] ?: plain.last())
        }

        private fun alike(a: Char, b: Char): Boolean {
            val x = FINAL[a] ?: a
            val y = FINAL[b] ?: b
            return ALIKE.any { x in it && y in it }
        }

        /** 0: one sound-alike letter swapped; 1: another letter swapped; 2: a letter missing or extra. */
        fun kind(stem: String, c: String): Int {
            if (stem.length != c.length) return 2
            val d = stem.indices.filter { stem[it] != c[it] }
            return if (d.size == 1 && alike(stem[d[0]], c[d[0]])) 0 else 1
        }

        /** "word count" lines, Hebrew words seen at least `least` times. */
        fun parse(lines: Sequence<String>, least: Int = LEAST): Map<String, Int> {
            val out = HashMap<String, Int>()
            for (l in lines) {
                val sp = l.indexOf(' ')
                if (sp <= 0) continue
                val w = l.substring(0, sp)
                val n = l.substring(sp + 1).trim().toIntOrNull() ?: continue
                if (n >= least && HEBREW.matches(w)) out[w] = n
            }
            return out
        }

        private var cached: SoftReference<Words>? = null

        /** The list with the user's own words, or null until it's downloaded. Kept while memory allows. */
        @Synchronized
        fun load(context: Context): Words? {
            cached?.get()?.let { return it }
            val raw = Models.wordListFile(context) ?: return null
            // Filtered once (1.2 million lines, most of them too rare to keep).
            val kept = File(context.filesDir, "words-$LEAST.txt")
            val freq = try {
                if (kept.length() == 0L) {
                    val f = parse(raw.bufferedReader().lineSequence())
                    kept.bufferedWriter().use { w -> f.forEach { (k, v) -> w.write("$k $v\n") } }
                    f
                } else {
                    parse(kept.bufferedReader().lineSequence(), 0)
                }
            } catch (e: Exception) {
                Log.w(TAG, "couldn't read the word list", e)
                return null
            }
            return Words(freq, own(context)).also { cached = SoftReference(it) }
        }

        /** Words the user's typed messages use (not transcribed or read from
         *  pictures), and the names of the people followed and the family. */
        private fun own(context: Context): Set<String> {
            val out = HashSet<String>()
            fun add(text: String) = HEBREW.findAll(text).forEach { out += it.value }
            runCatching {
                Chats.all(context).forEach { c ->
                    add(c.name)
                    c.messages.forEach { m -> if (m.voice == null && m.media == null) add(m.text) }
                }
                Settings.load(context).autoContacts.keys.forEach(::add)
                Family.all(context).forEach { f -> f.names.forEach(::add) }
                add(MyVoice.load(context).name)
            }.onFailure { Log.w(TAG, "couldn't read the user's own words", it) }
            return out
        }
    }
}

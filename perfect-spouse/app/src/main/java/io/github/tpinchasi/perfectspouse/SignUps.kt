package io.github.tpinchasi.perfectspouse

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Signing up in a shared sheet: a row waiting for a name — a turn on a date
 * (נשק וסע, a class's breakfasts), something to bring (a party's "מה להביא |
 * מי מביא"), a role. Found in the sheet as Documents reads it: the columns
 * for names (by their headings: "מי מביא", "שם", "הורה מלווה"; in a sheet of
 * dates, any column with a heading that isn't the date's, a weekday's, a
 * time's or a note's), what each row is (its date, or its first column's
 * words), and the empty cells. Also the rows already naming the user or their
 * family. The user picks a row, and their name is written into its empty
 * cell (GoogleSheets). A sheet laid out otherwise (names across the top,
 * marks in cells) has nothing found: it's opened instead. (18.10.2026)
 */
object SignUps {
    /** An empty cell for a name: in `tab`, `row` (from 1) and `column` (from 0). */
    data class Slot(
        val tab: String,
        val row: Int,
        val column: Int,
        /** What the row is: "יום ג׳ 10.11", "עוגה · 2". */
        val label: String,
        /** Its date, in a sheet of dates: the turn becomes an event. */
        val date: LocalDate?,
        /** Its column's heading ("הורה מלווה 2", "מי מביא"). */
        val heading: String,
        /** Who's already down on that row. */
        val others: List<String>,
    )

    /** `free`, in the sheet's order (soonest first, by date); `mine`: what the user or their family are down for, with whose name ("עופרי — שתייה"). */
    class Found(val free: List<Slot>, val mine: List<String>)

    /** At most this many columns for names: a wider table isn't a sign-up sheet. */
    private const val MAX_NAME_COLUMNS = 6
    private const val MAX_FREE = 60

    /** Headings of columns that aren't for names. */
    private val NOT_NAMES = Regex("""^(?:יום|היום|תאריך|שעה|שעות|מקום|כתובת|טלפון|הערה|הערות|כמות|מחיר|day|date|time|place|phone|notes?|comments?|amount|qty)$|הערות|notes|comments""", RegexOption.IGNORE_CASE)
    /** Words in a heading that say it's for names: "מי מביא", "שם ההורה", "הורה מלווה 1". */
    private val WHO = setOf(
        "שם", "שמות", "מי", "הורה", "הורים", "מלווה", "מלווים", "תורן", "תורנית", "תורנים", "אחראי", "אחראית", "אחראים",
        "מתנדב", "מתנדבת", "מתנדבים", "נרשם", "נרשמת", "נרשמים", "מביא", "מביאה", "מביאים", "נהג", "נהגת", "מסיע", "מסיעה",
        "who", "name", "names", "parent", "parents", "volunteer", "volunteers", "driver",
    )
    /** Columns left out of what a row is: notes. */
    private val NOTES = Regex("""הער|notes?|comments?""", RegexOption.IGNORE_CASE)
    private val WEEKDAY = Regex("""^(?:יום\s*)?(?:[אבגדהוש]['׳]?|ראשון|שני|שלישי|רביעי|חמישי|שישי|שבת|sun|mon|tue|wed|thu|fri|sat)\w*\.?$""", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("""^[\d\s:.,/\-+%₪$]+$""")

    /** A heading that says it's for names ("מי מביא?", "שם ההורה"), with Hebrew's ה/ו before a word. */
    internal fun forNames(heading: String): Boolean =
        heading.lowercase().split(Regex("""[^\p{L}]+""")).filter { it.isNotEmpty() }.any { w -> w in WHO || (w.length > 2 && w.first() in "הו" && w.drop(1) in WHO) }

    fun find(grids: List<Documents.Grid>, today: LocalDate, names: List<String>): Found {
        val wanted = names.map { it.trim() }.filter { it.length >= 2 }.distinct()
        val free = mutableListOf<Slot>()
        val mine = mutableListOf<String>()
        for (g in grids) {
            // Its headings: the first row with two cells or more.
            val (headingRow, headings) = g.rows.entries.firstOrNull { it.value.values.count { c -> c.isNotBlank() } >= 2 }?.toPair() ?: continue
            val below = g.rows.filterKeys { it > headingRow }
            if (below.isEmpty()) continue
            val columns = g.rows.values.flatMap { it.keys }.toSortedSet()
            val headed = headings.filterValues { it.isNotBlank() }
            val who = headed.filterValues(::forNames)
            // Dates: the column with the most of them, if there are a few.
            val dateColumn = columns.maxByOrNull { c -> below.values.count { r -> r[c]?.let { date(it, today) } != null } }
                ?.takeIf { c -> below.values.count { r -> r[c]?.let { date(it, today) } != null } >= 3 }
            val nameColumns = when {
                who.isNotEmpty() -> who
                // A sheet of dates: any other heading, unless its cells are weekdays or numbers.
                dateColumn != null -> headed.filter { (c, h) ->
                    c != dateColumn && !NOT_NAMES.containsMatchIn(h.trim()) && below.values.mapNotNull { it[c] }.let { v ->
                        v.count { WEEKDAY.matches(it.trim()) || NUMBER.matches(it.trim()) } * 2 <= v.size
                    }
                }
                else -> emptyMap()
            }.filterKeys { it != dateColumn }
            if (nameColumns.isEmpty() || nameColumns.size > MAX_NAME_COLUMNS) continue
            // What a row is: its date; or, without dates, the first column that isn't for names, with the rest of what's in it.
            val keyColumn = dateColumn ?: columns.filter { it !in nameColumns }
                .maxByOrNull { c -> below.values.count { !it[c].isNullOrBlank() } * 100 - c } ?: continue
            for ((n, r) in below) {
                val key = r[keyColumn]?.takeIf { it.isNotBlank() } ?: continue
                val date = if (dateColumn != null) date(key, today) ?: continue else null
                val label = if (date != null) longDate(date)
                else (listOf(key) + r.filterKeys { it != keyColumn && it !in nameColumns && !NOTES.containsMatchIn(headings[it].orEmpty()) }.values)
                    .map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")
                if (r.values.any { cell -> wanted.any { Family.named(cell, it) } }) {
                    val who = nameColumns.keys.mapNotNull { r[it] }.firstOrNull { cell -> wanted.any { Family.named(cell, it) } }
                    mine += if (who != null) "${who.trim()} — $label" else label
                    continue
                }
                if (date != null && date < today) continue
                val others = nameColumns.keys.mapNotNull { r[it]?.takeIf { v -> v.isNotBlank() } }
                for ((c, heading) in nameColumns) {
                    if (r[c].isNullOrBlank() && !g.isMerged(n, c)) free += Slot(g.title, n, c, label, date, heading.trim(), others)
                }
            }
        }
        val ordered = if (free.all { it.date != null }) free.sortedWith(compareBy({ it.date }, { it.tab }, { it.row }, { it.column })) else free
        return Found(ordered.take(MAX_FREE), mine.distinct())
    }

    /** One per row: a row with two empty name cells is one place to sign up. */
    fun rows(found: Found): List<Slot> = found.free.distinctBy { it.tab to it.row }

    private val HE_DAYS = listOf("ב׳", "ג׳", "ד׳", "ה׳", "ו׳", "ש׳", "א׳")  // Monday…Sunday

    /** "10.11". */
    fun shortDate(d: LocalDate) = "${d.dayOfMonth}.${d.monthValue}"

    /** "יום ג׳ 10.11". */
    fun longDate(d: LocalDate) = "יום ${HE_DAYS[d.dayOfWeek.value - 1]} ${shortDate(d)}"

    private val ISO = Regex("""(?<!\d)(\d{4})-(\d{1,2})-(\d{1,2})(?!\d)""")
    private val DAY_MONTH = Regex("""(?<![\d.:/])(\d{1,2})[./](\d{1,2})(?:[./](\d{4}|\d{2}))?(?![\d:])""")

    /**
     * The date written in a cell ("10.11.2026", "10/11", "יום ג׳ 10.11",
     * "2026-11-10"), day first; without a year, the one that puts it nearest
     * (a sheet for November seen in October: this year's; one for January
     * seen in December: next year's).
     */
    internal fun date(cell: String, today: LocalDate): LocalDate? {
        ISO.find(cell)?.let { m ->
            return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        }
        val m = DAY_MONTH.find(cell) ?: return null
        val day = m.groupValues[1].toInt()
        val month = m.groupValues[2].toInt()
        if (month !in 1..12 || day !in 1..31) return null
        val year = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it }
        if (year != null) return runCatching { LocalDate.of(year, month, day) }.getOrNull()
        return listOf(today.year - 1, today.year, today.year + 1)
            .mapNotNull { y -> runCatching { LocalDate.of(y, month, day) }.getOrNull() }
            .minByOrNull { kotlin.math.abs(ChronoUnit.DAYS.between(today, it)) }
    }

    /** Where `slot` is, as the Sheets service names cells: "'נובמבר'!C9". */
    fun a1(slot: Slot): String = a1(slot.tab, slot.row, slot.column)

    fun a1(tab: String, row: Int, column: Int): String = "'" + tab.replace("'", "''") + "'!" + letters(column) + row

    /**
     * Where the app signed the user up (ChatTask.signUp, SignUpSheet): the
     * sheet, the cell and the text, to find it again. Taken out of the sheet
     * by hand, the event goes (Links.refreshSignUps); deleting the event, or
     * changing the turn, clears the cell (ReminderSheet). (24.10.2026)
     */
    data class Registration(val sheetId: String, val tab: String, val row: Int, val column: Int, val text: String) {
        val range: String get() = a1(tab, row, column)

        fun encode(): String = listOf(sheetId, tab, row, column, text).joinToString(SEP)

        companion object {
            private const val SEP = "\u0001"

            fun decode(s: String?): Registration? = s?.split(SEP)?.takeIf { it.size == 5 }?.let { p ->
                runCatching { Registration(p[0], p[1], p[2].toInt(), p[3].toInt(), p[4]) }.getOrNull()
            }
        }
    }

    /** Whether `r`'s text is still in the sheet as read now: in its cell, or
     *  elsewhere on its tab (rows moved; a common name anywhere passes too).
     *  Null: the tab isn't there any more. */
    fun stillThere(grids: List<Documents.Grid>, r: Registration): Boolean? {
        val g = grids.firstOrNull { it.title == r.tab } ?: return null
        val text = r.text.trim()
        if (g.rows[r.row]?.get(r.column)?.trim() == text) return true
        return g.rows.values.any { row -> row.values.any { it.trim() == text } }
    }

    /** 0 → "A", 26 → "AA". */
    internal fun letters(column: Int): String {
        var n = column + 1
        val sb = StringBuilder()
        while (n > 0) {
            val r = (n - 1) % 26
            sb.insert(0, 'A' + r)
            n = (n - 1) / 26
        }
        return sb.toString()
    }

    /**
     * What to write: what the user is called in the sheet's way. A group
     * linked to one family member (a child's class): the child, with the
     * user's family name ("נועה פינחסי"), as the sheets of turns were seen
     * written; otherwise the user's name. It can be changed before it's written.
     */
    fun nameToWrite(owner: String, family: List<FamilyMember>): String {
        val last = owner.trim().split(Regex("\\s+")).drop(1).joinToString(" ")
        val child = family.singleOrNull()
        return when {
            child != null -> if (last.isEmpty() || child.name.contains(last)) child.name.trim() else child.name.trim() + " " + last
            else -> owner.trim()
        }
    }
}

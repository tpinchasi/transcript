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

    /** A tab as a sign-up sheet: its columns for names, and the rows below
     *  its headings with what each one is. Null: it isn't one. */
    private class Layout(val nameColumns: Map<Int, String>, val rows: List<Row>)

    /** A row to sign up in: its number, its cells, and what it is: its date, or its words. */
    private class Row(val n: Int, val cells: Map<Int, String>, val label: String, val date: LocalDate?)

    private fun layout(g: Documents.Grid, today: LocalDate): Layout? = headed(g, today) ?: shaped(g)

    /** Words a list's heading for its things may be, not a first row of them ("פריט | ילד"). */
    private val THINGS = Regex("""^(?:ה?פריט(?:ים)?|ה?מוצר(?:ים)?|מה|מה מביאים|מה להביא|רשימה|items?|what)\s*[:?]?$""", RegexOption.IGNORE_CASE)

    /** A name, as written in a list: a few words, no digits. */
    private fun nameLike(cell: String) = cell.trim().let { c -> c.length in 2..30 && c.split(Regex("""\s+""")).size <= 4 && c.none { it.isDigit() } }

    /**
     * A list with no heading for its names — and no dates: told by its shape
     * (29.10.2026: a picnic's "פיתות חצי | עילם רויזמן" in its first row, no
     * headings, and nothing found, so it was never offered). One column of
     * things filled in almost every row, and beside it columns filled in some
     * rows and empty in others, their filled cells like names. Its first row
     * is a heading only if its thing reads as one ("פריט", "מה מביאים").
     */
    private fun shaped(g: Documents.Grid): Layout? {
        val all = g.rows.filterValues { r -> r.values.any { it.isNotBlank() } }
        if (all.size < 4) return null
        val columns = all.values.flatMap { it.keys }.toSortedSet()
        if (columns.size < 2) return null
        fun filled(rows: Map<Int, Map<Int, String>>, c: Int) = rows.values.count { !it[c].isNullOrBlank() }
        val key = columns.maxByOrNull { c -> filled(all, c) * 100 - c } ?: return null
        val first = all.entries.first()
        val heading = first.value[key]?.let { THINGS.matches(it.trim()) } == true
        val rows = if (heading) all.filterKeys { it != first.key } else all
        if (rows.size < 4 || filled(rows, key) * 10 < rows.size * 9) return null
        val names = columns.filter { c ->
            if (c == key) return@filter false
            val cells = rows.values.mapNotNull { it[c]?.takeIf { v -> v.isNotBlank() } }
            val empty = rows.values.count { !it[key].isNullOrBlank() && it[c].isNullOrBlank() }
            cells.isNotEmpty() && empty > 0 && cells.count(::nameLike) * 10 >= cells.size * 8
        }.associateWith { c -> if (heading) first.value[c].orEmpty() else "" }
        if (names.isEmpty() || names.size > MAX_NAME_COLUMNS) return null
        return Layout(names, rows.mapNotNull { (n, r) ->
            val thing = r[key]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Row(n, r, (listOf(thing) + r.filterKeys { it != key && it !in names }.values).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · "), null)
        })
    }

    /** A tab whose headings say where names go, or a sheet of dates. */
    private fun headed(g: Documents.Grid, today: LocalDate): Layout? {
        // Its headings: the first row with two cells or more.
        val (headingRow, headings) = g.rows.entries.firstOrNull { it.value.values.count { c -> c.isNotBlank() } >= 2 }?.toPair() ?: return null
        val below = g.rows.filterKeys { it > headingRow }
        if (below.isEmpty()) return null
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
        if (nameColumns.isEmpty() || nameColumns.size > MAX_NAME_COLUMNS) return null
        // What a row is: its date; or, without dates, the first column that isn't for names, with the rest of what's in it.
        val keyColumn = dateColumn ?: columns.filter { it !in nameColumns }
            .maxByOrNull { c -> below.values.count { !it[c].isNullOrBlank() } * 100 - c } ?: return null
        val rows = below.mapNotNull { (n, r) ->
            val key = r[keyColumn]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val date = if (dateColumn != null) date(key, today) ?: return@mapNotNull null else null
            val label = if (date != null) longDate(date)
            else (listOf(key) + r.filterKeys { it != keyColumn && it !in nameColumns && !NOTES.containsMatchIn(headings[it].orEmpty()) }.values)
                .map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")
            Row(n, r, label, date)
        }
        return Layout(nameColumns, rows)
    }

    /** The family's rows and the free cells in `grids`: `names` are the family's (Links.names), `last` the user's last name. */
    fun find(grids: List<Documents.Grid>, today: LocalDate, names: List<String>, last: String = ""): Found {
        val wanted = names.map { it.trim() }.filter { it.length >= 2 }.distinct()
        val free = mutableListOf<Slot>()
        val mine = mutableListOf<String>()
        for (g in grids) {
            val l = layout(g, today) ?: continue
            for (row in l.rows) {
                val r = row.cells
                if (r.values.any { cell -> ours(cell, wanted, last) }) {
                    val who = l.nameColumns.keys.mapNotNull { r[it] }.firstOrNull { ours(it, wanted, last) }
                    mine += if (who != null) "${who.trim()} — ${row.label}" else row.label
                    continue
                }
                if (row.date != null && row.date < today) continue
                val others = l.nameColumns.keys.mapNotNull { r[it]?.takeIf { v -> v.isNotBlank() } }
                for ((c, heading) in l.nameColumns) {
                    if (r[c].isNullOrBlank() && !g.isMerged(row.n, c)) free += Slot(g.title, row.n, c, row.label, row.date, heading.trim(), others)
                }
            }
        }
        val ordered = if (free.all { it.date != null }) free.sortedWith(compareBy({ it.date }, { it.tab }, { it.row }, { it.column })) else free
        return Found(ordered.take(MAX_FREE), mine.distinct())
    }

    private val SPLIT = Regex("""[\s,.()\-–/:;"״]+""")
    private const val PREFIXES = "והלבמשכ"

    private fun words(s: String) = s.replace(Regex("""[׳’`]"""), "'").lowercase().split(SPLIT).filter { it.isNotEmpty() }

    /** `w` is `name`, or it with a prefix letter or two ("ונועה", "לנועה"). */
    private fun isWord(w: String, name: String) =
        w == name || (w.length > name.length && w.length - name.length <= 2 && w.endsWith(name) && w.dropLast(name.length).all { it in PREFIXES })

    /**
     * Whether a cell is the family's: one of `names` (the family's names and
     * nicknames, the user's own; Links.names) as the whole cell ("נועה"), or
     * with the user's last name ("נועה פינחסי"), an initial ("נועה פ."), or
     * "של" ("אבא של נועה"). Not a first name in other company ("נועה כהן":
     * another child), which until 0.9.21 made the sheet "signed up in" for
     * anyone with a namesake in it, and hid the offer.
     */
    fun ours(cell: String, names: List<String>, last: String = ""): Boolean {
        val ws = words(cell)
        if (ws.isEmpty()) return false
        val lastWords = words(last)
        for (n in names) {
            val nw = words(n)
            if (nw.isEmpty() || nw.size > ws.size) continue
            val at = (0..ws.size - nw.size).firstOrNull { i -> nw.indices.all { j -> isWord(ws[i + j], nw[j]) } } ?: continue
            val rest = ws.subList(0, at) + ws.subList(at + nw.size, ws.size)
            if (rest.isEmpty() || "של" in rest || rest.all { it.length == 1 } || rest.any { w -> lastWords.any { isWord(w, it) } }) return true
        }
        return false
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
     * sheet, the cell and the text, to find it again. The turn is one thing,
     * here and in the sheet (asked for, 24.10.2026): the event's date changed
     * or the event deleted here, the sheet follows (ReminderSheet); the name
     * moved to another row or taken out there by hand, the event follows
     * (Links.refreshSignUps, `trace`).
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

    /** A registration in the sheet as read now (`trace`). */
    sealed interface Trace {
        /** In its cell. */
        object Kept : Trace

        /** Its text is in another row, moved by hand: where it is now. */
        class Moved(val slot: Slot) : Trace

        /** Not on its tab any more. */
        object Gone : Trace
    }

    /** `r` in the sheet as read now: in its cell; moved to another row to
     *  sign up in, by hand (the event follows it); or gone. Its text in a
     *  row that isn't one to sign up in counts as kept (a common name, a
     *  note). Null: the tab isn't there any more, so there's no telling. */
    fun trace(grids: List<Documents.Grid>, r: Registration, today: LocalDate): Trace? {
        val g = grids.firstOrNull { it.title == r.tab } ?: return null
        val text = r.text.trim()
        if (g.rows[r.row]?.get(r.column)?.trim() == text) return Trace.Kept
        val l = layout(g, today)
        val hit = l?.rows?.firstNotNullOfOrNull { row -> row.cells.entries.firstOrNull { it.value.trim() == text }?.let { row to it.key } }
        if (l != null && hit != null) {
            val (row, c) = hit
            val others = l.nameColumns.keys.filter { it != c }.mapNotNull { row.cells[it]?.takeIf { v -> v.isNotBlank() } }
            return Trace.Moved(Slot(g.title, row.n, c, row.label, row.date, l.nameColumns[c]?.trim().orEmpty(), others))
        }
        return if (g.rows.values.any { row -> row.values.any { it.trim() == text } }) Trace.Kept else Trace.Gone
    }

    /** When a day's turn is reminded of: the evening before, at 20:00. */
    private fun eve(day: java.time.ZonedDateTime): Long = day.minusDays(1).withHour(20).toInstant().toEpochMilli()

    /** The event of a turn taken in `slot` (one on a date), or the task of
     *  any other row, with `r` on it; `title` is the sheet's. */
    fun made(title: String, r: Registration, slot: Slot, now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): ChatTask {
        val day = slot.date?.atStartOfDay(zone)
        return if (day != null) ChatTask(
            "", "$title — ${r.text}", now, now, id = now * 100, source = Reminders.MANUAL,
            at = day.toInstant().toEpochMilli(), timed = false, due = eve(day), signUp = r.encode(),
        ) else ChatTask("", "$title: ${slot.label}", now, now, id = now * 100, source = Reminders.MANUAL, signUp = r.encode())
    }

    /** `task`, a turn's event or task, once the turn is `slot`'s instead, with
     *  `r`'s text there: the same one (its id, its heads-up), on the new date
     *  or with the new row's words. Moved here ("שינוי מועד האירוע") or in the
     *  sheet by hand. */
    fun moved(task: ChatTask, r: Registration, slot: Slot, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): ChatTask {
        val here = r.copy(tab = slot.tab, row = slot.row, column = slot.column).encode()
        val day = slot.date?.atStartOfDay(zone)
        val title = task.what.substringBeforeLast(if (task.event) " — " else ": ")
        return when {
            day != null -> task.copy(
                at = day.toInstant().toEpochMilli(), timed = false, due = eve(day), signUp = here,
                what = if (task.event) task.what else "$title — ${r.text}",
            )
            task.event -> task.copy(at = null, timed = false, due = null, lead = null, quiet = false, signUp = here, what = "$title: ${slot.label}")
            else -> task.copy(what = "$title: ${slot.label}", signUp = here)
        }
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

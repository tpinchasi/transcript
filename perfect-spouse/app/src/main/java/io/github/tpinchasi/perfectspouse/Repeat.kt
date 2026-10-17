package io.github.tpinchasi.perfectspouse

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * How a reminder repeats (ChatTask.repeat): every day, every week (on given
 * days, or on its own day), every month (on its day of the month), every
 * year. A repeating reminder isn't done when ticked off: it moves on to its
 * next time (Chats.setTask), as in the phone's own reminders; one never
 * ticked off stays where it is. Set by voice ("כל יום ראשון בשמונה…"), in
 * the reminder's sheet, or from messages once the user approves
 * (ChatTask.repeatSuggested). Asked for, 16.10.2026.
 */
data class Repeat(val every: Every, val days: Set<DayOfWeek> = emptySet()) {
    enum class Every { DAY, WEEK, MONTH, YEAR }

    /** As saved: "day", "week", "week:7,3" (ISO days: 7 is Sunday), "month", "year". */
    fun encode(): String = when (every) {
        Every.DAY -> "day"
        Every.WEEK -> if (days.isEmpty()) "week" else "week:" + days.sortedWith(SUNDAY_FIRST).joinToString(",") { it.value.toString() }
        Every.MONTH -> "month"
        Every.YEAR -> "year"
    }

    /** "כל יום", "כל שבוע", "כל יום ראשון", "כל שבוע, בימים א׳ ו-ד׳", "כל חודש", "כל שנה". */
    val text: String
        get() = when (every) {
            Every.DAY -> "כל יום"
            Every.WEEK -> when (days.size) {
                0 -> "כל שבוע"
                1 -> days.first().let { if (it == DayOfWeek.SATURDAY) "כל שבת" else "כל יום " + FULL.getValue(it) }
                else -> days.sortedWith(SUNDAY_FIRST).map { SHORT.getValue(it) }.let { "כל שבוע, בימים " + it.dropLast(1).joinToString(", ") + " ו-" + it.last() }
            }
            Every.MONTH -> "כל חודש"
            Every.YEAR -> "כל שנה"
        }

    private fun matches(t: ZonedDateTime) = every != Every.WEEK || days.isEmpty() || t.dayOfWeek in days

    /** The first time later than `after` (epoch ms), counting from `from`
     *  (the reminder's time, whose time of day it keeps). */
    fun next(from: Long, after: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val start = Instant.ofEpochMilli(from).atZone(zone)
        var k = 1L
        while (true) {
            val t = when (every) {
                Every.DAY -> start.plusDays(k)
                Every.WEEK -> if (days.isEmpty()) start.plusWeeks(k) else start.plusDays(k)
                Every.MONTH -> start.plusMonths(k)
                Every.YEAR -> start.plusYears(k)
            }
            val ms = t.toInstant().toEpochMilli()
            if (ms > after && matches(t)) return ms
            k++
        }
    }

    /** Its first time: `from` if that's still ahead and on one of its days,
     *  else the next one after `now`. */
    fun first(from: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        if (from > now && matches(Instant.ofEpochMilli(from).atZone(zone))) from else next(from, maxOf(from, now), zone)

    companion object {
        private val SUNDAY_FIRST = compareBy<DayOfWeek> { it.value % 7 }
        private val FULL = mapOf(
            DayOfWeek.SUNDAY to "ראשון", DayOfWeek.MONDAY to "שני", DayOfWeek.TUESDAY to "שלישי", DayOfWeek.WEDNESDAY to "רביעי",
            DayOfWeek.THURSDAY to "חמישי", DayOfWeek.FRIDAY to "שישי", DayOfWeek.SATURDAY to "שבת",
        )
        private val SHORT = mapOf(
            DayOfWeek.SUNDAY to "א׳", DayOfWeek.MONDAY to "ב׳", DayOfWeek.TUESDAY to "ג׳", DayOfWeek.WEDNESDAY to "ד׳",
            DayOfWeek.THURSDAY to "ה׳", DayOfWeek.FRIDAY to "ו׳", DayOfWeek.SATURDAY to "שבת",
        )
        private val LETTER = mapOf('א' to DayOfWeek.SUNDAY, 'ב' to DayOfWeek.MONDAY, 'ג' to DayOfWeek.TUESDAY, 'ד' to DayOfWeek.WEDNESDAY, 'ה' to DayOfWeek.THURSDAY, 'ו' to DayOfWeek.FRIDAY)
        private val EN_DAYS = DayOfWeek.entries.associateBy { it.name.lowercase() }

        fun decode(s: String?): Repeat? = when {
            s.isNullOrBlank() -> null
            s == "day" -> Repeat(Every.DAY)
            s == "month" -> Repeat(Every.MONTH)
            s == "year" -> Repeat(Every.YEAR)
            s.startsWith("week") -> Repeat(
                Every.WEEK,
                s.substringAfter(":", "").split(',').mapNotNull { it.trim().toIntOrNull()?.takeIf { n -> n in 1..7 }?.let(DayOfWeek::of) }.toSet(),
            )
            else -> null
        }

        private const val B = """(?<!\p{L})[וב]{0,2}"""
        private const val DAY_NAME = """(?:יום\s+)?(?:ראשון|שני|שלישי|רביעי|חמישי|שישי|[אבגדהו]['׳])|שבת"""
        private val WEEKDAYS = Regex(B + """כל\s+((?:$DAY_NAME)(?:\s*(?:,|ו-?|\s)\s*(?:$DAY_NAME))*)""")
        private val ONE_DAY = Regex(DAY_NAME)
        private val DAILY = Regex(B + """כל\s+(?:יום(?!\s+(?:ראשון|שני|שלישי|רביעי|חמישי|שישי|[אבגדהו]['׳]))|בוקר|ערב|לילה|צהריים)(?!\p{L})|פעם\s+ביום|(?i:\bdaily\b|\bevery\s+(?:day|morning|evening|night)\b)""")
        private val WEEKLY = Regex(B + """כל\s+שבוע(?!\p{L})|פעם\s+בשבוע|(?i:\bweekly\b|\bevery\s+week\b)""")
        private val MONTHLY = Regex(B + """כל\s+חודש(?!\p{L})|פעם\s+בחודש|לכל\s+חודש|(?i:\bmonthly\b|\bevery\s+month\b)""")
        private val YEARLY = Regex(B + """כל\s+שנה(?!\p{L})|פעם\s+בשנה|(?i:\byearly\b|\bannually\b|\bevery\s+year\b)""")
        private val EN_WEEKDAYS = Regex("""(?i)\bevery\s+((?:sunday|monday|tuesday|wednesday|thursday|friday|saturday)(?:\s*(?:,|and)\s*(?:sunday|monday|tuesday|wednesday|thursday|friday|saturday))*)""")

        private fun dayOf(name: String): DayOfWeek? {
            val n = name.removePrefix("יום").trim().removePrefix("ו").removePrefix("-")
            FULL.entries.firstOrNull { it.value == n }?.let { return it.key }
            if (n.length == 2 && n[1] in "'׳") return LETTER[n[0]]
            return null
        }

        /** What `text` says about repeating ("כל יום ראשון ורביעי", "כל בוקר",
         *  "פעם בחודש", "every Monday"); null if it doesn't. "כל היום" (all
         *  day) and "כל השבוע" (all week) aren't repeats. */
        fun parse(text: String): Repeat? {
            WEEKDAYS.find(text)?.let { m ->
                val days = ONE_DAY.findAll(m.groupValues[1]).mapNotNull { dayOf(it.value) }.toSet()
                if (days.isNotEmpty()) return Repeat(Every.WEEK, days)
            }
            EN_WEEKDAYS.find(text)?.let { m ->
                val days = Regex("""(?i)sunday|monday|tuesday|wednesday|thursday|friday|saturday""").findAll(m.groupValues[1]).mapNotNull { EN_DAYS[it.value.lowercase()] }.toSet()
                if (days.isNotEmpty()) return Repeat(Every.WEEK, days)
            }
            return when {
                DAILY.containsMatchIn(text) -> Repeat(Every.DAY)
                WEEKLY.containsMatchIn(text) -> Repeat(Every.WEEK)
                MONTHLY.containsMatchIn(text) -> Repeat(Every.MONTH)
                YEARLY.containsMatchIn(text) -> Repeat(Every.YEAR)
                else -> null
            }
        }

        /** A time for a repeating reminder said without one: today at the usual hour. */
        fun defaultFrom(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
            Instant.ofEpochMilli(now).atZone(zone).with(LocalTime.of(Chats.DEFAULT_HOUR, 0)).toInstant().toEpochMilli()
    }
}

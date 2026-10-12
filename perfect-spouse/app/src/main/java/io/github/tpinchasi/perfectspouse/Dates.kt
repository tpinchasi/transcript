package io.github.tpinchasi.perfectspouse

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Dates and times in Hebrew, whatever the phone's language: "היום",
 *  "מחר ב-18:00", "ביום חמישי", "15.10". 24-hour times. */
object Dates {
    val HE: Locale = Locale.forLanguageTag("he-IL")
    private val TIME = DateTimeFormatter.ofPattern("H:mm", HE)
    private val SHORT = DateTimeFormatter.ofPattern("d.M", HE)
    private val SHORT_YEAR = DateTimeFormatter.ofPattern("d.M.yyyy", HE)

    /** First Strong Isolate … Pop: keeps a name or number from mixing up
     *  the order of the Hebrew around it ("נזכיר ל⁨050-1234567⁩"). */
    fun bidi(s: String): String = "⁨$s⁩"

    fun zoned(ms: Long, zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(zone)

    fun time(ms: Long): String = zoned(ms).format(TIME)

    /** "היום", "מחר", "אתמול", "ביום חמישי" (within the week), "15.10". */
    fun day(ms: Long, today: LocalDate = LocalDate.now()): String {
        val d = zoned(ms).toLocalDate()
        val diff = java.time.temporal.ChronoUnit.DAYS.between(today, d)
        return when {
            diff == 0L -> "היום"
            diff == 1L -> "מחר"
            diff == -1L -> "אתמול"
            diff in 2..6 || diff in -6..-2 -> "ביום " + d.dayOfWeek.getDisplayName(TextStyle.FULL, HE).removePrefix("יום ")
            d.year == today.year -> "ב-" + d.format(SHORT)
            else -> "ב-" + d.format(SHORT_YEAR)
        }
    }

    /** "היום ב-18:00", "ביום חמישי ב-9:00", "15.10 ב-9:00". */
    fun dayAndTime(ms: Long): String = day(ms).removePrefix("ב-") + " ב-" + time(ms)

    /** Like [day], as a heading: "היום", "יום חמישי", "15.10". */
    fun dayTitle(ms: Long): String = day(ms).let { if (it.startsWith("ביום ")) it.removePrefix("ב") else it.removePrefix("ב-") }

    /** How long ago, for feeds: "לפני 5 דק׳", "לפני 3 שעות", else the day. */
    fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
        val min = (now - ms) / 60_000
        return when {
            min < 1 -> "עכשיו"
            min < 2 -> "לפני דקה"
            min < 60 -> "לפני $min דק׳"
            min < 120 -> "לפני שעה"
            min < 180 -> "לפני שעתיים"
            min < 24 * 60 && zoned(ms).toLocalDate() == LocalDate.now() -> "לפני ${min / 60} שעות"
            else -> day(ms)
        }
    }

    /** "3 דק׳", "1:05 שע׳" — a call's length. */
    fun length(seconds: Double): String {
        val m = (seconds / 60).toInt()
        return when {
            m < 1 -> "פחות מדקה"
            m < 60 -> "$m דק׳"
            else -> "%d:%02d שע׳".format(m / 60, m % 60)
        }
    }

    /** Hebrew counts: one, two (the dual), other. */
    fun plural(n: Int, one: String, two: String, other: String): String = when (n) {
        1 -> one
        2 -> two
        else -> other.replace("{n}", n.toString())
    }
}

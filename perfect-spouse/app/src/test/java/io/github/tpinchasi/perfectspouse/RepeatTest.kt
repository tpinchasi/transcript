package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId

/** Repeating reminders (Repeat): what's said, and the next time. */
class RepeatTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun whatsSaid() {
        assertEquals(Repeat(Repeat.Every.WEEK, setOf(DayOfWeek.SUNDAY)), Repeat.parse("תזכיר לי כל יום ראשון בשמונה להוציא את הפח"))
        assertEquals(Repeat(Repeat.Every.WEEK, setOf(DayOfWeek.SUNDAY, DayOfWeek.WEDNESDAY)), Repeat.parse("כל יום ראשון ורביעי לקחת את נועה לחוג"))
        assertEquals(Repeat(Repeat.Every.WEEK, setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY)), Repeat.parse("בכל ג׳ וה׳ אימון"))
        assertEquals(Repeat(Repeat.Every.WEEK, setOf(DayOfWeek.SATURDAY)), Repeat.parse("כל שבת להתקשר לסבתא"))
        assertEquals(Repeat(Repeat.Every.DAY), Repeat.parse("תזכיר לי כל בוקר לקחת כדור"))
        assertEquals(Repeat(Repeat.Every.DAY), Repeat.parse("כל יום בתשע בערב"))
        assertEquals(Repeat(Repeat.Every.WEEK), Repeat.parse("פעם בשבוע להשקות את העציצים"))
        assertEquals(Repeat(Repeat.Every.MONTH), Repeat.parse("כל חודש לשלם שכר דירה"))
        assertEquals(Repeat(Repeat.Every.YEAR), Repeat.parse("כל שנה לחדש את הביטוח"))
        assertEquals(Repeat(Repeat.Every.WEEK, setOf(DayOfWeek.MONDAY)), Repeat.parse("every Monday"))
        // All day, all week: not repeats.
        assertNull(Repeat.parse("הייתי עסוק כל היום"))
        assertNull(Repeat.parse("כל השבוע אני בחופש"))
        assertNull(Repeat.parse("כל הכבוד, תזכיר לי מחר"))
    }

    @Test
    fun savedAndShown() {
        val r = Repeat(Repeat.Every.WEEK, setOf(DayOfWeek.WEDNESDAY, DayOfWeek.SUNDAY))
        assertEquals("week:7,3", r.encode())
        assertEquals(r, Repeat.decode(r.encode()))
        assertEquals("כל שבוע, בימים א׳ ו-ד׳", r.text)
        assertEquals("כל יום ראשון", Repeat(Repeat.Every.WEEK, setOf(DayOfWeek.SUNDAY)).text)
        assertEquals("כל חודש", Repeat.decode("month")!!.text)
        assertNull(Repeat.decode(null))
    }

    @Test
    fun theNextTime() {
        val sunday8 = at("2026-10-18T08:00")
        // Ticked off on time: next Sunday, same hour.
        assertEquals(at("2026-10-25T08:00"), Repeat(Repeat.Every.WEEK).next(sunday8, sunday8, zone))
        // Sundays and Wednesdays: Wednesday.
        assertEquals(at("2026-10-21T08:00"), Repeat(Repeat.Every.WEEK, setOf(DayOfWeek.SUNDAY, DayOfWeek.WEDNESDAY)).next(sunday8, sunday8, zone))
        // Ticked off days late: the next one after now, not one already gone.
        assertEquals(at("2026-10-22T08:00"), Repeat(Repeat.Every.DAY).next(sunday8, at("2026-10-21T12:00"), zone))
        // Month ends: 31.1 → 28.2.
        assertEquals(at("2027-02-28T09:00"), Repeat(Repeat.Every.MONTH).next(at("2027-01-31T09:00"), at("2027-01-31T09:00"), zone))
        // Across the clock change (25.10.2026): still 08:00.
        assertEquals(at("2026-10-26T08:00"), Repeat(Repeat.Every.DAY).next(at("2026-10-25T08:00"), at("2026-10-25T08:00"), zone))
    }

    @Test
    fun theFirstTime() {
        val now = at("2026-10-16T10:00")  // a Friday
        val sundays = Repeat(Repeat.Every.WEEK, setOf(DayOfWeek.SUNDAY))
        // "כל יום ראשון בשמונה", the model said Sunday: it.
        assertEquals(at("2026-10-18T08:00"), sundays.first(at("2026-10-18T08:00"), now, zone))
        // It said today, a Friday: the coming Sunday, at its hour.
        assertEquals(at("2026-10-18T08:00"), sundays.first(at("2026-10-16T08:00"), now, zone))
        // "כל בוקר בשמונה" said at 10:00: tomorrow.
        assertEquals(at("2026-10-17T08:00"), Repeat(Repeat.Every.DAY).first(at("2026-10-16T08:00"), now, zone))
    }
}

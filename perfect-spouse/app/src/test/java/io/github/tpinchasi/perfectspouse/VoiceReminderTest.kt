package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** A reminder said aloud, as the model reads it back (VoiceReminder). */
class VoiceReminderTest {
    private val zone = ZoneId.systemDefault()
    private val people = listOf("אמא", "חיים שלי", "הורי כיתה ג׳2")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun theThreeLines() {
        // Not today's date: a morning hour already past today is the evening's (aPastHourTodayIsTheEvening).
        val d = VoiceReminder.parse("מה: להתקשר לאמא\nמתי: 2027-03-16 08:00\nמי: אמא", people, "תזכיר לי ב-16 במרץ בשמונה להתקשר לאמא", zone)
        assertEquals("להתקשר לאמא", d.what)
        assertEquals(at("2027-03-16T08:00"), d.due)
        assertTrue(d.timed)
        assertEquals("אמא", d.person)
    }

    @Test
    fun aDayWithoutATimeIsAtNine() {
        val d = VoiceReminder.parse("**מה:** לקנות מתנה\n**מתי:** 2026-10-20\n**מי:** 0", people, "", zone)
        assertEquals(at("2026-10-20T09:00"), d.due)
        assertFalse(d.timed)
        assertNull(d.person)
    }

    @Test
    fun nothingUnderstoodKeepsTheWords() {
        val d = VoiceReminder.parse("לא הבנתי", people, "משהו שנאמר", zone)
        assertEquals("משהו שנאמר", d.what)
        assertNull(d.due)
        assertNull(d.person)
        assertNull(VoiceReminder.parse("מה: לשלם חשבון\nמתי: 0\nמי: אני", people, "", zone).due)
    }

    @Test
    fun whoAsTheModelWritesIt() {
        assertEquals("אמא", VoiceReminder.personFor("לאמא", people))
        assertEquals("חיים שלי", VoiceReminder.personFor("חיים שלי (אשתי)", people))
        assertEquals("הורי כיתה ג׳2", VoiceReminder.personFor("הורי כיתה ג׳2", people))
        assertNull(VoiceReminder.personFor("0", people))
        assertNull(VoiceReminder.personFor("אני", people))
        assertNull(VoiceReminder.personFor("דוד משה", people))
    }

    @Test
    fun inAWhileGetsItsTime() {
        val now = LocalDateTime.parse("2026-10-15T15:20").atZone(zone)
        assertTrue(VoiceReminder.annotate("תזכיר לי בעוד שעה להוציא את הכביסה", now).contains("בעוד שעה [2026-10-15 16:20]"))
        assertTrue(VoiceReminder.annotate("בעוד חצי שעה", now).contains("[2026-10-15 15:50]"))
        assertTrue(VoiceReminder.annotate("בעוד 20 דקות", now).contains("[2026-10-15 15:40]"))
        assertTrue(VoiceReminder.annotate("בעוד שעתיים", now).contains("[2026-10-15 17:20]"))
        assertTrue(VoiceReminder.annotate("בעוד 3 שעות", now).contains("[2026-10-15 18:20]"))
        assertTrue(VoiceReminder.annotate("מחר בבוקר", now).contains("2026-10-16"))
    }

    /** As the model sometimes answers: no headings, or all on one line (15.10.2026). */
    @Test
    fun withoutHeadings() {
        val a = VoiceReminder.parse("לשים את הבקבוקים בחוץ\n2026-10-15 20:00\n0", people, "", zone)
        assertEquals("לשים את הבקבוקים בחוץ", a.what)
        assertEquals(at("2026-10-15T20:00"), a.due)
        val b = VoiceReminder.parse("לומר לחיים שלי לאסוף את הילדים מהגן / 2026-10-20 16:00 / חיים שלי", people, "", zone)
        assertEquals("לומר לחיים שלי לאסוף את הילדים מהגן", b.what)
        assertEquals(at("2026-10-20T16:00"), b.due)
        assertEquals("חיים שלי", b.person)
        val c = VoiceReminder.parse("לשים את הבקבוקים בחוץ; 2026-10-15 20:00; 0", people, "", zone)
        assertEquals(at("2026-10-15T20:00"), c.due)
        assertEquals("לקנות לחם", VoiceReminder.parse("מה: לקנות לחם\nמתי: 2026-10-16 08:00 [מחר]\nמי: 0", people, "", zone).what)
    }

    @Test
    fun dayOfTheMonth() {
        val now = LocalDateTime.parse("2026-10-15T15:20").atZone(zone)
        assertTrue(VoiceReminder.annotate("בעשרים לחודש לחדש את הביטוח", now).contains("בעשרים לחודש [2026-10-20]"))
        assertTrue(VoiceReminder.annotate("ב-20 לחודש", now).contains("[2026-10-20]"))
        assertTrue(VoiceReminder.annotate("בחמישה עשר לחודש", now).contains("[2026-10-15]"))
        assertTrue(VoiceReminder.annotate("בעשרים וחמישה לחודש", now).contains("[2026-10-25]"))
        // Gone this month: next month's.
        assertTrue(VoiceReminder.annotate("בחמישה לחודש", now).contains("[2026-11-05]"))
        assertTrue(VoiceReminder.annotate("בשלושים ואחד לחודש", now).contains("[2026-10-31]"))
    }

    /** "היום בשמונה" said at 15:20, written 08:00 by the model: the evening's. */
    @Test
    fun aPastHourTodayIsTheEvening() {
        val now = LocalDateTime.parse("2026-10-15T15:20").atZone(zone)
        assertEquals(at("2026-10-15T20:00"), VoiceReminder.parse("מה: לתת לכלב אוכל\nמתי: 2026-10-15 08:00\nמי: 0", people, "", zone, now).due)
        // Still ahead, or not today: as written.
        assertEquals(at("2026-10-15T17:00"), VoiceReminder.parse("מה: x\nמתי: 2026-10-15 17:00\nמי: 0", people, "", zone, now).due)
        assertEquals(at("2026-10-16T08:00"), VoiceReminder.parse("מה: x\nמתי: 2026-10-16 08:00\nמי: 0", people, "", zone, now).due)
    }

    /** "כל יום ראשון בשמונה", said on a Friday, the model writing today's date: the coming Sunday, repeating. */
    @Test
    fun saidToRepeat() {
        val now = LocalDateTime.parse("2026-10-16T10:00").atZone(zone)
        val d = VoiceReminder.parse("מה: להוציא את הפח\nמתי: 2026-10-16 08:00\nמי: 0", people, "תזכיר לי כל יום ראשון בשמונה להוציא את הפח", zone, now)
        assertEquals(Repeat(Repeat.Every.WEEK, setOf(java.time.DayOfWeek.SUNDAY)), d.repeat)
        assertEquals(at("2026-10-18T08:00"), d.due)
        assertTrue(d.timed)
        assertNull(VoiceReminder.parse("מה: לקנות לחם\nמתי: 0\nמי: 0", people, "תזכיר לי לקנות לחם", zone, now).repeat)
    }

    @Test
    fun aShortRecordingsWindow() {
        // Its length and 5 seconds, at 50 per second.
        assertEquals(150 + 250, VoiceReminder.window(3 * 16000))
        assertEquals(114 + 250, VoiceReminder.window(36219))  // 2.26s: rounded up
        assertEquals(1450, VoiceReminder.window(24 * 16000))
        // 25 seconds and more: the whole 30.
        assertEquals(0, VoiceReminder.window(25 * 16000))
        assertEquals(0, VoiceReminder.window(60 * 16000))
    }

    @Test
    fun theModelsOwnNowIsNoTime() {
        val now = java.time.ZonedDateTime.of(2026, 10, 19, 17, 52, 0, 0, zone)
        // No time said: what it wrote, "now", is dropped (it showed as overdue).
        val d = VoiceReminder.parse("מה: להתקשר לרופא השיניים\nמתי: 2026-10-19 17:52\nמי: 0", people, "להתקשר לרופא השיניים לקבוע תור לנועה", zone, now)
        assertEquals(null, d.due)
        assertEquals(false, d.timed)
        // Said: kept.
        val soon = VoiceReminder.parse("מה: להוציא את העוגה\nמתי: 2026-10-19 17:53\nמי: 0", people, "בעוד דקה להוציא את העוגה", zone, now)
        assertEquals(now.plusMinutes(1).toInstant().toEpochMilli(), soon.due)
        // Later today: kept.
        val later = VoiceReminder.parse("מה: להתקשר לאמא\nמתי: 2026-10-19 20:00\nמי: אמא", people, "היום בשמונה להתקשר לאמא", zone, now)
        assertEquals(now.withHour(20).withMinute(0).toInstant().toEpochMilli(), later.due)
    }

    @Test
    fun theModelSaysTaskOrEvent() {
        val e = VoiceReminder.parse("סוג: אירוע\nמה: אסיפת הורים\nמתי: 2027-03-16 19:00\nמי: 0", people, "ביום שלישי בשבע אסיפת הורים", zone)
        assertEquals(true, e.event)
        assertEquals("אסיפת הורים", e.what)
        val t = VoiceReminder.parse("**סוג:** משימה\n**מה:** לקבוע תור לרופא\n**מתי:** 0\n**מי:** 0", people, "לקבוע תור לרופא", zone)
        assertEquals(false, t.event)
        // Without headings, the kind first.
        val bare = VoiceReminder.parse("אירוע\nיום הולדת לדנה\n2027-03-19\n0", people, "יום ההולדת של דנה בשישי", zone)
        assertEquals(true, bare.event)
        assertEquals("יום הולדת לדנה", bare.what)
        // Not said: null, and a repeating one is a task.
        assertEquals(null, VoiceReminder.parse("מה: לקנות לחם\nמתי: 0\nמי: 0", people, "לקנות לחם", zone).event)
        assertEquals(false, VoiceReminder.parse("סוג: אירוע\nמה: חוג\nמתי: 2027-03-16 17:00\nמי: 0", people, "כל יום שלישי בחמש חוג", zone).event)
    }

    @Test
    fun theListNamedIsTheOneAddedTo() {
        val renovation = FixedList(1, "שיפוץ")
        val shabbat = FixedList(2, "לפני שבת")
        val lists = listOf(renovation, shabbat)
        // 20.10.2026: "לרשימת השיפוץ" went to the shopping list.
        assertEquals(renovation, VoiceReminder.listNamed("תוסיף לרשימת השיפוץ להזמין חשמלאי", lists))
        assertEquals(renovation, VoiceReminder.listNamed("תוסיף לרשימה של שיפוצים לקנות דבק", lists))
        assertEquals(shabbat, VoiceReminder.listNamed("לרשימת לפני שבת פרחים וחלה", lists))
        assertTrue(VoiceReminder.forList("ברשימת השיפוץ לבחור צבע", lists))
        // The shopping list's, and none at all.
        assertEquals(null, VoiceReminder.listNamed("תוסיף לרשימה חלב ולחם", lists))
        assertEquals(null, VoiceReminder.listNamed("תוסיף לרשימת הקניות חלב", lists))
        assertTrue(VoiceReminder.forList("תוסיף לרשימה חלב ולחם", lists))
        assertFalse(VoiceReminder.forList("להתקשר לקבלן של השיפוץ מחר", lists))
        assertEquals(null, VoiceReminder.listNamed("תוסיף לרשימת השיפוץ להזמין חשמלאי", emptyList()))
    }
}

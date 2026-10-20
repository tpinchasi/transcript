package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsTest {
    private val s = Settings(autoContacts = mapOf("דנה כהן" to 0L, "050-123-4567" to 0L))

    @Test
    fun sameNameInCallsAndWhatsApp() {
        assertEquals("דנה כהן", s.contactFor("דנה כהן"))
        assertNull(s.contactFor("דנה"))
    }

    @Test
    fun numbersMatchHoweverWritten() {
        assertEquals("050-123-4567", s.contactFor("+972 50-123-4567"))
        assertEquals("050-123-4567", s.contactFor("0501234567"))
        assertNull(s.contactFor("+972 50-123-9999"))
    }
}

class PickedContactTest {
    private val s = Settings().withContact("אשתי", true, phone = "+972 52-555-1234")

    @Test
    fun aCallFromTheirNumberIsTheirs() {
        assertEquals("אשתי", s.contactFor("052-555-1234"))
        assertEquals("אשתי", s.contactFor("אשתי"))
        assertNull(s.contactFor("052-555-9999"))
        assertEquals(emptyMap<String, String>(), s.withContact("אשתי", false).phones)
    }
}

class NotesTest {
    @Test
    fun sameDetailInOtherWords() {
        assert(Chats.sameNote("היא אוהבת שוקולד מריר", "אוהבת שוקולד מריר"))
        assert(Chats.sameNote("אחות אשתי, שירה, אוהבת שוקולד מריר.", "שירה אוהבת שוקולד מריר"))
        assert(!Chats.sameNote("אשתי עייפה מהלחץ של הבוסית מיכל", "אשתי עובדת עם מיכל, הבוסית שלה"))
        assert(!Chats.sameNote("אוהבת אוכל איטלקי", "אוהבת שוקולד מריר"))
    }
}

class DatesTest {
    private val zone = java.time.ZoneId.systemDefault()
    private fun ms(d: java.time.LocalDateTime) = d.atZone(zone).toInstant().toEpochMilli()

    @Test
    fun hebrewDays() {
        val today = java.time.LocalDate.now()
        assertEquals("היום", Dates.day(ms(today.atTime(9, 0)), today))
        assertEquals("מחר", Dates.day(ms(today.plusDays(1).atTime(9, 0)), today))
        assertEquals("אתמול", Dates.day(ms(today.minusDays(1).atTime(9, 0)), today))
        val far = today.plusDays(20)
        assertEquals("${far.dayOfMonth}.${far.monthValue} ב-9:00".let { if (far.year != today.year) "${far.dayOfMonth}.${far.monthValue}.${far.year} ב-9:00" else it },
            Dates.dayAndTime(ms(far.atTime(9, 0))))
        val now = 1_800_000_000_000L
        assertEquals("לפני דקה", Dates.ago(now - 90_000L, now))
        assertEquals("לפני שעתיים", Dates.ago(now - 150 * 60_000L, now))
    }
}

class SmsTest {
    private val clinic = "שלום תומר, נקבע לך תור לד\"ר אורית כהן, רופאת עור, ביום שלישי 20/10/2026 בשעה 10:30 בסניף רמת אביב. לאישור השב 1, לביטול 0."

    @Test
    fun servicesAreSendersNotInTheContacts() {
        val contact = "content://com.android.contacts/contacts/lookup/0r1-650C200E1A0E20/1"
        // As Google Messages tells them (seen on the emulator).
        assert(!Sms.isService("דנה כהן", contact, known = true))
        assert(Sms.isService("Maccabi", null, known = true))
        assert(Sms.isService("מכבי", null, known = true))  // a Hebrew sender name isn't a contact
        assert(Sms.isService("0569990000", null, known = true))
        // As other apps may: "tel:" links.
        assert(!Sms.isService("דנה כהן", "tel:+972547778888", known = true))
        assert(Sms.isService("Maccabi", "tel:Maccabi", known = true))
        assert(Sms.isService("054-777-8888", "tel:+972547778888", known = true))
    }

    @Test
    fun guessedFromTheNameWhenTheAppDoesntSay() {
        assert(Sms.looksLikeService("Maccabi"))
        assert(Sms.looksLikeService("3555"))
        assert(Sms.looksLikeService("+972 52-555-1234"))
        assert(!Sms.looksLikeService("דנה כהן"))
        assert(!Sms.looksLikeService("Dana Cohen"))
    }

    @Test
    fun onlyAppointmentsAndDeadlines() {
        assert(Sms.worthReading(clinic))
        assert(Sms.worthReading("תזכורת: מחר בשעה 08:15 בדיקת דם במרפאה"))
        assert(Sms.worthReading("Reminder: your appointment is on 21/10 at 9:40"))
        assert(Sms.worthReading("חשבון הארנונה לתשלום עד 31.10"))
        assert(!Sms.worthReading("קוד האימות שלך הוא 482913. הקוד תקף ל-10 דקות"))
        assert(!Sms.worthReading("Your verification code is 1234"))
        assert(!Sms.worthReading("מבצע! 50% הנחה על כל המוצרים"))
        assert(!Sms.worthReading("נקבע לך תור"))  // no when
    }

    /** A delivery due today was left out (15.10.2026). */
    @Test
    fun deliveries() {
        assert(Sms.worthReading("שלום, המשלוח שלך מ-KSP יגיע היום בין השעות 14:00-18:00. למעקב: https://track.example.co.il/a1"))
        assert(Sms.worthReading("השליח בדרך אליך, צפי הגעה מחר בבוקר"))
        assert(Sms.worthReading("Your package is out for delivery today"))
        // The one that was left out (orian, 16.10.2026).
        assert(Sms.worthReading("לקוח יקר, הזמנתך שמספרה 557408471-0 מחברת iHerb צפויה להגיע אליך היום. אין צורך להמתין בכתובת לשליח.לאישור השארת החבילה ליד הדלת יש להיכנס לקישור הבא: https://disttracking.orian.com/99811dad"))
        // Waiting to be picked up: no date needed.
        assert(Sms.worthReading("דואר ישראל: דבר דואר RR123456789IL ממתין לך לאיסוף בסניף רעננה"))
        assert(Sms.worthReading("החבילה שלך ממתינה בלוקר ברחוב הרצל 5. קוד לפתיחה: 4821"))
        // An ad for free delivery, and an order with no delivery yet.
        assert(!Sms.worthReading("משלוח חינם עד הבית רק היום! 20% הנחה על הכול. להסרה השב הסר"))
        assert(!Sms.worthReading("תודה, ההזמנה שלך התקבלה"))
    }

    /** As received on 13–14.10.2026: a store's sale (summarized, with "reply הסר" as a reminder), and a clinic's. */
    @Test
    fun adsAreNotRead() {
        val sale = "ישנים טוב. חוסכים כפול עם אולימפיה\nהכפלנו את ההנחה בחיוב ל-10% (במקום 5% ) על מגוון מזרנים ומיטות כולל כפל מבצעים! \n" +
            "בסניפים באתר\n 13-20.10 בלבד >>\nhttps://w.ems.to/pAqN8b9\n\nהוט מועדון צרכנות\n\nלהסרה, יש להשיב את המילה הסר ל- 0508085610"
        assert(Sms.isAd(sale) && !Sms.worthReading(sale))
        assert(Sms.isAd("פרסומת: רק השבוע, כל הקולקציה החדשה בחנות"))
        val visit = "שלום תומר, נקבע לך תור לאוסטרובסקי ולדימיר ב- 25/10/2026, יום א', בשעה 11:50, במרפאת מרפאת הורוביץ. " +
            "אם אין באפשרותך להגיע, ביטול או שינוי התור מראש יסייע למטופלים אחרים לקבל טיפול רפואי בזמן: https://digitalflow.clalit.co.il/c/f/?i=E24EB61329680145BF1AA560.\nרק בריאות, כללית"
        val cancelled = "שלום תומר, בוטל התור לאוסטרובסקי ולדימיר ב- 25/10/2026, יום א', בשעה 11:50.\nרק בריאות, כללית.\nלהסרה: https://bit.ly/3h4uwFM"
        assert(!Sms.isAd(visit) && Sms.worthReading(visit))
        assert(!Sms.isAd(cancelled) && Sms.worthReading(cancelled))
    }

    @Test
    fun numericDatesGetTheirDate() {
        val day = java.time.LocalDate.parse("2026-10-12")
        assertEquals("ביום שלישי 20/10/2026 [2026-10-20] בשעה 10:30", Chats.annotateDates("ביום שלישי 20/10/2026 בשעה 10:30", day))
        assertEquals("עד 31.10 [2026-10-31].", Chats.annotateDates("עד 31.10.", day))
        assertEquals("ב-5/1 [2027-01-05]", Chats.annotateDates("ב-5/1", day))  // January: next year's
        assertEquals("1.5 ק\"ג קמח, בשעה 09.10", Chats.annotateDates("1.5 ק\"ג קמח, בשעה 09.10", day))
        assertEquals("ב-20.10.26 [2026-10-20]", Chats.annotateDates("ב-20.10.26", day))
    }
}

class ServiceTasksTest {
    @Test
    fun theAppointmentIsntATaskToo() {
        val at = 1_800_000_000_000L
        val out = Chats.forService(listOf(
            ParsedTask("", "תור לרופא משפחה", at, event = true),
            ParsedTask("אני", "לרופא משפחה", at),
            ParsedTask("Me", "attend appointment", at),
            ParsedTask("אני", "להגיע 10 דקות לפני הבדיקה", at),
        ))
        assertEquals(listOf("תור לרופא משפחה", "להגיע 10 דקות לפני הבדיקה"), out.map { it.what })
        assertNull(out[1].due)
    }

    @Test
    fun aServicesRequestsAreNotTimedToTheAppointment() {
        val at = 1_800_000_000_000L
        val tasks = listOf(
            ParsedTask("", "תור לד\"ר כהן", at, timed = true, event = true),
            ParsedTask("אני", "לאשר הגעה", at, timed = true),
            ParsedTask("אני", "לשלם ארנונה", at + 1),
        )
        val out = Chats.forService(tasks)
        assertEquals(at, out[0].due)
        assertNull(out[1].due)
        assertEquals(at + 1, out[2].due)
    }
}

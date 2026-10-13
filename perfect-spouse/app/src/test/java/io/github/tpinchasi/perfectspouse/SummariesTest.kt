package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A summary that says nothing gets no notification (TranscribeService.notifySummary). */
class SummariesTest {
    @Test
    fun saysNothing() {
        for (s in listOf(
            "אין",
            "\"אין\".",
            "**בקצרה:** אין\n**עיקרי הדברים:**\n- אין",
            // As it came on the phone, for a chat with only a picture.
            "**בקצרה:** לא התקבלו הודעות טקסט או קוליות משמעותיות מהאשתי בתקופה שצוינה.",
            "**בקצרה:** לא נאמר דבר חשוב.\n**עיקרי הדברים:** אין",
            "אין הודעות חדשות. אין מה לסכם.",
            "**In short:** No meaningful messages were received.",
            "",
        )) assertTrue(s, Summaries.saysNothing(s))
    }

    @Test
    fun saysSomething() {
        for (s in listOf(
            "**בקצרה:** דנה ביקשה לקנות חלב בדרך.",
            "**בקצרה:** לא התקבלו הודעות משמעותיות. דנה שלחה תמונה של הצעיף שראתה.",
            "**בקצרה:** לא היו בעיות בפגישה עם הבנק.",
            "**בקצרה:** לא ברור מה דנה רצתה לגבי שישי.",
            "**בקצרה:** אין חלב בבית, ודנה מבקשת לקנות.",
            "**בקצרה:** קצר.\n**עיקרי הדברים:**\n- נפגשים בשישי בשמונה",
        )) assertFalse(s, Summaries.saysNothing(s))
    }
}

/** An invitation in a picture: its date, written with the month's name, and
 *  what to do for the party, reminded with it. */
class InvitationTest {
    private val sunday = java.time.LocalDate.parse("2026-10-12")
    private val utc = java.time.ZoneOffset.UTC

    @Test
    fun monthNamesGetTheirDate() {
        assertTrue(Chats.annotateDates("יום שישי, 24 באוקטובר 10:00", sunday).contains("24 באוקטובר [2026-10-24]"))
        assertTrue(Chats.annotateDates("עד ה-3 לנובמבר", sunday).contains("3 לנובמבר [2026-11-03]"))
        assertTrue(Chats.annotateDates("5 בינואר", sunday).contains("[2027-01-05]"))
        assertTrue(Chats.annotateDates("Party on October 24th, 2026", sunday).contains("October 24th, 2026 [2026-10-24]"))
        assertTrue(Chats.annotateDates("RSVP by 22 Oct", sunday).contains("22 Oct [2026-10-22]"))
        // A weekday with its date says which day it is: not annotated twice.
        assertFalse(Chats.annotateDates("יום שישי, 24 באוקטובר", sunday).contains("יום שישי ["))
    }

    @Test
    fun whatToDoForThePartyComesWithIt() {
        val (_, parsed) = Chats.parseTasks(
            "**אירועים:**\n- יום ההולדת של נועה, בריכת גבעת ברנר | 2026-10-24 10:00\n" +
                "**תזכורות:**\n- אני: להביא בגדי ים ליום ההולדת של נועה | 2026-10-24 10:00\n- אני: לאשר הגעה ליום ההולדת של נועה | 2026-10-22",
            utc,
        )
        val tasks = Chats.forEvents(parsed)
        val party = java.time.Instant.parse("2026-10-24T10:00:00Z").toEpochMilli()
        val swimsuits = tasks.single { it.what.startsWith("להביא") }
        // A 10:00 party: the evening before, with the party's own reminder.
        assertTrue(swimsuits.due == Chats.eventReminder(party, true) && swimsuits.due != party)
        assertTrue(tasks.single { it.what.startsWith("לאשר") }.due == java.time.Instant.parse("2026-10-22T09:00:00Z").toEpochMilli())
    }
}

class EventTimeTest {
    @Test
    fun timeAfterAComma() {
        // As Gemma wrote an invitation's party: the 10:00 isn't lost.
        val (_, tasks) = Chats.parseTasks("**אירועים:**\n- מסיבת יום הולדת של נועה | יום שישי, 2026-10-24, 10:00-12:30", java.time.ZoneOffset.UTC)
        val party = tasks.single()
        assertTrue(party.timed && party.due == java.time.Instant.parse("2026-10-24T10:00:00Z").toEpochMilli())
    }
}

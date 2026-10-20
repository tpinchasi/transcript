package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "רק התראה על מה שחשוב לי" (Watch), and the user's words for it. */
class WatchTest {
    /** As written for הגשש העצל (15.10.2026), and like it. */
    @Test
    fun theirWords() {
        assertTrue(Watch.asksForAlert("רק התראה על שיח אלים"))
        assertTrue(Watch.asksForAlert("תתריע לי אם מדברים על אלימות"))
        // Anything, in the user's words.
        assertTrue(Watch.asksForAlert("תודיע לי אם מישהו מחפש בייביסיטר"))
        assertTrue(Watch.asksForAlert("רק כשמזכירים את איתי"))
        assertTrue(Watch.asksForAlert("תעדכן אותי על תשלומים"))
        assertFalse(Watch.asksForAlert("הבית, הילדים וקניות"))
        assertFalse(Watch.asksForAlert("רק דברים חשובים"))
        for (none in listOf("בלי התראות", "לא להזכיר כלום", "אל תזכיר לי", "בלי תזכורות.", "לא צריך תזכורות", "כלום", "שום דבר", "אין צורך בהתראות")) {
            assertTrue(none, Watch.saysNone(none))
        }
        for (some in listOf("לא להזכיר על ימי הולדת", "תשלומים ומועדים", "בלי פרסומות", "")) {
            assertFalse(some, Watch.saysNone(some))
        }
        assertTrue(Watch.saysNoNotifications("בלי התראות"))
        assertFalse(Watch.saysNoNotifications("לא להזכיר כלום"))
    }

    @Test
    fun theChoice() {
        // Saved before 17.10.2026: the words chose the alert, and still do.
        val old = Profiles.parse("""{"focus":"רק התראה על שיח אלים","remind":"בלי התראות","show":"ALL"}""")!!
        assertEquals(ContactProfile.Show.ALERT, old.show)
        assertTrue(old.noReminders)
        // Chosen otherwise: as chosen.
        assertEquals(ContactProfile.Show.MINE, Profiles.parse("""{"focus":"רק התראה על שיח אלים","show":"MINE"}""")!!.show)
        // Saved since: only what's chosen, whatever the words say.
        val now = ContactProfile(focus = "רק התראה על שיח אלים")
        assertEquals(ContactProfile.Show.ALL, Profiles.parse(Profiles.json(now))!!.show)
        assertFalse(now.noReminders)
        assertFalse(ContactProfile(focus = "הילדים").noReminders)
        assertTrue(ContactProfile(remind = "לא להזכיר כלום").noReminders)
    }

    /** The messages are numbered; the answer is their numbers, and they're quoted as written. */
    @Test
    fun theAnswer() {
        val (numbered, byNumber) = Watch.numbered(
            listOf("--- יום חמישי 2026-10-15 ---", "אבי: מי שמתקרב לי לחנייה אני שובר לו את הראש", "משה: על האש אצלי", "רונן: הוא צריך לקבל סטירה"),
        )
        assertEquals(listOf("--- יום חמישי 2026-10-15 ---", "1. אבי: מי שמתקרב לי לחנייה אני שובר לו את הראש", "2. משה: על האש אצלי", "3. רונן: הוא צריך לקבל סטירה"), numbered)
        val found = Watch.picked("1, 3", byNumber)
        assertEquals(listOf("אבי: מי שמתקרב לי לחנייה אני שובר לו את הראש", "רונן: הוא צריך לקבל סטירה"), found)
        assertEquals(found, Watch.picked("1,3,3, 17", byNumber))
        // Quoted as written: without the dates added for the model.
        assertEquals(listOf("אבי: מחר אני שובר לו את הראש"), Watch.picked("1", Watch.numbered(listOf("אבי: מחר [2026-10-16] אני שובר לו את הראש")).second))
        assertTrue(Watch.picked("0", byNumber).isEmpty())
        // Kept as the summary, and read back from it (a call's has its summary after).
        val text = Watch.summaryText(found)
        assertEquals(found, Watch.found(text))
        assertEquals(found, Watch.found(text + "\n\n**בקצרה:** שיחה על החנייה"))
        assertTrue(Watch.found(Watch.summaryText(emptyList())).isEmpty())
    }

    /** A long chat is asked about in parts, each with its day. */
    @Test
    fun parts() {
        val lines = listOf("--- יום חמישי 2026-10-15 ---") + (1..400).map { "אבי: הודעה מספר $it שיש בה קצת טקסט" }
        val parts = Watch.parts(lines)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.first().startsWith("---") })
        assertEquals(400, parts.sumOf { p -> p.count { !it.startsWith("---") } })
    }

    @Test
    fun inTheFeed() {
        val s = ChatSummary(Watch.summaryText(listOf("אבי: אני שובר לו את הראש")), "m", 0, 1, 0, 0, 1)
        assertTrue(People.shown(People.Entry.Messages("הגשש העצל", s, 0), ContactProfile.Show.ALERT))
        val none = s.copy(text = Watch.summaryText(emptyList()))
        assertFalse(People.shown(People.Entry.Messages("הגשש העצל", none, 0), ContactProfile.Show.ALERT))
    }
}

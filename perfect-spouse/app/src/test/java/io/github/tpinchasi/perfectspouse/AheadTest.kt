package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Events and tasks, notified differently (19.10.2026): an event that day
 *  and an hour before; a task at its said time and 15 minutes before; a
 *  task without a time, not at all. */
class AheadTest {
    private val zone = ZoneId.systemDefault()
    private fun ms(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 10, d, h, m).atZone(zone).toInstant().toEpochMilli()
    private val settings = Settings()

    private fun event(at: Long, timed: Boolean = true) =
        ChatTask("", "רופא שיניים", 0, 0, due = Chats.eventReminder(at, timed), id = 1, at = at, timed = timed)

    @Test
    fun anEventAnHourBefore() {
        // 16:00: that morning at 9:00, and at 15:00.
        val e = event(ms(21, 16))
        assertEquals(ms(21, 9), e.due)
        assertEquals(ms(21, 15), Reminders.aheadOf(e, settings))
        // 9:30: the evening before at 20:00, and at 8:30.
        val early = event(ms(21, 9, 30))
        assertEquals(ms(20, 20), early.due)
        assertEquals(ms(21, 8, 30), Reminders.aheadOf(early, settings))
        // A whole day: that morning only.
        assertNull(Reminders.aheadOf(event(ms(21, 0), timed = false), settings))
    }

    @Test
    fun anEventsOwnChoice() {
        val e = event(ms(21, 16))
        assertEquals(ms(21, 15, 30), Reminders.aheadOf(e.copy(lead = 30), settings))
        assertNull(Reminders.aheadOf(e.copy(lead = 0), settings))
        assertNull(Reminders.aheadOf(e.copy(quiet = true), settings))
        assertNull(Reminders.aheadOf(e, settings.copy(eventLeadMinutes = 0)))
        // Not before its own reminder that morning: 9:30 with 3 hours is past it.
        assertNull(Reminders.aheadOf(event(ms(21, 11, 30)).copy(lead = 180), settings))
    }

    @Test
    fun aTaskAtItsSaidTimeAndBefore() {
        val said = ChatTask("", "להתקשר לרופא", 0, 0, due = ms(21, 10), id = 2, timed = true)
        assertEquals(ms(21, 9, 45), Reminders.aheadOf(said, settings))
        assertEquals(ms(21, 9, 50), Reminders.aheadOf(said, settings.copy(taskLeadMinutes = 10)))
        assertNull(Reminders.aheadOf(said.copy(lead = 0), settings))
        // Only when to be reminded ("בעוד שעה", "מחר ב-9:00"): then, and no earlier.
        assertNull(Reminders.aheadOf(said.copy(timed = false), settings))
        // No time: nothing rings.
        assertNull(Reminders.aheadOf(said.copy(due = null, timed = false), settings))
    }

    @Test
    fun aSaidTimeIsKeptForTheHeadsUp() {
        val now = System.currentTimeMillis()
        val tomorrow = now + 24 * 3600_000L
        val merged = Chats.merge(
            emptyList(),
            listOf(ParsedTask("", "להתקשר לרופא", tomorrow, timed = true), ParsedTask("", "לשלם חשבון", tomorrow, timed = false), ParsedTask("", "לקנות מתנה")),
            "", now, now,
        )
        assertTrue(merged.first { it.what == "להתקשר לרופא" }.timed)
        assertFalse(merged.first { it.what == "לשלם חשבון" }.timed)
        assertNull(merged.first { it.what == "לקנות מתנה" }.due)
    }

    @Test
    fun forAnEventIsRemindedWithItNotBefore() {
        val at = ms(25, 10)
        val tasks = Chats.forEvents(listOf(ParsedTask("", "יום הולדת", at, timed = true, event = true), ParsedTask("", "להביא מתנה", at, timed = true)))
        val gift = tasks.first { !it.event }
        assertEquals(Chats.eventReminder(at, true), gift.due)
        assertFalse(gift.timed)
    }

    @Test
    fun choicesAreSaved() {
        val chat = Chat("דנה", tasks = listOf(event(ms(21, 16)).copy(lead = 30, quiet = true)))
        val back = Chat.fromJson(JSONObject(chat.toJson().toString())).tasks.single()
        assertEquals(30, back.lead)
        assertTrue(back.quiet)
        val plain = Chat.fromJson(JSONObject(Chat("דנה", tasks = listOf(event(ms(21, 16)))).toJson().toString())).tasks.single()
        assertNull(plain.lead)
        assertFalse(plain.quiet)
    }

    @Test
    fun leadsInWords() {
        assertEquals("בעוד שעה", Reminders.inText(60))
        assertEquals("בעוד שעתיים", Reminders.inText(120))
        assertEquals("בעוד 15 דק׳", Reminders.inText(15))
        assertEquals("בלי", Reminders.leadText(0))
    }
}

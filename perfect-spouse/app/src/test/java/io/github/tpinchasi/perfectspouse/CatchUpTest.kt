package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class WhatsAppExportTest {
    @Test
    fun androidHebrew24h() {
        val lines = WhatsAppExport.parse(
            """
            13.10.2026, 09:05 - ההודעות והשיחות מוצפנות מקצה לקצה. אף אחד מחוץ לצ'אט הזה לא יכול לקרוא אותן.
            13.10.2026, 09:06 - דנה: תזכיר לי לקנות חלב
            וגם לחם
            13.10.2026, 09:07 - תומר: ‏PTT-20261013-WA0001.opus (קובץ מצורף)
            14.10.2026, 21:30 - דנה: IMG-20261014-WA0002.jpg (קובץ מצורף)
            ההזמנה לחתונה
            """.trimIndent(),
        )
        assertEquals(4, lines.size)
        assertNull(lines[0].sender)
        assertEquals("דנה", lines[1].sender)
        assertEquals("תזכיר לי לקנות חלב\nוגם לחם", lines[1].text)
        assertEquals(LocalDateTime.of(2026, 10, 13, 9, 6), lines[1].time)
        assertEquals("PTT-20261013-WA0001.opus", lines[2].attachment)
        assertEquals("", lines[2].text)
        assertEquals("IMG-20261014-WA0002.jpg", lines[3].attachment)
        assertEquals("ההזמנה לחתונה", lines[3].text)
        assertEquals("voice", WhatsAppExport.kindOf(lines[2].attachment!!))
        assertEquals("image", WhatsAppExport.kindOf(lines[3].attachment!!))
    }

    @Test
    fun monthFirst12h() {
        val lines = WhatsAppExport.parse(
            """
            10/13/26, 2:05 PM - Dana: Can you pick up the kids?
            10/14/26, 12:30 AM - Dana: <Media omitted>
            """.trimIndent(),
        )
        assertEquals(LocalDateTime.of(2026, 10, 13, 14, 5), lines[0].time)
        assertEquals(LocalDateTime.of(2026, 10, 14, 0, 30), lines[1].time)
        assertEquals("<Media omitted>", lines[1].text)
        assertNull(lines[1].attachment)
    }

    @Test
    fun iPhoneBrackets() {
        val lines = WhatsAppExport.parse("[13/10/2026, 14:05:33] Dana: hi\n[13/10/2026, 14:06:01] Dana: ‎<attached: 00000012-PHOTO-2026-10-13-14-06-01.jpg>")
        assertEquals(LocalDateTime.of(2026, 10, 13, 14, 5, 33), lines[0].time)
        assertEquals("hi", lines[0].text)
        assertEquals("00000012-PHOTO-2026-10-13-14-06-01.jpg", lines[1].attachment)
    }

    @Test
    fun ambiguousDatesAreDayFirst() {
        val lines = WhatsAppExport.parse("05/10/2026, 10:00 - Dana: hi")
        assertEquals(LocalDate.of(2026, 10, 5), lines[0].time.toLocalDate())
    }

    @Test
    fun notAnExport() {
        assertTrue(WhatsAppExport.parse("just some text\nanother line").isEmpty())
    }

    @Test
    fun chatNames() {
        assertEquals("דנה כהן", WhatsAppExport.chatName("WhatsApp Chat with דנה כהן.txt"))
        assertEquals("Family", WhatsAppExport.chatName("WhatsApp Chat - Family.zip"))
        assertEquals("דנה", WhatsAppExport.chatName("צ'אט WhatsApp עם דנה"))
        assertNull(WhatsAppExport.chatName("notes.txt"))
    }
}

class CatchUpTest {
    @Test
    fun sameMessageSeenTwiceIsKeptOnce() {
        val t = 1_800_000_000_000L
        val have = listOf(ChatMessage(t, "Maccabi", "תור לד״ר כהן ביום שלישי", sms = true))
        val incoming = listOf(
            ChatMessage(t + 40_000, "Maccabi", "תור לד״ר כהן ביום שלישי", sms = true, history = true),  // the SMS itself
            ChatMessage(t + 60_000, null, "תור לד״ר כהן ביום שלישי", sms = true, history = true),  // the user said it back
            ChatMessage(t + 3_600_000, "Maccabi", "תור לד״ר כהן ביום שלישי", sms = true, history = true),  // sent again later
            ChatMessage(t + 3_600_000, "Maccabi", "תור לד״ר כהן ביום שלישי", sms = true, history = true),
        )
        val fresh = Chats.fresh(have, incoming)
        assertEquals(listOf(t + 60_000, t + 3_600_000), fresh.map { it.time })
    }

    @Test
    fun periods() {
        val today = LocalDate.of(2026, 10, 13)
        val zone = ZoneId.systemDefault()
        assertEquals(today.atStartOfDay(zone).toInstant().toEpochMilli(), CatchUp.Period.TODAY.since(today))
        assertEquals(today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli(), CatchUp.Period.WEEK.since(today))
        assertEquals(today.minusDays(30).atStartOfDay(zone).toInstant().toEpochMilli(), CatchUp.Period.MONTH.since(today))
    }

    @Test
    fun smsAddresses() {
        assertTrue(SmsInbox.matches("Maccabi", "maccabi", emptyList()))
        assertTrue(SmsInbox.matches("+972501234567", "אשתי", listOf("050-123-4567")))
        assertTrue(SmsInbox.matches("0501234567", "+972 50-123-4567", emptyList()))
        assertTrue(SmsInbox.matches("3555", "3555", emptyList()))
        assertFalse(SmsInbox.matches("+972501234567", "אשתי", emptyList()))
        assertFalse(SmsInbox.matches("Maccabi", "Leumi", emptyList()))
        assertTrue(SmsInbox.canFind("Captain", emptyList(), service = true))
        assertFalse(SmsInbox.canFind("אמא", emptyList(), service = false))
        assertTrue(SmsInbox.canFind("אמא", listOf("050-123-4567"), service = false))
    }
}

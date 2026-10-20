package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Emails, from Gmail's notifications (Mail.kt): kept, labelled and summarized as messages are. */
class MailTest {
    private val t = 1_792_000_000_000L
    private fun email(sender: String, subject: String, body: String) = ChatMessage(t, sender, Mail.Email(t, sender, subject, body).text, email = true)

    @Test
    fun keptAsAnEmail() {
        val chat = Chat("כללית", messages = listOf(email("כללית", "תזכורת לתור", "התור שלך ביום שלישי 20/10 בשעה 10:30")), service = true)
        val back = Chat.fromJson(JSONObject(chat.toJson().toString()))
        assertTrue(back.messages.single().email)
        assertEquals("תזכורת לתור\nהתור שלך ביום שלישי 20/10 בשעה 10:30", back.messages.single().text)
    }

    @Test
    fun theModelIsToldTheyreEmails() {
        val m = email("בית הספר", "אסיפת הורים", "האסיפה תתקיים ביום רביעי בשעה 19:00")
        val chat = Chat("בית הספר", messages = listOf(m), service = true)
        val (header, lines) = Chats.summaryInput(chat, listOf(m), true, "", emptyList(), "")
        assertTrue(header, header.contains("מיילים"))
        assertTrue(lines.joinToString("\n"), lines.any { it.contains("בית הספר: [מייל] אסיפת הורים — האסיפה תתקיים") })
    }

    @Test
    fun whereItCameFrom() {
        val m = email("כללית", "תור", "ביום שלישי")
        val chat = Chat("כללית", messages = listOf(m), service = true)
        assertEquals("במייל", Chats.via(chat, ChatTask("אני", "תור", t, t)))
        val sms = Chat("כללית", messages = listOf(ChatMessage(t, "כללית", "תור", sms = true)), service = true)
        assertEquals("ב-SMS", Chats.via(sms, ChatTask("אני", "תור", t, t)))
    }

    @Test
    fun anAppointmentIsReadAnAdIsnt() {
        assertTrue(Mail.worthReading(Mail.Email(t, "מכבי", "תזכורת לתור", "נקבע לך תור לד״ר כהן ביום שלישי 20/10 בשעה 10:30")))
        val ad = Mail.Email(t, "AliExpress", "מבצע 11.11: עד 70% הנחה", "רק עד יום שישי! להסרה מרשימת התפוצה לחצו כאן")
        assertTrue(Sms.isAd(ad.text))
        assertFalse(Mail.worthReading(Mail.Email(t, "חבר", "מה נשמע?", "סתם רציתי לשאול מה שלומך")))
    }
}

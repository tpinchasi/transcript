package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Messages from WhatsApp as a linked device (../whatsapp/events.go) as the app keeps them. */
class WhatsAppLinkTest {
    private val t = 1_760_000_000_000L

    private fun msg(vararg fields: Pair<String, Any>) =
        JSONObject(mapOf("chat" to "972501234567@s.whatsapp.net", "name" to "Dana Cohen", "phone" to "972501234567", "id" to "A1", "time" to t) + fields)

    @Test
    fun textFromThem() {
        val m = WhatsAppLink.toMessages(msg("text" to "תקנה חלב בדרך", "sender" to "Dana Cohen"), "דנה", history = false).single()
        assertEquals(t, m.time)
        // Under the name they're followed by, as their notifications' messages are.
        assertEquals("דנה", m.sender)
        assertEquals("תקנה חלב בדרך", m.text)
        assertTrue(m.linked)
        assertFalse(m.history)
        assertNull(m.voice)
        assertNull(m.media)
    }

    @Test
    fun mineAndReplies() {
        val m = WhatsAppLink.toMessages(msg("text" to "כן", "from_me" to true, "quote" to "תאסוף את הילדים ב-4?"), "דנה", history = true).single()
        assertNull(m.sender)
        assertEquals("כן [בתגובה ל: תאסוף את הילדים ב-4?]", m.text)
        assertTrue(m.history)
    }

    @Test
    fun groupMember() {
        val m = WhatsAppLink.toMessages(msg("group" to true, "name" to "משפחה", "sender" to "אמא", "text" to "מי מביא עוגה?"), null, history = false).single()
        assertEquals("אמא", m.sender)
    }

    @Test
    fun notFollowedIsByChatName() {
        val m = WhatsAppLink.toMessages(msg("text" to "היי"), null, history = false).single()
        assertEquals("Dana Cohen", m.sender)
    }

    @Test
    fun voiceToFetch() {
        val m = WhatsAppLink.toMessages(msg("kind" to "voice", "seconds" to 72, "media" to "abc"), "דנה", history = false).single()
        // Worded like the notification, so it reads the same everywhere.
        assertEquals("🎤 הודעה קולית (1:12)", m.text)
        assertEquals(72, m.voice!!.seconds)
        assertEquals("whatsapp:abc", m.voice!!.source)
        assertNull(m.voice!!.file)
        assertNull(m.voice!!.error)
    }

    @Test
    fun voiceWithoutMediaIsAnError() {
        val m = WhatsAppLink.toMessages(msg("kind" to "voice", "seconds" to 5), "דנה", history = false).single()
        assertTrue(m.voice!!.error != null)
    }

    @Test
    fun pictures() {
        val captioned = WhatsAppLink.toMessages(msg("kind" to "image", "text" to "הצעיף שראיתי", "media" to "m"), "דנה", false).single()
        assertEquals("📷 הצעיף שראיתי", captioned.text)
        assertEquals("image", captioned.media!!.kind)
        assertEquals("הצעיף שראיתי", captioned.media!!.name)
        assertEquals("whatsapp:m", captioned.media!!.source)
        val bare = WhatsAppLink.toMessages(msg("kind" to "image", "media" to "m"), "דנה", false).single()
        assertEquals("📷 תמונה", bare.text)
        assertNull(bare.media!!.name)
        // Worded as a notification's, so it reads the same everywhere.
        assertEquals(Chats.message(t, "דנה", bare.text).media!!.isImage, true)
    }

    @Test
    fun documents() {
        val (doc, caption) = WhatsAppLink.toMessages(msg("kind" to "document", "file_name" to "הזמנה.pdf", "text" to "אישור הגעה עד שישי", "media" to "m"), "דנה", false)
        assertEquals("📄 הזמנה.pdf", doc.text)
        assertEquals("הזמנה.pdf", doc.media!!.name)
        assertNull(doc.media!!.error)
        // The caption is a message of its own: the summary reads documents by their text.
        assertEquals("אישור הגעה עד שישי", caption.text)
        assertEquals(t + 1, caption.time)
        // Excel is read too (Documents); an old .xls isn't.
        val sheet = WhatsAppLink.toMessages(msg("kind" to "document", "file_name" to "budget.xlsx", "media" to "m"), "דנה", false).single()
        assertNull(sheet.media!!.error)
        val old = WhatsAppLink.toMessages(msg("kind" to "document", "file_name" to "budget.xls", "media" to "m"), "דנה", false).single()
        assertEquals(Chats.UNSUPPORTED, old.media!!.error)
    }

    @Test
    fun shortVideoToWatch() {
        val m = WhatsAppLink.toMessages(msg("kind" to "video", "text" to "הצגת סוף שנה", "seconds" to 8, "media" to "v"), "דנה", false).single()
        assertEquals("🎥 סרטון (0:08): הצגת סוף שנה", m.text)
        assertEquals(MediaNote("video", "הצגת סוף שנה", source = "whatsapp:v"), m.media)
    }

    @Test
    fun longVideoIsntWatched() {
        val m = WhatsAppLink.toMessages(msg("kind" to "video", "seconds" to 45, "media" to "v"), "דנה", false).single()
        assertEquals(Chats.VIDEO_TOO_LONG, m.media!!.error)
        // Nothing to fetch: it isn't waited for, nor downloaded.
        assertFalse(Chats.waitingForVoice(Chat("דנה", messages = listOf(m.copy(time = System.currentTimeMillis()))), 0))
    }

    @Test
    fun followedByNameOrNumber() {
        val s = Settings(autoContacts = mapOf("דנה" to 0L, "אמא" to 0L), phones = mapOf("אמא" to "052-765-4321"))
        assertEquals("דנה", WhatsAppLink.followed(s, "דנה", "972501234567"))
        // Saved differently in WhatsApp, or not at all: by the number picked.
        assertEquals("אמא", WhatsAppLink.followed(s, "+972527654321", "972527654321"))
        assertEquals("אמא", WhatsAppLink.followed(s, "Mom", "972527654321"))
        assertNull(WhatsAppLink.followed(s, "Someone", "972529999999"))
        assertNull(WhatsAppLink.followed(s, "משפחה", ""))
    }

    @Test
    fun international() {
        assertEquals("972501234567", WhatsAppLink.international("050-123-4567"))
        assertEquals("972501234567", WhatsAppLink.international("+972 50-123-4567"))
        assertEquals("972501234567", WhatsAppLink.international("00972501234567"))
        assertEquals("447700900123", WhatsAppLink.international("+44 7700 900123"))
        // The 0 kept after Israel's code: the code would be for a number that isn't theirs.
        assertEquals("972501234567", WhatsAppLink.international("+972 050-123-4567"))
        assertEquals("972501234567", WhatsAppLink.international("+972 (0)50 123 4567"))
        assertEquals("972501234567", WhatsAppLink.international("972501234567"))
        assertEquals("972501234567", WhatsAppLink.international("9720501234567"))
        assertNull(WhatsAppLink.international("1234"))
        assertNull(WhatsAppLink.international(""))
    }

    @Test
    fun numberShownWithTheCode() {
        assertEquals("+972 50-123-4567", WhatsAppLink.display("972501234567"))
        assertEquals("+447700900123", WhatsAppLink.display("447700900123"))
    }

    @Test
    fun linkedMessagesAreWholeConversations() {
        val chat = Chat("דנה")
        val linked = WhatsAppLink.toMessages(msg("text" to "תקנה חלב"), "דנה", false) +
            WhatsAppLink.toMessages(msg("text" to "בסדר", "from_me" to true, "time" to t + 60_000), "דנה", false)
        val (header, _) = Chats.summaryInput(chat, linked, hebrew = true)
        assertFalse(header.contains("רוב התשובות שלי חסרות"))
        val notified = listOf(ChatMessage(t, "דנה", "תקנה חלב"))
        assertTrue(Chats.summaryInput(chat, notified, hebrew = true).first.contains("רוב התשובות שלי חסרות"))
    }

    @Test
    fun linkedFlagRoundTrips() {
        val m = WhatsAppLink.toMessages(msg("kind" to "voice", "seconds" to 3, "media" to "x"), "דנה", false).single()
        val back = Chat.fromJson(Chat("דנה", messages = listOf(m)).toJson()).messages.single()
        assertEquals(m, back)
    }

    @Test
    fun waitingForTheFetch() {
        val m = WhatsAppLink.toMessages(msg("kind" to "voice", "seconds" to 3, "media" to "x", "time" to System.currentTimeMillis()), "דנה", false).single()
        assertTrue(Chats.waitingForVoice(Chat("דנה", messages = listOf(m)), 0))
        val fetched = m.copy(voice = m.voice!!.copy(file = "f.opus"))
        assertFalse(Chats.waitingForVoice(Chat("דנה", messages = listOf(fetched)), 0))
    }
}

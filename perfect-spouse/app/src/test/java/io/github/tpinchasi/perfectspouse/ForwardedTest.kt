package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A forwarded WhatsApp message (the user, 11.11.2026: read as the sender's own words): marked. */
class ForwardedTest {
    @Test
    fun fromTheLinkMarkedInWhatTheModelReads() {
        val link = JSONObject().put("chat", "972501234567@s.whatsapp.net").put("name", "דנה").put("time", 1_000L)
            .put("text", "שלום הורים, מחר כל ילד מביא 20 ש״ח לטיול").put("forwarded", true)
        val fwd = WhatsAppLink.toMessages(link, "דנה", false).single()
        assertTrue(fwd.forwarded)
        assertFalse(WhatsAppLink.toMessages(link.put("forwarded", false), "דנה", false).single().forwarded)

        val messages = listOf(fwd, ChatMessage(2_000L, "דנה", "תוכל לטפל בזה?", linked = true))
        val (header, lines) = Chats.summaryInput(Chat("דנה"), messages, true, owner = "תומר")
        assertTrue(header.contains("נכתבה על ידי מישהו אחר, ומי ששלח אותה רק העביר אותה. בתוכה"))
        assertTrue(lines.any { it.startsWith("דנה: [העביר/ה הודעה שמישהו אחר כתב:] «שלום הורים, מחר") && it.endsWith("»") })
        assertTrue(lines.any { it == "דנה: תוכל לטפל בזה?" })
        // None forwarded: nothing said of it.
        assertFalse(Chats.summaryInput(Chat("דנה"), messages.drop(1), true).first.contains("הועברה"))
        // Shown to the user without the model's mark.
        val source = Chats.withSources(listOf(ParsedTask("אני", "להביא 20 ש״ח לטיול", null)), listOf(fwd), "תומר").single().sources.single()
        assertTrue(Chats.fromForwarded(source))
        assertEquals("הועברה על ידי דנה: «שלום הורים, מחר כל ילד מביא 20 ש״ח לטיול»", Chats.shownSource(source))
        assertEquals("דנה: בסדר", Chats.shownSource("דנה: בסדר"))
        // Kept so.
        val chat = Chat.fromJson(Chat("דנה", messages = messages).toJson())
        assertEquals(listOf(true, false), chat.messages.map { it.forwarded })
    }

    private class Fixed(private val p: Float) : Misheard.Asker {
        val asked = mutableListOf<String>()
        override fun ask(system: String, user: String, maxTokens: Int) = ""
        override fun yes(system: String, user: String): Float { asked += user; return p }
    }

    @Test
    fun aTaskFromAForwardedMessageIsTheUsersOnlyIfAsked() {
        val fwd = ChatMessage(1_000L, "אבי", "אני צריך שתשלח לי את הדוח עד חמישי", linked = true, forwarded = true)
        val said = ChatMessage(60_000L, "אבי", "תוכל לטפל בזה?", linked = true)
        val messages = listOf(fwd, said, ChatMessage(70_000L, "אבי", "וגם תקנה חלב", linked = true))
        val fromIt = Chats.withSources(listOf(ParsedTask("אני", "לשלוח את הדוח עד חמישי", null)), listOf(fwd), "תומר").single()
        val milk = ParsedTask("אני", "לקנות חלב", null, sources = listOf("אבי: וגם תקנה חלב"))
        // Asked of the user in the sender's own words: kept; the question has both.
        val yes = Fixed(0.8f)
        assertEquals(listOf(false, false), Forwarded.decide(yes, listOf(fromIt, milk), messages, "תומר", mutableListOf()).map { it.review })
        assertEquals(1, yes.asked.size)
        assertTrue(yes.asked[0].contains("«אני צריך שתשלח לי את הדוח עד חמישי»") && yes.asked[0].contains("«תוכל לטפל בזה?»"))
        // Not: to review, never left out; what isn't from a forwarded message isn't asked.
        val notes = mutableListOf<String>()
        assertEquals(listOf(true, false), Forwarded.decide(Fixed(0.2f), listOf(fromIt, milk), messages, "תומר", notes).map { it.review })
        assertEquals(1, notes.size)
        // Nothing of theirs around it: to review, unasked.
        val alone = Fixed(0.9f)
        assertTrue(Forwarded.decide(alone, listOf(fromIt), listOf(fwd), "תומר", mutableListOf()).single().review)
        assertTrue(alone.asked.isEmpty())
    }
}

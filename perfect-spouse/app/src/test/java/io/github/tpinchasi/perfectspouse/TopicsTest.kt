package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Where talks break in a chat's summary (Chats.summaryInput's `breaks`, Summarizer.splitAtBreaks). */
class TopicsTest {
    private fun at(s: String) = LocalDateTime.parse(s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val chat = Chat(
        "דנה",
        messages = listOf(
            ChatMessage(at("2026-11-02T17:00"), "דנה", "עדכון על הריצות"),
            ChatMessage(at("2026-11-02T17:51"), null, "זה מה שאני בודק"),
            // An hour and a half later: another talk.
            ChatMessage(at("2026-11-02T19:21"), "דנה", "צריך רק גישה להתקין"),
            ChatMessage(at("2026-11-02T19:25"), null, "נראה לי הוא אסף אותו"),
            // The next day: a day's line, not a break's.
            ChatMessage(at("2026-11-03T10:59"), "דנה", "מסכים עם מורגן סטנלי?"),
        ),
    )

    @Test
    fun aBreakOfAnHourGetsItsTime() {
        val (_, lines) = Chats.summaryInput(chat, chat.messages, hebrew = true, breaks = true)
        assertEquals(
            listOf(
                "--- יום שני 2026-11-02 ---", "דנה: עדכון על הריצות", "אני: זה מה שאני בודק",
                "--- 19:21 ---", "דנה: צריך רק גישה להתקין", "אני: נראה לי הוא אסף אותו",
                "--- יום שלישי 2026-11-03 ---", "דנה: מסכים עם מורגן סטנלי?",
            ),
            lines,
        )
        assertEquals(listOf(2, 0, 0, 1, 0, 0, 2, 0), lines.map(Chats::breakRank))
        // Off, as before (and for what isn't a summary).
        assertTrue(Chats.summaryInput(chat, chat.messages, hebrew = true).second.none { Chats.breakRank(it) == 1 })
    }

    @Test
    fun partsEndWhereTalksDo() {
        // A token a character, to count easily.
        val tokens = { s: String -> s.length }
        val lines = listOf("--- יום ראשון 2026-11-01 ---", "a".repeat(30), "b".repeat(30), "--- 19:21 ---", "c".repeat(20), "d".repeat(30), "--- יום שני 2026-11-02 ---", "e".repeat(30))
        // By size, a part ends where it's full: the next day's line ends the second part, its message the third.
        assertEquals(listOf(3, 4, 1), Summarizer.split(lines, 100, tokens).map { it.size })
        // At breaks: before the break's line, in the part's last 40%.
        val parts = Summarizer.splitAtBreaks(lines, 100, tokens)
        assertEquals("--- 19:21 ---", parts[1].first())
        assertEquals("--- יום שני 2026-11-02 ---", parts[2].first())
        assertEquals(lines, parts.flatten())
        // No break late enough in the part: where it's full, as by size.
        val plain = List(10) { "x".repeat(30) }
        assertEquals(Summarizer.split(plain, 100, tokens), Summarizer.splitAtBreaks(plain, 100, tokens))
    }
}

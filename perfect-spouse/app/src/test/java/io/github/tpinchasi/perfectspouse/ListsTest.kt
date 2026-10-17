package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ListsTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    /** Only the user's tasks, not events, without a time; with its day, if another. */
    @Test
    fun whatIsAsked() {
        val time = at("2026-10-16T10:00")
        val tasks = listOf(
            ParsedTask("אני", "לקנות פרחים לשבת"),
            ParsedTask("אני", "להביא חלה", at("2026-10-16T00:00")),
            ParsedTask("אני", "להתקשר לאינסטלטור", at("2026-10-16T17:00"), timed = true),
            ParsedTask("אני", "ארוחת שישי", at("2026-10-17T00:00")),
            ParsedTask("מיכל", "לקנות יין"),
            ParsedTask("", "אסיפת הורים", at("2026-10-16T19:00"), timed = true, event = true),
        )
        val asked = Lists.candidates(tasks, "תומר", time)
        assertEquals(listOf("לקנות פרחים לשבת", "להביא חלה", "ארוחת שישי"), asked.map { it.what })
        assertEquals(listOf("לקנות פרחים לשבת", "להביא חלה", "ארוחת שישי · 17.10"), asked.map { Lists.itemText(it, time, zone) })
    }

    @Test
    fun theQuestion() {
        val lists = listOf(FixedList(1, "לפני שבת", about = "מה שצריך לשבת:\nפרחים, חלה"), FixedList(2, "טיול", about = "ציוד לטיול"))
        val (_, user) = Lists.prompt(lists, listOf(ParsedTask("אני", "לקנות פרחים"), ParsedTask("אני", "לארוז\nכובע")))
        assertTrue(user, user.contains("1. לפני שבת: מה שצריך לשבת: פרחים, חלה\n2. טיול: ציוד לטיול"))
        assertTrue(user, user.contains("המשימות:\n1. לקנות פרחים\n2. לארוז כובע\n"))
    }

    @Test
    fun theAnswer() {
        assertEquals(mapOf(0 to 1, 2 to 0), Lists.picks("1: 2\n2: 0\n3: 1", tasks = 3, lists = 2))
        // Other separators; a list that isn't there; a task out of range; said twice.
        assertEquals(mapOf(0 to 0), Lists.picks("1. 1\n2 - 5\n7: 1\n3: 1\n3: 2", tasks = 3, lists = 2))
        assertEquals(emptyMap<Int, Int>(), Lists.picks("אין", tasks = 2, lists = 1))
    }
}

class WithoutSaidTest {
    private val segments = listOf(
        Segment(0.0, 3.0, "צריך להזמין אינסטלטור לברז במטבח, תתקשרי אליו", 0),
        Segment(3.0, 6.0, "בסדר. ותקנה חלב ולחם בדרך הביתה", 1),
        Segment(6.0, 9.0, "אוקיי. ניפגש ביום שישי בשמונה אצל ההורים", 0),
    )
    private val speakers = listOf("תומר", "מיכל")

    /** What I said is background; what she asked of me is mine; an event agreed on stays. */
    @Test
    fun myOwnWordsAreNotMyTasks() {
        val tasks = listOf(
            ParsedTask("אני", "להזמין אינסטלטור לברז במטבח"),
            ParsedTask("מיכל", "להתקשר לאינסטלטור"),
            ParsedTask("אני", "לקנות חלב ולחם בדרך הביתה"),
            ParsedTask("", "ארוחה אצל ההורים ביום שישי", event = true),
        )
        assertEquals(
            listOf("להתקשר לאינסטלטור", "לקנות חלב ולחם בדרך הביתה", "ארוחה אצל ההורים ביום שישי"),
            Chats.withoutSaid(tasks, segments, speakers, "תומר").map { it.what },
        )
        // Not knowing which speaker I am: as they are.
        assertEquals(4, Chats.withoutSaid(tasks, segments, listOf("Speaker 1", "Speaker 2"), "תומר").size)
        assertEquals(4, Chats.withoutSaid(tasks, segments, speakers, "").size)
    }
}

package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class CallTasksTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val day = LocalDate.of(2026, 10, 27)
    private fun at(d: LocalDate, h: Int = 9) = d.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()

    private fun call(vararg lines: Pair<Int, String>) = Misheard.sentences(
        Transcript(
            language = "he", model = "", duration = 10.0, speakers = listOf("חיים שלי", "תומר"), warning = null, timings = null,
            segments = lines.mapIndexed { i, (who, text) -> Segment(i * 3.0, i * 3.0 + 3, text, who) },
        ),
        "תומר",
    )

    @Test
    fun aDateFromAnotherSentenceGoes() {
        // The pineapple: "היום" was in her question about sitting together, not in her request.
        val said = call(
            0 to "אתה רוצה שנשב היום או שאתה הולך להתאמן?",
            1 to "אפשר לשבת.",
            0 to "אתה יכול לחסוך את מה שנותר מהאננה, בבקשה? שיהיה לנו מה לנשנש.",
        )
        val t = ParsedTask("חיים שלי", "לחסוך את מה שנותר מהאננה", due = at(day))
        val out = CallTasks.undated(listOf(t), said, day, zone).single()
        assertNull(out.due)
    }

    @Test
    fun aDayOrAnHourSaidStays() {
        val said = call(0 to "תתקשר לאינסטלטור היום, בבקשה.", 0 to "ותאסוף את נועה בחמש.")
        val plumber = ParsedTask("אני", "להתקשר לאינסטלטור", due = at(day))
        val pickup = ParsedTask("אני", "לאסוף את נועה", due = at(day, 17), timed = true)
        assertEquals(listOf(plumber, pickup), CallTasks.undated(listOf(plumber, pickup), said, day, zone))
    }

    @Test
    fun aTaskForAnEventKeepsItsDay() {
        val friday = LocalDate.of(2026, 10, 30)
        val said = call(0 to "ביום שישי יש את המסיבה של יואב בגן.", 0 to "תביא עוגה, ביקשו מכל הורה להביא משהו.")
        val party = ParsedTask("", "המסיבה של יואב בגן", due = at(friday), event = true)
        val cake = ParsedTask("אני", "להביא עוגה", due = at(friday))
        assertEquals(cake, CallTasks.undated(listOf(party, cake), said, day, zone)[1])
    }

    private class Says(val answer: String) : Misheard.Asker {
        override fun ask(system: String, user: String, maxTokens: Int) = answer
        override fun yes(system: String, user: String) = 0f
    }

    @Test
    fun askedOfTheOwnerIsMine() {
        val said = call(0 to "אתה יכול לחסוך את מה שנותר מהאננה, בבקשה?")
        val t = ParsedTask("חיים שלי", "לחסוך את מה שנותר מהאננה")
        assertEquals("אני", CallTasks.doer(Says("בעל הטלפון"), t, said))
        assertNull(CallTasks.doer(Says("חיים שלי"), t, said))
        // Mine already, or an event: not asked.
        assertNull(CallTasks.doer(Says("בעל הטלפון"), t.copy(who = "אני"), said))
    }
}

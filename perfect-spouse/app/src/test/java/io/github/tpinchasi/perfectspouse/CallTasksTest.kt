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

    private class Yes(val p: Float) : Misheard.Asker {
        override fun ask(system: String, user: String, maxTokens: Int) = ""
        override fun yes(system: String, user: String) = p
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

    @Test
    fun aDaysNameOnThatDayMayBeEither() {
        // Said on Wednesday 28.10, "יום רביעי" may be today or the 4th: both, for the model to pick.
        val wed = LocalDate.of(2026, 10, 28)
        assertEquals("היום [2026-10-28] יום רביעי [2026-10-28 או 2026-11-04]", Chats.annotateDates("היום יום רביעי", wed))
        assertEquals("נתראה ביום רביעי [2026-10-28 או 2026-11-04]", Chats.annotateDates("נתראה ביום רביעי", wed))
        // Any other day: the next one only.
        assertEquals("נתראה ביום רביעי [2026-10-28]", Chats.annotateDates("נתראה ביום רביעי", LocalDate.of(2026, 10, 26)))
    }

    @Test
    fun aGroupQuestionToEveryoneIsntMine() {
        val q = ParsedTask("אני", "לבדוק מה להביא לשיעורי בית", sources = listOf("עינת אמא של תומר (זוהר): מישהו יודע במקרה מהיכן להביא את חלקי המדידה???"))
        assertEquals(Chats.EVERYONE, MessageTasks.doer(Says("כולם"), q, "כיתה ד3 הורים", "תומר"))
        assertEquals("עינת אמא של תומר (זוהר)", MessageTasks.doer(Says("עינת אמא של תומר (זוהר)"), q, "כיתה ד3 הורים", "תומר"))
        // The owner by name, or as "the phone's owner": as it is.
        assertNull(MessageTasks.doer(Says("תומר"), q, "כיתה ד3 הורים", "תומר"))
        assertNull(MessageTasks.doer(Says("בעל הטלפון"), q, "כיתה ד3 הורים", "תומר"))
    }

    @Test
    fun askedOfTheOwnerInAChatIsMine() {
        // 30.10.2026: from his wife, made hers.
        val cook = ParsedTask("חיים שלי", "להכין גחנון", sources = listOf("חיים שלי: תכין גחנון היום בארבע"))
        assertEquals("אני", MessageTasks.doerWith(Yes(0.99f), cook, "חיים שלי", "תומר"))
        assertNull(MessageTasks.doerWith(Yes(0.68f), cook, "חיים שלי", "תומר"))
        // Already the owner's, someone else's, or from the owner's own message: not asked.
        assertNull(MessageTasks.doerWith(Yes(1f), cook.copy(who = "אני"), "חיים שלי", "תומר"))
        assertNull(MessageTasks.doerWith(Yes(1f), cook.copy(who = "נועה"), "חיים שלי", "תומר"))
        assertNull(MessageTasks.doerWith(Yes(1f), cook.copy(sources = listOf("אני: אכין גחנון היום בארבע")), "חיים שלי", "תומר"))
    }

    @Test
    fun onlyToAnswerIsNoTask() {
        // 3.11.2026: their question, the user's replies missing.
        val q = ParsedTask("אני", "להבין את הכוונה של השיעור השני", sources = listOf("בובי: מה הכוונה השיעור השני שם? איפה?"))
        assertEquals(false, MessageTasks.toDo(Yes(0.28f), q, "קרן"))
        assertEquals(true, MessageTasks.toDo(Yes(0.93f), q, "קרן"))
        // Not asked: the user's own message behind it, someone else's, an event.
        assertNull(MessageTasks.toDo(Yes(0f), q.copy(sources = listOf("בובי: לידור יעקב", "קרן: על שם מי לבקש קבלה")), "קרן"))
        assertNull(MessageTasks.toDo(Yes(0f), q.copy(who = "בובי"), "קרן"))
        assertNull(MessageTasks.toDo(Yes(0f), q.copy(event = true), "קרן"))
        val one = Chat("בובי")
        assertEquals(emptyList<ParsedTask>(), MessageTasks.sure(Yes(0.28f), listOf(q), one, "קרן", mutableListOf()))
        // A service's are ServiceTasks'.
        assertEquals(listOf(q), MessageTasks.sure(Yes(0.28f), listOf(q), one.copy(service = true), "קרן", mutableListOf()))
    }

    @Test
    fun aMessageTaskWithNoTimeSaidIsUndated() {
        val q = ParsedTask("אני", "לבדוק מה להביא", due = at(day), sources = listOf("עינת: מישהו יודע מהיכן להביא את חלקי המדידה???"))
        assertNull(MessageTasks.undated(listOf(q), day, emptySet(), zone).single().due)
        val dated = q.copy(sources = listOf("עינת: צריך להביא את חלקי המדידה מחר"))
        assertEquals(dated, MessageTasks.undated(listOf(dated), day, emptySet(), zone).single())
        // For a saved event of that day: kept.
        assertEquals(q, MessageTasks.undated(listOf(q), day, setOf(day), zone).single())
    }

    @Test
    fun bothDaysLeftAreSettledByHowPeopleSpeak() {
        val wed = LocalDate.of(2026, 10, 28)
        val next = wed.plusDays(7)
        val reply = "**אירועים:**\n- מסיבה של דנה | $wed או $next | להביא משהו מתוק"
        val e = Chats.parseTasks(reply, zone).second.single()
        assertEquals(at(wed), e.due)
        assertEquals(at(next), e.other)
        val noon = wed.atTime(13, 0).atZone(zone).toInstant().toEpochMilli()
        // Its name alone, on that day: the week after.
        assertEquals(at(next), Chats.settle(e, noon, listOf("נתראה ביום רביעי במסיבה של דנה")).due)
        // The day itself spoken of: that day.
        assertEquals(at(wed), Chats.settle(e, noon, listOf("תזכורת: היום יום רביעי, יש מסיבה")).due)
        // An hour already past when it was said: the week after, whatever was said.
        val dentist = e.copy(due = at(wed, 8), other = at(next, 8), timed = true)
        assertEquals(at(next, 8), Chats.settle(dentist, wed.atTime(20, 0).atZone(zone).toInstant().toEpochMilli(), listOf("היום יש לי תור")).due)
        // The marks are the model's, not the reader's.
        assertEquals("נתראה ביום רביעי", Chats.parseTasks("נתראה ביום רביעי [$wed או $next]", zone).first)
    }
}

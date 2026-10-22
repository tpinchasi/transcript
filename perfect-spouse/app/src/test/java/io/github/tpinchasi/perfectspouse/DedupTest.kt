package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The same-day check of events (Dedup): the question, and the model's answer read. */
class DedupTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val day = LocalDate.of(2026, 12, 23)
    private fun at(h: Int, m: Int = 0) = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun groupsOfTwoOrMoreWithTheMergedLine() {
        val groups = Dedup.parse("- 1, 2, 3: חתונה של הדר וטל בטבת | 2026-12-23 20:00\n- 4: ארוחת ערב אצל אמא | 2026-12-23 19:00", 4, zone)
        assertEquals(1, groups.size)
        assertEquals(listOf(1, 2, 3), groups[0].numbers)
        assertEquals("חתונה של הדר וטל בטבת", groups[0].what)
        assertEquals(at(20), groups[0].at)
        assertTrue(groups[0].timed)
    }

    @Test
    fun noneAndOddAnswers() {
        assertEquals(emptyList<Dedup.Group>(), Dedup.parse("0", 3, zone))
        assertEquals(emptyList<Dedup.Group>(), Dedup.parse("אין כפילויות.", 3, zone))
        // Numbers past the list, and a day without a time.
        val g = Dedup.parse("1, 7: חתונה | 2026-12-23", 3, zone)
        assertEquals(emptyList<Dedup.Group>(), g)
        val h = Dedup.parse("* 2,3: חתונה | 2026-12-23", 3, zone).single()
        assertEquals(listOf(2, 3), h.numbers)
        assertEquals(day.atStartOfDay(zone).toInstant().toEpochMilli(), h.at)
        assertEquals(false, h.timed)
        assertNull(Dedup.parse("- 1, 2: 0", 3, zone).single().what)
    }

    @Test
    fun yesOrNoAboutOnePair() {
        for (yes in listOf("כן", "כן.", " כן, זה אותו אירוע", "- כן", "Yes")) assertTrue(yes, Dedup.isYes(yes))
        for (no in listOf("לא", "לא.", "0", "", "כנראה לא")) assertEquals(no, false, Dedup.isYes(no))
        val saved = Dedup.Saved(Reminders.SELF, ChatTask("", "חתונה של הדר", 0, 0, at = at(20), timed = true, source = Reminders.MANUAL, id = 1))
        val mine = ParsedTask("", "אירוע חגיגי של הדוד", at(9), false, event = true, sources = listOf("תומר: [תמונה] Save the Date 23.12.26"))
        val p = Dedup.pairPrompt(day, saved, mine, zone)
        assertTrue(p, p.startsWith("אירוע שכבר שמור אצלי: חתונה של הדר | 2026-12-23 20:00 | מקור: הוספתי בעצמי\nאירוע חדש שעלה מהודעות: אירוע חגיגי של הדוד | 2026-12-23 | מקור: תומר: [תמונה] Save the Date 23.12.26\n"))
        assertTrue(p, p.endsWith("כן או לא."))
    }

    @Test
    fun theQuestionListsSavedThenProposedWithTheirSources() {
        val saved = Dedup.Saved(Reminders.SELF, ChatTask("", "חתונה של הדר", 0, 0, at = at(20), timed = true, source = Reminders.MANUAL, id = 1))
        val mine = ParsedTask("", "אירוע של הדר וטל בטבת", at(9), false, event = true, sources = listOf("תומר: [תמונה] Save the Date Hadar & Tal"))
        val p = Dedup.prompt(day, listOf(saved), listOf(mine), zone)
        assertTrue(p, p.contains("1. חתונה של הדר | 2026-12-23 20:00 | שמור | מקור: הוספתי בעצמי"))
        assertTrue(p, p.contains("2. אירוע של הדר וטל בטבת | 2026-12-23 | חדש | מקור: תומר: [תמונה] Save the Date Hadar & Tal"))
        assertTrue(p, p.contains("יום רביעי 2026-12-23"))
    }
}

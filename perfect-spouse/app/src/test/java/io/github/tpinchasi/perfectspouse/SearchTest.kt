package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Finding a task or an event: by its words as typed, and by what the model made of a question. */
class SearchTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val now = ZonedDateTime.of(LocalDateTime.of(2026, 10, 20, 9, 0), zone)
    private fun at(d: Int, h: Int = 10) = ZonedDateTime.of(LocalDateTime.of(2026, 10, d, h, 0), zone).toInstant().toEpochMilli()
    private fun item(person: String, what: String, id: Long, event: Long? = null, due: Long? = null, done: Boolean = false) =
        People.Item(person, ChatTask("", what, 0, 0, done = done, due = due ?: event, id = id, at = event))

    private val dentist = item(Reminders.SELF, "תור לרופא שיניים לנועה", 1, event = at(27))
    private val call = item("רונית", "להתקשר לחשמלאי", 2, due = at(21))
    private val wedding = item("רונית", "חתונה של יעל ודני", 3, event = at(23, 20))
    private val gift = item(Reminders.SELF, "לקנות מתנה לחתונה", 4)
    private val old = item("אמא", "להחזיר את הספר לספרייה", 5, due = at(12), done = true)
    private val items = listOf(dentist, call, wedding, gift, old)

    /** As on the 20th: the call on the 21st is still ahead (it went last once the 21st was past, 22.10.2026). */
    private fun byWords(typed: String) = Search.byWords(items, typed, now.toInstant().toEpochMilli(), zone)

    @Test
    fun typedWordsInAnyForm() {
        assertEquals(listOf(dentist), byWords("רופא"))
        assertEquals(listOf(dentist), byWords("השיניים"))
        // Its start, as it's typed; a person in the words.
        assertEquals(listOf(dentist), byWords("רופ"))
        assertEquals(listOf(dentist), byWords("נועה"))
        // Whose it is: רונית's.
        assertEquals(listOf(call, wedding), byWords("רונית"))
        // Every word typed.
        assertEquals(listOf(wedding, gift), byWords("חתונה"))
        assertEquals(listOf(gift), byWords("מתנה לחתונה"))
        // A last ה or ת: "חתונת" (as in "חתונת יעל") finds "חתונה".
        assertEquals(listOf(wedding, gift), byWords("חתונת"))
        assertEquals(emptyList<People.Item>(), byWords("מה עם"))
        // Done ones too, after the open ones.
        assertEquals(listOf(old), byWords("ספרייה"))
    }

    @Test
    fun theModelsLinesAreAQuery() {
        val people = listOf("רונית", "נועה", "אמא")
        val q = Search.parse("**מילים:** רופא שיניים, שיניים, תור\nמי: נועה\nמתי: 0", people, "מתי התור של נועה לרופא שיניים?")
        assertEquals(listOf("רופא שיניים", "שיניים", "תור"), q.words)
        assertEquals(listOf("נועה"), q.people)
        assertEquals(null, q.from)
        assertEquals(null, q.event)
        val week = Search.parse("מילים: 0\nמי: נועה, אמא, דודה\nמתי: 2026-10-25 עד 2026-10-31", people, "אילו אירועים יש בשבוע הבא?")
        assertEquals(emptyList<String>(), week.words)
        assertEquals(listOf("נועה", "אמא"), week.people)
        assertEquals(LocalDate.of(2026, 10, 25), week.from)
        assertEquals(LocalDate.of(2026, 10, 31), week.to)
        assertEquals(true, week.event)
        assertTrue(Search.parse("מילים: 0\nמי: 0\nמתי: 0", people).isEmpty)
    }

    @Test
    fun tasksOrEventsOnlyWhenSaid() {
        assertEquals(true, Search.kindAsked("אילו אירועים יש לי מחר"))
        assertEquals(false, Search.kindAsked("משימות לשבוע הזה"))
        assertEquals(null, Search.kindAsked("מתי החתונה של יעל"))
        assertEquals(null, Search.kindAsked("משימות ואירועים מחר"))
    }

    @Test
    fun aQuestionFindsByWhomWhenAndWhat() {
        val n = now.toInstant().toEpochMilli()
        // Days: the 23rd to the 24th.
        assertEquals(listOf(wedding), Search.find(items, Search.Query(from = LocalDate.of(2026, 10, 23), to = LocalDate.of(2026, 10, 24)), n, zone))
        // Someone: whose it is, or named in it.
        assertEquals(listOf(call, wedding), Search.find(items, Search.Query(people = listOf("רונית")), n, zone))
        assertEquals(listOf(dentist), Search.find(items, Search.Query(people = listOf("נועה")), n, zone))
        // Words only: any of them, the most first.
        assertEquals(listOf(dentist), Search.find(items, Search.Query(words = listOf("רופא שיניים", "שיניים", "תור")), n, zone))
        assertEquals(listOf(wedding, gift), Search.find(items, Search.Query(words = listOf("חתונה")), n, zone))
        // Events only.
        assertEquals(listOf(wedding), Search.find(items, Search.Query(words = listOf("חתונה"), event = true), n, zone))
        assertEquals(emptyList<People.Item>(), Search.find(items, Search.Query(), n, zone))
    }

    @Test
    fun thePromptHasTheDaysToCopy() {
        val (_, user) = Search.prompt("מה יש לי מחר?", now, listOf("רונית" to "אשתי"))
        assertTrue(user.contains("מחר [2026-10-21]"))
        assertTrue(user.contains("השבוע: 2026-10-18 עד 2026-10-24"))
        assertTrue(user.contains("סוף השבוע: 2026-10-23 עד 2026-10-24"))
        assertTrue(user.contains("השבוע הבא: 2026-10-25 עד 2026-10-31"))
        assertTrue(user.contains("רונית (אשתי)"))
    }
}

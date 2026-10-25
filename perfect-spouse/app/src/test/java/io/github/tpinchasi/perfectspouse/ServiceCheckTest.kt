package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Test

/** A service's reminders, asked about once more (ServiceTasks). */
class ServiceCheckTest {
    private val at = 1_800_000_000_000L

    @Test
    fun eventsAndWhatsForThemArentAsked() {
        val tasks = listOf(
            ParsedTask("", "תור לשיננית", at, timed = true, event = true),
            ParsedTask("אני", "לא לאכול שעתיים לפני התור", at, timed = true),
            ParsedTask("", "שהייה בירושלים", at + 1, event = true),
            // On the stay's day, without a time: a button's, asked about.
            ParsedTask("אני", "לשלוח הזמנה לאורחים", at + 1),
            ParsedTask("אני", "לנהל את ההזמנה באפליקציה"),
        )
        assertEquals(listOf("לשלוח הזמנה לאורחים", "לנהל את ההזמנה באפליקציה"), ServiceTasks.asked(tasks).map { it.what })
    }

    @Test
    fun theAnswersNos() {
        assertEquals(setOf(2, 3), ServiceTasks.refused("1: כן\n2: לא\n**3:** לא\nסתם שורה"))
        assertEquals(setOf(1), ServiceTasks.refused("1. לא  \n2) כן"))
        assertEquals(emptySet<Int>(), ServiceTasks.refused("לא ברור"))
    }

    @Test
    fun theQuestionHasTheMessageAndTheReminders() {
        val (_, user) = ServiceTasks.prompt(
            listOf("--- יום ראשון 2026-10-25 ---", "Google: [מייל] לא צריך לעשות שום דבר."),
            emptyList(),
            listOf(ParsedTask("אני", "לפנות ל-CodeSandbox")),
        )
        assertEquals(false, user.contains("---"))
        assertEquals(true, user.contains("Google: [מייל] לא צריך לעשות שום דבר.\n\nמה שנכתב ממנה כמשימות שלי:\n1. לפנות ל-CodeSandbox"))
        assertEquals(true, user.contains("האם ההודעה מבקשת ממני"))
    }

    @Test
    fun withAnEventItAsksWhatItNeeds() {
        val utc = java.time.ZoneOffset.UTC
        val stay = java.time.Instant.parse("2026-12-31T09:00:00Z").toEpochMilli()
        val (_, user) = ServiceTasks.prompt(
            listOf("Airbnb: [מייל] ההזמנה שלך אושרה"),
            listOf(ParsedTask("", "שהייה בירושלים", stay, event = true)),
            listOf(ParsedTask("אני", "לשלוח הזמנה לאורחים")),
            utc,
        )
        assertEquals(true, user.contains("האירועים בה:\n- שהייה בירושלים, 2026-12-31\n\nמה שנכתב ממנה כמשימות שלי:\n1. לשלוח הזמנה לאורחים"))
        assertEquals(true, user.contains("האם היא נחוצה לאירוע"))
    }
}

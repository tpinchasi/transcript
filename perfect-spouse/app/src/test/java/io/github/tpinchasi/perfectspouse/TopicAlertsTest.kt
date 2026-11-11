package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "התראות על נושאים" (TopicAlerts) beside "משימות ואירועים" (ContactProfile.noTasks, noTopicAlerts, topics). */
class TopicAlertsTest {
    private val lines = listOf(
        "--- יום רביעי 2026-11-05 ---",
        "אני: ראית סנדיסק? 880",
        "תומר עקירב: וואו מטורף",
        "תומר עקירב: 800 לדעתי זה רף תחתון",
        "אני: מה עם טל?",
    )

    @Test
    fun eachMessageUnderEachOfItsTopics() {
        val asked = mutableListOf<String>()
        // The model's numbers: messages 1 and 3 are about stocks, 1 about SanDisk too: under both.
        val found = TopicAlerts.look(listOf("מניות", "SanDisk"), "עם תומר עקירב", lines, { t -> if (t == "SanDisk") listOf("אני: מה עם טל?") else emptyList() }) { _, user ->
            asked += user
            if ("\"מניות\"" in user) "1, 3" else "1"
        }
        assertEquals(
            listOf("מניות" to "אני: ראית סנדיסק? 880", "מניות" to "תומר עקירב: 800 לדעתי זה רף תחתון", "SanDisk" to "אני: ראית סנדיסק? 880"),
            found,
        )
        // The day's line isn't numbered; what a topic isn't is given with it.
        assertTrue(asked[0].contains("1. אני: ראית סנדיסק? 880") && asked[0].contains("--- יום רביעי"))
        assertFalse(asked[0].contains("אינן בנושא"))
        assertTrue(asked[1].contains("הודעות כמו אלה אינן בנושא הזה:\n- אני: מה עם טל?"))
        // "0": none.
        assertEquals(emptyList<Pair<String, String>>(), TopicAlerts.look(listOf("מניות"), "", lines, { emptyList() }) { _, _ -> "0" })
    }

    @Test
    fun onlyWhatTheyWrote() {
        assertEquals(listOf("מניות" to "תומר עקירב: 800"), TopicAlerts.theirs(listOf("מניות" to "אני: ראית סנדיסק?", "מניות" to "תומר עקירב: 800")))
    }

    @Test
    fun topicsOfferedAreShortLines() {
        assertEquals(
            listOf("מניות", "האלגוריתם", "IFocus", "החיבור לשרת"),
            TopicAlerts.parseSuggested("- מניות\n2. האלגוריתם\n* תומר עקירב: IFocus\nהחיבור לשרת.\nנושא ארוך מדי שיש בו הרבה יותר מדי מילים\n\nמניות"),
        )
    }

    @Test
    fun alertsOffUntilTurnedOnAndWritten() {
        assertFalse(ContactProfile().alertsOn)
        assertFalse(ContactProfile(alertOn = true).alertsOn)
        assertFalse(ContactProfile(alertAbout = "מניות").alertsOn)
        val p = ContactProfile(alertOn = true, alertAbout = "מניות, SanDisk")
        assertTrue(p.alertsOn && !p.noReminders)
        // Tasks off, events kept: still read for them; both off: not.
        assertFalse(p.copy(noTasks = true).noReminders)
        assertTrue(p.copy(noTasks = true, noEvents = true).let { it.alertsOn && it.noReminders })
        for (q in listOf(p, p.copy(noTasks = true), p.copy(noEvents = true), p.copy(events = "ביקורים", tasks = "")))
            assertEquals(q, Profiles.parse(Profiles.json(q)))
        // Under their name.
        assertEquals("בלי משימות · התראות: מניות, SanDisk", io.github.tpinchasi.perfectspouse.ui.alertsBadge(p.copy(noTasks = true)))
        assertEquals(null, io.github.tpinchasi.perfectspouse.ui.alertsBadge(ContactProfile(events = "ביקורים")))
    }

    @Test
    fun eachKindAskedAboutItsOwnWords() {
        val event = ParsedTask("", "ביקור אצל סבתא", 1L, event = true)
        val task = ParsedTask("אני", "להביא יין", null)
        val p = ContactProfile(events = "ביקורים ואירועים משפחתיים", tasks = Kinds.ALL)
        assertEquals("ביקורים ואירועים משפחתיים", p.wanted(event))
        // "הכול" or nothing written: not asked.
        assertEquals(null, p.wanted(task))
        assertEquals(null, ContactProfile().wanted(event))
        assertTrue(p.keepsKind(task) && !p.copy(noEvents = true).keepsKind(event))
        val q = Wanted.question(task, "רק מה שצריך לקנות", "תומר")
        assertTrue(q.contains("רק משימות כאלה: \"רק מה שצריך לקנות\"") && q.contains("משימה שבעל הטלפון צריך לעשות: \"להביא יין\""))
        assertTrue(Wanted.question(event, "ביקורים", "תומר").contains("אירוע: \"ביקור אצל סבתא\""))
        // Who they are, and a group's for everyone said as the user's too.
        assertTrue(Wanted.question(event, "ביקורים", "תומר", "אמא שלי").contains("לשמור מהשיחות וההודעות עם אמא שלי רק אירועים"))
        assertTrue(Wanted.question(ParsedTask(Chats.EVERYONE, "להביא כובע", 1L), "ציוד", "תומר").contains("שכל אחד צריך לעשות, גם בעל הטלפון"))
        assertEquals("אשתי", Wanted.with(ContactProfile(about = "אשתי. עובדת בהייטק")))
        // What summaries lean on: what's written for each kind that's on.
        assertEquals("ביקורים ואירועים משפחתיים", p.summaryFocus)
        assertEquals("", p.copy(noEvents = true).summaryFocus)
    }

    @Test
    fun eachAlertAtItsOwnMessage() {
        val at = { s: String -> java.time.LocalDateTime.parse(s).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
        val messages = listOf(
            ChatMessage(at("2026-11-05T16:00"), "דני", "SanDisk ב-880, נכנסים?"),
            ChatMessage(at("2026-11-05T17:10"), "דני", "טוב, נדבר"),
        )
        assertEquals(at("2026-11-05T16:00"), TopicAlerts.timeOf("דני: SanDisk ב-880, נכנסים?", messages))
        assertEquals(null, TopicAlerts.timeOf("דני: משהו אחר", messages))
    }
}

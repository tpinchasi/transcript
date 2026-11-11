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
    fun allOnByDefaultEachOffOnItsOwn() {
        val p = ContactProfile(topics = listOf("מניות", "SanDisk"))
        // All on: events, tasks, and the topics' alerts.
        assertTrue(p.alertsOn && !p.noReminders)
        // No topic yet: nothing to alert of, tasks as ever.
        assertFalse(ContactProfile().alertsOn)
        assertFalse(ContactProfile().custom)
        assertFalse(p.copy(noTopicAlerts = true).alertsOn)
        // Tasks off, events kept: still read for them; both off: not.
        assertFalse(p.copy(noTasks = true).noReminders)
        assertTrue(p.copy(noTasks = true, noEvents = true).let { it.alertsOn && it.noReminders })
        // Kept as chosen, through Profiles.load's forcing of "what to show".
        for (q in listOf(p.copy(noTasks = true), p.copy(noTopicAlerts = true), p.copy(noEvents = true), p.copy(onlyMine = true), p.copy(noNewAlerts = true)))
            assertEquals(q, Profiles.parse(Profiles.json(q)))
        // Said: what's off, and what's alerted of.
        val alertsOnly = Kinds.outcome(p.copy(noTasks = true, noEvents = true), group = false, notifySummaries = true).toMap()
        assertEquals("בלי משימות ואירועים", alertsOnly[Kinds.Line.REMINDERS])
        assertEquals("התראה קופצת כשמדברים על: ״מניות״, ״SanDisk״", alertsOnly[Kinds.Line.NOTIFY])
        assertTrue(Kinds.outcome(p, false, true).toMap()[Kinds.Line.NOTIFY]!!.startsWith("התראה על משימות ואירועים חדשים; התראה קופצת"))
        assertEquals("בלי התראות", Kinds.outcome(ContactProfile(noTasks = true, noEvents = true), false, true).toMap()[Kinds.Line.NOTIFY])
        val eventsOnly = Kinds.outcome(ContactProfile(noTasks = true), false, true).toMap()
        assertEquals("רק אירועים, בלי משימות", eventsOnly[Kinds.Line.REMINDERS])
        assertEquals("התראה על אירועים חדשים", eventsOnly[Kinds.Line.NOTIFY])
        assertEquals("בלי התראות", Kinds.outcome(ContactProfile(noNewAlerts = true), false, true).toMap()[Kinds.Line.NOTIFY])
        assertEquals("תזכורת רק על מה שעליך לעשות; בלי אירועים", Kinds.outcome(ContactProfile(onlyMine = true, noEvents = true), false, true).toMap()[Kinds.Line.REMINDERS])
    }

    @Test
    fun whichEventsAndWhichTasks() {
        val event = ParsedTask("", "חתונה", 1L, event = true)
        val mine = ParsedTask("אני", "להביא יין", null)
        val theirs = ParsedTask("דני", "להזמין מקום", null)
        val everyones = ParsedTask(Chats.EVERYONE, "לשלם לוועד", 1L)
        val all = listOf(event, mine, theirs, everyones)
        fun kept(p: ContactProfile) = all.filter { p.keeps(it, "תומר") }
        assertEquals(all, kept(ContactProfile()))
        assertEquals(listOf(mine, theirs, everyones), kept(ContactProfile(noEvents = true)))
        assertEquals(listOf(event), kept(ContactProfile(noTasks = true)))
        assertEquals(listOf(event, mine, everyones), kept(ContactProfile(onlyMine = true)))
        // Before who's to do it is known: by kind alone.
        assertEquals(listOf(event, mine, theirs, everyones), all.filter(ContactProfile(onlyMine = true)::keepsKind))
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

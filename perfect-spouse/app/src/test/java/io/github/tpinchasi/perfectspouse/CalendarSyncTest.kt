package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarSyncTest {
    private val now = 1_800_000_000_000L
    private val day = 24 * 3600_000L
    private fun event(id: Long, what: String, at: Long, done: Boolean = false, cancelled: Boolean = false) =
        ChatTask("", what, 0, 0, done = done, id = id, at = at, cancelled = cancelled)

    /** Added if the person's events go into a calendar: events on, not long past, not deleted there by the user;
     *  and the user's tasks with a day (UX review round 3, 27.10.2026), not others' nor ones without a day. */
    @Test
    fun whatIsAdded() {
        val tasks = listOf(
            event(1, "טיול שנתי", now + 3 * day),
            event(2, "אסיפת הורים", now - 3 * day),
            event(3, "יום הולדת", now + day, cancelled = true),
            event(4, "חתונה", now + 9 * day),
            ChatTask("אני", "להחזיר טופס", 0, 0, id = 5, due = now + day),
            ChatTask("דנה", "להביא עוגה", 0, 0, id = 6, due = now + day),
            ChatTask("אני", "לקנות מתנה", 0, 0, id = 7),
        )
        val p = CalendarSync.plan("הורי הכיתה", tasks, emptyMap(), gone = setOf("הורי הכיתה\n4"), auto = true, now = now) { it.who == "אני" }
        assertEquals(listOf(1L, 5L), p.add.map { it.id })
        assertTrue(CalendarSync.plan("הורי הכיתה", tasks, emptyMap(), emptySet(), auto = false, now = now).add.isEmpty())
    }

    /** What was added follows: moved or renamed, it's changed; cancelled, done or gone from the app, deleted — also with the person turned off. */
    @Test
    fun whatFollows() {
        val moved = event(1, "טיול שנתי", now + 4 * day)
        val same = event(2, "חתונה", now + 9 * day)
        val cancelled = event(3, "יום הולדת", now + day, cancelled = true)
        fun link(t: ChatTask, e: Long, at: Long = t.at!!) = CalendarSync.Link(e, 7, CalendarSync.signature(t.copy(at = at)))
        val links = mapOf(
            "אמא\n1" to link(moved, 101, at = now + 3 * day),
            "אמא\n2" to link(same, 102),
            "אמא\n3" to link(cancelled.copy(cancelled = false), 103),
            "אמא\n9" to CalendarSync.Link(109, 7, "נמחק|0|false"),
            "אבא\n1" to CalendarSync.Link(201, 7, "x"),
        )
        val p = CalendarSync.plan("אמא", listOf(moved, same, cancelled), links, emptySet(), auto = false, now = now)
        assertTrue(p.add.isEmpty())
        assertEquals(listOf(1L to 101L), p.change.map { it.first.id to it.second.event })
        assertEquals(setOf(103L, 109L), p.delete.map { it.second.event }.toSet())
    }

    @Test
    fun keptWithTheProfile() {
        val p = ContactProfile(relationship = "הורי הכיתה", calendar = 12)
        assertEquals(12L, Profiles.parse(Profiles.json(p))?.calendar)
        assertEquals(null, Profiles.parse(Profiles.json(p.copy(calendar = null)))?.calendar)
        assertEquals(
            Kinds.Line.CALENDAR to "אירועים נכנסים גם ליומן שבחרת",
            Kinds.outcome(p, group = true, notifySummaries = true).last(),
        )
    }
}

class DuplicateSummaryTest {
    /** A chat saved with two summaries of the same messages (asked for twice) keeps the later one: two crashed the person's page (18.10.2026). */
    @Test
    fun keptOnce() {
        val a = ChatSummary("ראשון", "m", 1, 1, from = 100, to = 200, messages = 5)
        val b = a.copy(text = "שני")
        val other = a.copy(text = "אחר", from = 300, to = 400)
        val chat = Chat("חיים שלי", summaries = listOf(a, b, other))
        val back = Chat.fromJson(chat.toJson())
        assertEquals(listOf("שני", "אחר"), back.summaries.map { it.text })
    }
}

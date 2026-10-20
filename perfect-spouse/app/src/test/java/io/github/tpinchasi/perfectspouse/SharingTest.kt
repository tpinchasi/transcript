package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sharing with groups (19.10.2026): a sheet's rows, merged three-way. */
class SharingTest {
    private fun row(id: String, what: String = "לקנות חלב", done: Boolean = false, deleted: Boolean = false, by: String = "") =
        SharedRow(id, SharedRow.TASK, what = what, done = done, deleted = deleted, by = by)

    @Test
    fun aRowGoesAndComesBackWhole() {
        val r = SharedRow("ab-t1", SharedRow.EVENT, "", "רופא שיניים", at = 1_800_000_000_000, timed = true, due = null, done = false, by = "תומר", updated = 5, deleted = false)
        assertEquals(r, SharedRow.of(r.cells()))
        val item = SharedRow("ab-s2", SharedRow.ITEM, SharedRow.SHOPPING, "חלב 3%", done = true)
        assertEquals(item, SharedRow.of(item.cells()))
        // Not ours (a header, an empty row, someone's note): skipped.
        assertNull(SharedRow.of(SharedSheets.HEADER))
        assertNull(SharedRow.of(listOf("", "task")))
        assertNull(SharedRow.of(listOf("x", "note", "", "שלום")))
    }

    @Test
    fun newOnEitherSideGoesToTheOther() {
        val p = Sharing.plan(mapOf("a" to row("a")), mapOf("b" to (2 to row("b", "לחם"))), emptyMap(), now = 9)
        assertEquals(listOf("a"), p.append.map { it.id })
        assertEquals(9L, p.append.single().updated)
        assertEquals(listOf("b"), p.createHere.map { it.id })
        assertEquals(setOf("a", "b"), p.base.keys)
    }

    @Test
    fun theSideThatChangedWins() {
        val base = mapOf("a" to row("a").hash, "b" to row("b").hash)
        val p = Sharing.plan(
            local = mapOf("a" to row("a", "לקנות חלב ולחם"), "b" to row("b")),
            remote = mapOf("a" to (2 to row("a", by = "תומר")), "b" to (3 to row("b", done = true))),
            base = base, now = 9,
        )
        // Changed here: written there, keeping who added it.
        assertEquals(listOf(2 to "לקנות חלב ולחם"), p.update.map { it.first to it.second.what })
        assertEquals("תומר", p.update.single().second.by)
        // Done there: done here.
        assertEquals(listOf("b"), p.updateHere.map { it.id })
        assertTrue(p.updateHere.single().done)
    }

    @Test
    fun bothChangedTheSheetsButDoneStaysDone() {
        val base = mapOf("a" to row("a").hash)
        val p = Sharing.plan(mapOf("a" to row("a", "חלב", done = true)), mapOf("a" to (2 to row("a", "חלב ולחם"))), base, now = 9)
        val here = p.updateHere.single()
        assertEquals("חלב ולחם", here.what)
        assertTrue(here.done)
        assertTrue(p.update.single().second.done)
    }

    @Test
    fun deletedAnywhereIsDeletedEverywhere() {
        val base = mapOf("a" to row("a").hash, "b" to row("b").hash)
        val p = Sharing.plan(
            local = mapOf("b" to row("b")),
            remote = mapOf("a" to (2 to row("a")), "b" to (3 to row("b", deleted = true))),
            base = base, now = 9,
        )
        // Gone here since the last sync (deleted, or no longer shared): marked deleted there.
        assertEquals(listOf(2), p.update.map { it.first })
        assertTrue(p.update.single().second.deleted)
        // Deleted there: deleted here.
        assertEquals(listOf("b"), p.deleteHere)
        assertTrue(p.base.isEmpty())
    }

    @Test
    fun theSameNeedsNothing() {
        val p = Sharing.plan(mapOf("a" to row("a")), mapOf("a" to (2 to row("a", by = "רונית"))), mapOf("a" to row("a").hash), now = 9)
        assertTrue(p.append.isEmpty() && p.update.isEmpty() && p.createHere.isEmpty() && p.updateHere.isEmpty() && p.deleteHere.isEmpty())
    }

    @Test
    fun anInvitationFromItsLink() {
        val id = "1AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-xyz"
        val link = Sharing.inviteLink(id, "הבית", "תומר")
        val i = Sharing.invite("הוזמנת לרשימה המשותפת ״הבית״ ב-IFocus: $link")!!
        assertEquals(id, i.id)
        assertEquals("הבית", i.name)
        assertEquals("תומר", i.from)
        assertNull(Sharing.invite("https://tpinchasi.github.io/privacy.html"))
    }

    @Test
    fun theRuleTakesWhatItSays() {
        val reply = "פריט 1: כן\n**פריט 2:** לא\nפריט 3 : כן.\nפריט 9: כן\nפריט 4: לא, זה אישי"
        assertEquals(setOf(0, 2), Sharing.parseRule(reply, items = 4))
        val (_, user) = Sharing.rulePrompt("הילדים", listOf("לקנות ציוד לגן"))
        assertTrue(user.contains("הכלל של הקבוצה: \"הילדים\""))
        assertTrue(user.contains("1. לקנות ציוד לגן"))
    }

    @Test
    fun sharedBySaying() {
        val groups = listOf(Sharing.Group("x", "הבית", true), Sharing.Group("y", "משפחה מורחבת", false))
        val (g, rest) = Sharing.said("לקנות חלב ולחם, ושתף עם הבית", groups)!!
        assertEquals("x", g.id)
        assertEquals("לקנות חלב ולחם", rest)
        assertEquals("y", Sharing.said("תשתף עם המשפחה: ארוחת שישי אצל סבתא", groups)!!.first.id)
        assertNull(Sharing.said("לקנות חלב ולחם", groups))
        assertNull(Sharing.said("שתף עם העבודה", groups))
    }

    @Test
    fun googlesReasonIsShown() {
        val off = Sharing.reason(GoogleSheets.NotAllowed("Google Drive API has not been used in project 123 before or it is disabled."))
        assertTrue(off, off.contains("Google Drive עוד לא מופעל") && off.contains("project 123"))
        assertTrue(Sharing.reason(GoogleSheets.NotAllowed("Request had insufficient authentication scopes.")).contains("לסמן גם את Drive"))
        assertEquals("Google סירב: File not found: x.", Sharing.reason(GoogleSheets.NotAllowed("File not found: x.")))
        assertTrue(Sharing.reason(java.net.UnknownHostException("www.googleapis.com")).startsWith("אין חיבור"))
        assertTrue(Sharing.reason(java.io.IOException("HTTP 500")).contains("HTTP 500"))
    }

    @Test
    fun ruleIsCheckedAgainstWhatIsOpen() {
        val now = 1_800_000_000_000L
        val open = ChatTask("אני", "לקנות מתנה לנועה", 0, 0, id = 1)
        val done = ChatTask("אני", "לשלם לוועד", 0, 0, done = true, id = 2)
        val coming = ChatTask("", "מסיבת סוף סתיו", 0, 0, at = now + 86_400_000L, timed = true, id = 3)
        val over = ChatTask("", "אסיפת הורים", 0, 0, at = now - 2 * 3600_000L, timed = true, id = 4)
        val cancelled = ChatTask("", "חוג שחייה", 0, 0, at = now + 3600_000L, cancelled = true, id = 5)
        val chats = listOf(
            Chat("הורי כיתה ג׳2", tasks = listOf(open, done, coming, over, cancelled)),
            Chat("הבית · משותף", tasks = listOf(ChatTask("", "משהו מהקבוצה", 0, 0, id = 6))),
        )
        val picked = Sharing.candidates(chats, now)
        assertEquals(listOf(1L, 3L), picked.map { it.second.id })
        assertTrue(picked.all { it.first == "הורי כיתה ג׳2" })
        val d = Sharing.describe("הורי כיתה ג׳2", ChatTask("כולם", "להביא כובע", 0, 0, id = 7))
        assertEquals("כולם: להביא כובע — מהורי כיתה ג׳2", d)
    }

    @Test
    fun anInviteNeedsAGoogleAddress() {
        assertTrue(Sharing.isEmail("michal.cohen@gmail.com"))
        assertTrue(Sharing.isEmail("  a.b@example.co.il "))
        assertTrue(!Sharing.isEmail("michal"))
        assertTrue(!Sharing.isEmail("michal@gmail"))
        assertTrue(!Sharing.isEmail("a b@gmail.com"))
        // Kept with the person.
        val p = ContactProfile(relationship = "אשתי", email = "michal.cohen@gmail.com")
        assertEquals("michal.cohen@gmail.com", Profiles.parse(Profiles.json(p))!!.email)
        assertTrue(!ContactProfile(email = "x@gmail.com").isEmpty)
    }
}

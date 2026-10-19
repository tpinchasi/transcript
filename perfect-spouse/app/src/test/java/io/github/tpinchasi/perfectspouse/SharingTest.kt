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
        val reply = "פריט 1: 1\n**פריט 2:** אין\nפריט 3: 1, 2\nפריט 9: 1\nפריט 4: 7"
        assertEquals(mapOf(0 to listOf(0), 2 to listOf(0, 1)), Sharing.parseAssign(reply, items = 4, groups = 2))
        val (_, user) = Sharing.assignPrompt(listOf(Sharing.Group("x", "הבית", true, rule = "הילדים")), listOf("לקנות ציוד לגן"))
        assertTrue(user.contains("1. הבית: הילדים"))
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
}

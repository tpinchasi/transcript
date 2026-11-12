package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundedTest {
    private fun task(what: String, event: Boolean = false) = ParsedTask("אני", what, null, event = event)

    /** The S25's, 11.11.2026: her shopping list, as the summary read it, made two of the summary's own. */
    @Test
    fun madeUpFromAList() {
        val read = Grounded.stems(
            "השיחה עם חיים שלי (אשתי).\n--- יום רביעי 2026-11-11 ---\nחיים שלי: את באה לאכול?\n" +
                "חיים שלי: [רשימת קניות: 30 פריטים — כבר ברשימת הקניות]",
        )!!
        assertTrue(Grounded.madeUp(task("להכין צלעות לארוחת הערב"), read))
        assertTrue(Grounded.madeUp(task("לקנות ירקות בסוקולוב"), read))
        // One of its words was read: kept ("רשימת", "פריטים").
        assertFalse(Grounded.madeUp(task("להשלים את רשימת הקניות של 30 פריטים"), read))
    }

    /** One word of it in the messages, in another form, keeps it: "לרופא" / "רופא", "הארנונה" / "ארנונה". */
    @Test
    fun oneWordKeepsIt() {
        val read = Grounded.stems("חיים שלי: אל תשכח לשלם את הארנונה\nחיים שלי: וגם להזמין תור לרופא שיניים לעופרי")!!
        assertFalse(Grounded.madeUp(task("לשלם ארנונה"), read))
        assertFalse(Grounded.madeUp(task("לקבוע תור אצל רופא השיניים"), read))
        assertFalse(Grounded.madeUp(task("תור לרופא שיניים", event = true), read))
        // Words of two letters and numbers alone aren't checked.
        assertFalse(Grounded.madeUp(task("20 ש\"ח"), read))
    }

    /** An English chat's summary is in Hebrew: not checked. */
    @Test
    fun notHebrew() {
        assertNull(Grounded.stems("Dana: please call the plumber tomorrow, the kitchen tap is leaking\nאני: ok"))
    }
}

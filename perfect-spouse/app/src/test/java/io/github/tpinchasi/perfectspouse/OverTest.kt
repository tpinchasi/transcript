package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class OverTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun at(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 11, d, h, m, 0, 0, zone).toInstant().toEpochMilli()

    /** The S25's: a call of 5.11 transcribed on 11.11 made an event on 5.11. */
    @Test
    fun aDayGoneBy() {
        val now = at(11, 18, 37)
        assertTrue(Over.over(ParsedTask("", "פגישה משפחתית עם הילדים", at(5, 9), event = true), now, zone))
        // Today's, of a day only: tonight's is still on.
        assertFalse(Over.over(ParsedTask("", "ארוחת ערב אצל ההורים", at(11, 9), event = true), now, zone))
        // At an hour: an hour after it, over.
        assertTrue(Over.over(ParsedTask("", "פגישה", at(11, 16), timed = true, event = true), now, zone))
        assertFalse(Over.over(ParsedTask("", "פגישה", at(11, 18), timed = true, event = true), now, zone))
        // Undated, or a task (one late is still to do): never.
        assertFalse(Over.over(ParsedTask("", "יום הולדת", null, event = true), now, zone))
        assertFalse(Over.over(ParsedTask("אני", "לשלם ארנונה", at(5, 9)), now, zone))
    }
}

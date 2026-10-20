package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Test

class EndOfSpeechTest {
    /** When it says to stop, in ms from the start (100ms pieces); -1 never. */
    private fun stopsAt(levels: List<Float>): Int {
        val e = EndOfSpeech()
        levels.forEachIndexed { i, l -> if (e.heard(l, 100)) return (i + 1) * 100 }
        return -1
    }

    @Test
    fun stopsOnceTheUserIsQuiet() {
        val room = List(10) { 0.03f }
        val talk = List(20) { 0.4f }
        // A second and a half of quiet after speaking: stop.
        assertEquals(4500, stopsAt(room + talk + List(30) { 0.04f }))
        // A short pause inside a sentence doesn't.
        assertEquals(-1, stopsAt(room + talk + List(8) { 0.04f } + talk + List(10) { 0.04f }))
        // Nothing said yet: waits.
        assertEquals(-1, stopsAt(List(100) { 0.03f }))
        // A loud room: speaking is measured against it.
        assertEquals(-1, stopsAt(List(10) { 0.15f } + List(30) { 0.2f }))
    }
}

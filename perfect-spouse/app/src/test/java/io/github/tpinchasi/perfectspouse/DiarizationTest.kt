package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiarizationTest {
    // Voiceprints by where the speech is: A's turns start before 1000s, B's after.
    private val a = floatArrayOf(1f, 0f, 0f)
    private val a2 = floatArrayOf(0.9f, 0.3f, 0f) // A's voice, a little different (0.95 alike)
    private val b = floatArrayOf(0.2f, 0f, 1f) // unlike A (0.2)

    private fun voices(vararg byStart: Pair<Double, FloatArray>): (FloatArray) -> FloatArray? = { ranges ->
        byStart.lastOrNull { ranges[0] >= it.first }?.second
    }

    private fun speakers(turns: List<Turn>) = turns.map { it.speaker }.distinct().size

    @Test
    fun twoVoicesAndTheirOverlapsBecomeTwoSpeakers() {
        val turns = listOf(
            Turn(0.0, 20.0, 0), Turn(30.0, 50.0, 0), // A
            Turn(1000.0, 1015.0, 3), Turn(1020.0, 1040.0, 3), // B
            Turn(19.5, 20.2, 1), Turn(1014.6, 1015.3, 2), // both at once: too short for a voiceprint
        )
        val r = Diarization.join(turns, 2, voices(0.0 to a, 1000.0 to b))!!
        assertEquals(2, speakers(r))
        assertEquals(4, r.size)
        assertEquals(r[0].speaker, r[1].speaker)
        assertEquals(r[2].speaker, r[3].speaker)
    }

    @Test
    fun oneVoiceSplitInGroupsIsJoined() {
        val turns = listOf(Turn(0.0, 20.0, 0), Turn(500.0, 520.0, 5), Turn(2000.0, 2020.0, 7))
        val r = Diarization.join(turns, 2, voices(0.0 to a, 500.0 to a2, 2000.0 to a))!!
        assertEquals(1, speakers(r))
    }

    @Test
    fun moreGroupsThanWantedJoinTheClosest() {
        val turns = listOf(
            Turn(0.0, 30.0, 0), Turn(500.0, 510.0, 1), // A, twice
            Turn(1000.0, 1030.0, 2), Turn(1500.0, 1505.0, 4), // B, twice
        )
        val r = Diarization.join(turns, 2, voices(0.0 to a, 500.0 to a2, 1000.0 to b, 1500.0 to b))!!
        assertEquals(2, speakers(r))
        assertEquals(r[0].speaker, r[1].speaker)
        assertEquals(r[2].speaker, r[3].speaker)
    }

    @Test
    fun twoUnlikeVoicesStayTwo() {
        val r = Diarization.join(listOf(Turn(0.0, 10.0, 0), Turn(1000.0, 1010.0, 1)), 2, voices(0.0 to a, 1000.0 to b))!!
        assertEquals(2, speakers(r))
    }

    @Test
    fun noVoiceprintAtAll() {
        assertNull(Diarization.join(listOf(Turn(0.0, 0.8, 0), Turn(1.0, 2.5, 1)), 2, voices(0.0 to a)))
    }
}

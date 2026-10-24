package io.github.tpinchasi.perfectspouse

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class CutCallsTest {
    private fun transcript(duration: Double, whole: Double?, timings: Timings? = null) = Transcript(
        language = "he", model = "m", duration = duration, speakers = emptyList(), warning = null,
        segments = listOf(Segment(0.0, 4.0, "שלום")), timings = timings, wholeDuration = whole,
    )

    @Test
    fun fiveMinutesByDefault() {
        assertEquals(5, Settings().callMinutes)
        assertEquals(300, Settings().callSeconds)
        assertEquals(0, Settings(callMinutes = 0).callSeconds)
    }

    @Test
    fun aCutCallKeepsItsWholeLength() {
        val t = transcript(300.0, 2520.0)
        assertTrue(t.cut)
        val back = Transcript.fromJson(JSONObject(t.toJson().toString()))
        assertEquals(2520.0, back.wholeDuration!!, 0.0)
        assertTrue(back.cut)
        // Transcripts from before: whole.
        val old = Transcript.fromJson(JSONObject(transcript(300.0, null).toJson().toString()))
        assertNull(old.wholeDuration)
        assertFalse(old.cut)
    }

    @Test
    fun theRestTakesAsLongAsTheStartDid() {
        // The start: 300 s of call in 60 s of work, so the 2220 s left take about 444 s.
        val t = transcript(300.0, 2520.0, Timings(1_000, 9_000, 50_000, 6, "", ""))
        assertEquals(444_000L, CutCalls.estimateMs(t))
        // Without timings: four times faster than the call.
        assertEquals(555_000L, CutCalls.estimateMs(transcript(300.0, 2520.0)))
        assertEquals(0L, CutCalls.estimateMs(transcript(300.0, null)))
    }

    /** Read only in part as it went (21.10.2026: 42 seconds as its first 8): its rest is offered as a cut call's. */
    @Test
    fun aCallReadOnlyInPart() {
        val part = CutCalls.withLength(transcript(8.3, null), 42_410)
        assertTrue(part.cut)
        assertEquals(42.41, part.wholeDuration!!, 0.001)
        assertEquals(34.11, CutCalls.rest(part), 0.001)
        // All of it, give or take the encoder's start: as it was.
        assertFalse(CutCalls.withLength(transcript(42.3, null), 42_410).cut)
        // Cut at the limit already: its own length.
        assertEquals(2520.0, CutCalls.withLength(transcript(300.0, 2520.0), 2_519_000).wholeDuration!!, 0.0)
        // A length unknown: as it was.
        assertFalse(CutCalls.withLength(transcript(8.3, null), 0).cut)
    }

    @Test
    fun aLongRestIsWarnedAbout() {
        assertTrue(CutCalls.long(transcript(300.0, 2520.0)))
        assertFalse(CutCalls.long(transcript(300.0, 900.0)))
        assertEquals(600.0, CutCalls.rest(transcript(300.0, 900.0)), 0.0)
    }

    @Test
    fun theSummaryKnowsTheCallWentOn() {
        val time = LocalDateTime.of(2026, 10, 19, 10, 0)
        val (cut, _) = Summarizer.callInput("דנה", time, transcript(300.0, 2520.0), true, "", "", emptyList())
        assertTrue(cut, cut.contains("משך 42:00 דקות"))
        assertTrue(cut, cut.contains("כאן רק 05:00 הדקות הראשונות שלה; השיחה נמשכה אחרי זה."))
        val (whole, _) = Summarizer.callInput("דנה", time, transcript(300.0, null), true, "", "", emptyList())
        assertTrue(whole, whole.contains("משך 05:00 דקות."))
        assertFalse(whole, whole.contains("נמשכה אחרי זה"))
    }

    @Test
    fun cutAtAPauseBeforeTheLimit() {
        val file = File.createTempFile("cut", ".pcm")
        try {
            PcmFile(file).use { pcm ->
                val rate = PcmFile.RATE
                // 6 minutes of "speech", with a pause 2 seconds before the 5-minute mark.
                val audio = FloatArray(360 * rate) { i -> if (i in (298 * rate)..(298 * rate + rate / 5)) 0f else if (i % 2 == 0) 0.5f else -0.5f }
                pcm.append(audio)
                val at = Pipeline.cutPoint(pcm, 300)
                assertNotNull(at)
                assertTrue("$at", at!! in (298 * rate)..(298 * rate + rate / 5))
                assertNull(Pipeline.cutPoint(pcm, 0))
                assertNull(Pipeline.cutPoint(pcm, 360))
            }
        } finally {
            file.delete()
        }
    }

    /** Short by failure (not by the limit): repaired by itself; cut at the limit, or within 2 seconds, or unknown length: not. */
    @Test
    fun repairWhatFailedOnly() {
        // The S25's 16-second call, read as its first 4 (24.10.2026).
        assertTrue(CutCalls.needsRepair(transcript(4.0, null), 15_744, 300))
        // Whole, give or take a second or two.
        assertFalse(CutCalls.needsRepair(transcript(14.5, null), 15_744, 300))
        // Cut at the limit on purpose: offered, not repaired.
        assertFalse(CutCalls.needsRepair(transcript(299.0, 2520.0), 2_520_000, 300))
        // A long call read only to 30s, with a 5-minute limit: short of the limit, repaired (up to it).
        assertTrue(CutCalls.needsRepair(transcript(30.0, null), 2_520_000, 300))
        // A long call read to the limit, though not marked cut: nothing to repair.
        assertFalse(CutCalls.needsRepair(transcript(299.5, null), 2_520_000, 300))
        // The length not known yet.
        assertFalse(CutCalls.needsRepair(transcript(4.0, null), 0, 300))
        // No limit: the whole call.
        assertTrue(CutCalls.needsRepair(transcript(299.5, null), 2_520_000, 0))
    }
}

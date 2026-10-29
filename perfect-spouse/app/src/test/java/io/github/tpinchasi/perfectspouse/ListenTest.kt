package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalTime

class ListenTest {
    @Test
    fun aSentenceOpeningWithTheNameIsForThem() {
        assertTrue(Listen.addressed("היי תומר, אני צריכה שתוריד את הזבל", "תומר"))
        assertTrue(Listen.addressed("תומר איפה אתה?", "תומר"))
        assertTrue(Listen.addressed("שלום תומר", "תומר"))
        assertTrue(Listen.addressed("אז תומר, אתה יכול להביא את המפתחות", "תומר"))
        // Heard so (29.10.2026).
        assertTrue(Listen.addressed("ותומר", "תומר"))
        // In a later sentence of the same stretch.
        assertTrue(Listen.addressed("אז מה שלומכם? תומר, תביא את המפתחות", "תומר"))
    }

    @Test
    fun theNameFurtherOnIsNot() {
        assertFalse(Listen.addressed("אמרתי לתומר שיביא את המפתחות", "תומר"))
        assertFalse(Listen.addressed("אני חושב שאני רוצה להגיד לכם שתומר צריך להביא", "תומר"))
        // The name misheard: the spotter's to catch, not the text's.
        assertFalse(Listen.addressed("הייתי אומר", "תומר"))
        assertFalse(Listen.addressed("שלום עומר", "תומר"))
        assertFalse(Listen.addressed("היי תומר", ""))
    }

    @Test
    fun theBestScoringSplit() {
        val p = Listen.Pieces(mapOf("▁ה" to -4f, "יי" to -6f, "▁הי" to -8.5f, "י" to -5f, "▁ת" to -5f, "ומר" to -6f, "ו" to -4f, "מ" to -4f, "ר" to -4f))
        assertEquals(listOf("▁ה", "יי", "▁ת", "ומר"), p.encode("היי תומר"))
        assertEquals(listOf("▁הי", "▁ת", "ומר"), p.encode("הי תומר"))
        // A letter it has no piece for: nothing.
        assertEquals(emptyList<String>(), p.encode("היי דנה"))
    }

    /** With the model's own bpe.model (LISTEN_BPE): as sentencepiece split them on the Mac. */
    @Test
    fun theModelsPieces() {
        val f = System.getenv("LISTEN_BPE")?.let(::File) ?: return
        val p = Listen.Pieces.read(f.readBytes())
        assertEquals("▁ה יי ▁ת ומר", p.encode("היי תומר").joinToString(" "))
        assertEquals("▁הי ▁ת ומר", p.encode("הי תומר").joinToString(" "))
        assertEquals("▁ה יי ▁לי דור", p.encode("היי לידור").joinToString(" "))
        assertEquals("▁ה יי ▁ע ומר", p.encode("היי עומר").joinToString(" "))
        assertEquals(
            "▁ה יי ▁ת ומר @היי_תומר\n▁הי ▁ת ומר @הי_תומר\n",
            Listen.keywords("תומר", p).lines().take(2).joinToString("\n") + "\n",
        )
    }

    @Test
    fun theHoursChosen() {
        val always = Settings()
        assertTrue(ListenService.withinHours(always, LocalTime.of(3, 0)))
        val evenings = Settings(listenFrom = 17 * 60, listenTo = 23 * 60)
        assertTrue(ListenService.withinHours(evenings, LocalTime.of(18, 0)))
        assertFalse(ListenService.withinHours(evenings, LocalTime.of(16, 59)))
        assertFalse(ListenService.withinHours(evenings, LocalTime.of(23, 0)))
        val nights = Settings(listenFrom = 22 * 60, listenTo = 7 * 60)
        assertTrue(ListenService.withinHours(nights, LocalTime.of(23, 30)))
        assertTrue(ListenService.withinHours(nights, LocalTime.of(6, 59)))
        assertFalse(ListenService.withinHours(nights, LocalTime.of(12, 0)))
    }
}

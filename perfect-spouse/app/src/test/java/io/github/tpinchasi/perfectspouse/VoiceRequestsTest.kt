package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class VoiceRequestsTest {
    private val now = ZonedDateTime.of(2026, 10, 30, 18, 30, 0, 0, ZoneId.of("Asia/Jerusalem"))

    private class Says(val p: Float, val reply: String) : Misheard.Asker {
        override fun ask(system: String, user: String, maxTokens: Int) = reply
        override fun yes(system: String, user: String) = p
    }

    @Test
    fun notARequestIsLeft() {
        assertNull(VoiceRequests.understand(Says(0.01f, ""), "עינת", "תומר", "תומר איפה אתה?", now))
    }

    @Test
    fun aRequestWithNoTimeSaidHasNone() {
        // The model dated it that day all the same (the emulator, 30.10.2026).
        val r = VoiceRequests.understand(Says(1f, "מה: להביא את המפתחות מהשולחן\nמתי: 2026-10-30"), "עינת", "תומר", "אז תומר, אתה יכול להביא את המפתחות מהשולחן בבקשה", now)
        assertNotNull(r)
        assertEquals("להביא את המפתחות מהשולחן", r!!.what)
        assertNull(r.due)
    }

    @Test
    fun aDaySaidStays() {
        val r = VoiceRequests.understand(Says(1f, "מה: לשלם את החשבון של החשמל\nמתי: 2026-11-05"), "עינת", "תומר", "היי תומר, אל תשכח לשלם את החשבון של החשמל עד יום חמישי", now)
        assertEquals(java.time.LocalDate.of(2026, 11, 5), java.time.Instant.ofEpochMilli(r!!.due!!).atZone(now.zone).toLocalDate())
    }
}

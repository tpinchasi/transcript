package io.github.tpinchasi.calltranscripts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsTest {
    private val s = Settings(autoContacts = mapOf("דנה כהן" to 0L, "050-123-4567" to 0L))

    @Test
    fun sameNameInCallsAndWhatsApp() {
        assertEquals("דנה כהן", s.contactFor("דנה כהן"))
        assertNull(s.contactFor("דנה"))
    }

    @Test
    fun numbersMatchHoweverWritten() {
        assertEquals("050-123-4567", s.contactFor("+972 50-123-4567"))
        assertEquals("050-123-4567", s.contactFor("0501234567"))
        assertNull(s.contactFor("+972 50-123-9999"))
    }
}

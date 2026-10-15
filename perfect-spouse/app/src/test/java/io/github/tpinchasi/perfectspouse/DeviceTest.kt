package io.github.tpinchasi.perfectspouse

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

/** Gently, only the work from before: on its thread, until something new comes. */
class DeviceTest {
    /** Three quarters of the cores for new work, a quarter for work from before: 6 and 2 of 8. */
    @Test
    fun shares() {
        val n = Device.cores()
        assertEquals((n / 4).coerceAtLeast(1), Device.gentleThreads())
        assertTrue(Device.threads() <= (n * 3 / 4).coerceAtLeast(1))
    }

    @After
    fun reset() {
        Device.gentleThread = null
    }

    @Test
    fun onlyTheWorkFromBefore() {
        Device.gentleThread = Thread.currentThread()
        assertEquals(minOf(6, Device.gentleThreads()), Device.limit(6))
        // A voice reminder meanwhile, on another thread: full speed.
        var other = 0
        thread { other = Device.limit(6) }.join()
        assertEquals(6, other)
        // Something new came (TranscribeService.hurry): the rest at full speed.
        Device.gentleThread = null
        assertEquals(6, Device.limit(6))
    }
}

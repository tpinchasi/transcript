package io.github.tpinchasi.perfectspouse

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

/** Gently, only the work from before: on its thread, until something new comes; and everything in power saving. */
class DeviceTest {
    /** Three quarters of the cores for whisper, half for the summary model, a quarter for work from before: 6, 4 and 2 of 8. */
    @Test
    fun shares() {
        val n = Device.cores()
        assertEquals((n / 4).coerceAtLeast(1), Device.gentleThreads())
        assertTrue(Device.threads() <= (n * 3 / 4).coerceAtLeast(1))
        assertTrue(Device.summaryThreads() <= (n / 2).coerceAtLeast(1))
        assertTrue(Device.summaryThreads() >= 1)
    }

    /** The voice button's threads leave out slow cores: none on the S25 Ultra, the S24's four at 1.96GHz. */
    @Test
    fun fastCores() {
        assertEquals(8, Device.fastCores(List(6) { 3_532_800L } + List(2) { 4_473_600L }))
        assertEquals(6, Device.fastCores(List(4) { 1_959_000L } + List(3) { 2_592_000L } + List(2) { 2_900_000L } + 3_207_000L))
        assertEquals(1, Device.fastCores(emptyList()))
    }

    private val mb = 1024L * 1024
    private val gb = 1024 * mb

    /** 9GB and more (the S25 Ultra reports 11.4): all the layers, however little is free. */
    @Test
    fun allLayersWithEnoughMemory() {
        assertNull(Device.layersToCopy(11_400 * mb, 3 * gb))
        assertNull(Device.layersToCopy(9 * gb, 100 * mb))
    }

    /** An 8GB phone (the S24 reports 7.5): 28 from 2.7GB free, none at 1.8GB, in proportion between. */
    @Test
    fun someLayersOnAnEightGigabytePhone() {
        val total = 7_400 * mb
        assertEquals(28, Device.layersToCopy(total, 2_770 * mb))  // the S24's 28-layer run started here
        assertEquals(28, Device.layersToCopy(total, 2_700 * mb))
        assertEquals(15, Device.layersToCopy(total, 2_283 * mb))  // the S24 at idle
        assertEquals(0, Device.layersToCopy(total, 1_800 * mb))
        assertEquals(0, Device.layersToCopy(total, 500 * mb))
        assertEquals(28, Device.layersToCopy(total, 6 * gb))
    }

    @After
    fun reset() {
        Device.gentleThread = null
        Device.saving = { false }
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

    /** In power saving, new work too gets a quarter of the cores, on any thread. */
    @Test
    fun powerSaving() {
        Device.saving = { true }
        assertEquals(minOf(6, Device.gentleThreads()), Device.limit(6))
        var other = 0
        thread { other = Device.limit(6) }.join()
        assertEquals(minOf(6, Device.gentleThreads()), other)
        Device.saving = { false }
        assertEquals(6, Device.limit(6))
    }
}

package io.github.tpinchasi.perfectspouse

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/** A phone with the models the app used until 15.10.2026 moves to the new ones (Models.replaced). */
class ModelsTest {
    private val dir = Files.createTempDirectory("models").toFile()
    private val old = File(dir, "gemma-4-E4B_q4_0-it.gguf")
    private val new = File(dir, Models.summaryModel.file)
    private val oldVision = File(dir, "gemma-4-E4B-it-mmproj.gguf")
    private val newVision = File(dir, Models.visionModel.file)

    /** Sparse: the right size without taking the space. */
    private fun file(f: File, bytes: Long) = RandomAccessFile(f, "rw").use { it.setLength(bytes) }

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun theOldModelIsUsedUntilTheNewOneIsIn() {
        file(old, 5_154_941_280)
        assertEquals(old, Models.inUse(dir, Models.summaryModel))
        assertTrue(Models.replacingIn(dir))
        Models.dropReplaced(dir)
        assertTrue(old.exists())
    }

    @Test
    fun aHalfDownloadedNewModelIsntUsedAndKeepsTheOld() {
        file(old, 5_154_941_280)
        file(File(dir, new.name + ".part"), Models.summaryModel.bytes)
        file(new, Models.summaryModel.bytes - 1)  // copied over USB, not finished
        assertEquals(old, Models.inUse(dir, Models.summaryModel))
        Models.dropReplaced(dir)
        assertTrue(old.exists())
    }

    @Test
    fun onceTheNewModelIsInTheOldOneIsDeleted() {
        file(old, 5_154_941_280)
        file(new, Models.summaryModel.bytes)
        assertEquals(new, Models.inUse(dir, Models.summaryModel))
        assertFalse(Models.replacingIn(dir))
        Models.dropReplaced(dir)
        assertFalse(old.exists())
        assertTrue(new.exists())
    }

    @Test
    fun aNewInstallHasNeitherAndReplacesNothing() {
        assertNull(Models.inUse(dir, Models.summaryModel))
        assertFalse(Models.replacingIn(dir))
        file(new, Models.summaryModel.bytes)
        assertEquals(new, Models.inUse(dir, Models.summaryModel))
    }

    @Test
    fun anIncompleteOldModelIsntUsed() {
        file(old, 1_000)
        assertNull(Models.inUse(dir, Models.summaryModel))
        assertFalse(Models.replacingIn(dir))
    }

    @Test
    fun thePicturesPartIsReplacedTheSameWay() {
        file(oldVision, 991_552_256)
        assertEquals(oldVision, Models.inUse(dir, Models.visionModel))
        assertTrue(Models.replacingIn(dir))
        file(newVision, Models.visionModel.bytes)
        assertEquals(newVision, Models.inUse(dir, Models.visionModel))
        Models.dropReplaced(dir)
        assertFalse(oldVision.exists())
    }

    @Test
    fun eachIsReplacedWhenItsOwnReplacementIsIn() {
        file(old, 5_154_941_280)
        file(oldVision, 991_552_256)
        file(new, Models.summaryModel.bytes)
        Models.dropReplaced(dir)
        assertFalse(old.exists())
        // The pictures part's replacement isn't in yet: the old one stays, and is still to be replaced.
        assertTrue(oldVision.exists())
        assertEquals(oldVision, Models.inUse(dir, Models.visionModel))
        assertTrue(Models.replacingIn(dir))
    }
}

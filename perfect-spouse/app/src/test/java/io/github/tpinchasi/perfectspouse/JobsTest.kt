package io.github.tpinchasi.perfectspouse

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** What's brought in from before (CatchUp) waits for everything else, and for its pause (Jobs.next). */
class JobsTest {
    @After
    fun clear() {
        Jobs.queue.value = emptyList()
        Jobs.chats.value = emptyList()
        Jobs.background.value = emptySet()
    }

    @Test
    fun backgroundWorkGoesLast() {
        Jobs.queue.value = listOf(1L, 2L, 3L)
        Jobs.background.value = setOf(1L, 2L)
        val older = Jobs.ChatJob("חיים שלי", since = 5, background = true)
        val now = Jobs.ChatJob("חיים שלי", auto = true)
        Jobs.chats.value = listOf(older, now)
        // A new call, then new messages; then what's from before, call recordings first.
        assertEquals(3L, Jobs.next { true })
        assertEquals(now, Jobs.next { true })
        assertEquals(1L, Jobs.next { true })
        assertEquals(2L, Jobs.next { true })
        assertEquals(older, Jobs.next { true })
        assertNull(Jobs.next { true })
    }

    @Test
    fun backgroundWorkWaitsForItsPause() {
        Jobs.queue.value = listOf(1L)
        Jobs.background.value = setOf(1L)
        assertSame(Jobs.WAIT, Jobs.next { false })
        assertEquals(listOf(1L), Jobs.queue.value)
        // A call that ends meanwhile doesn't wait.
        Jobs.queue.value = Jobs.queue.value + 9L
        assertEquals(9L, Jobs.next { false })
        assertEquals(1L, Jobs.next { true })
    }

    @Test
    fun theLiveCallComesFirst() {
        Jobs.queue.value = listOf(Jobs.LIVE_CALL, 4L)
        assertEquals(Jobs.LIVE_CALL, Jobs.next { false })
    }
}

package com.rusty.museecho.gadget

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The import copy queue (round-9 lightweighting, see [CopyQueue]). */
class CopyQueueTest {
    @Test
    fun enqueueDedupesByAbsolutePath() {
        val q = CopyQueue()
        assertTrue(q.enqueue(File("/frame/a.jpg")))
        assertFalse(q.enqueue(File("/frame/a.jpg")))
        assertTrue(q.enqueue(File("/frame/b.jpg")))
        assertEquals(2, q.size())
    }

    @Test
    fun drainIsFifoAndEmpties() {
        val q = CopyQueue()
        q.enqueue(File("/frame/a.jpg"))
        q.enqueue(File("/frame/b.jpg"))
        q.enqueue(File("/frame/c.jpg"))
        assertEquals(
            listOf("/frame/a.jpg", "/frame/b.jpg", "/frame/c.jpg"),
            q.drain().map { it.path },
        )
        assertEquals(0, q.size())
        assertTrue(q.drain().isEmpty())
        // A drained path may be enqueued again (a re-import).
        assertTrue(q.enqueue(File("/frame/a.jpg")))
    }
}

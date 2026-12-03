package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shared write coalescer (round-10 lightweighting): many
 * stores, ONE scheduled wakeup; the first schedule for a key
 * fixes its deadline; cancel drops a pending write; one store's
 * failing flush never stops the batch.
 */
class WriteCoalescerTest {
    /** A coalescer on a manual clock/scheduler: tasks are captured, never run on their own. */
    private class Harness {
        var now = 0L
        val tasks = mutableListOf<Pair<Long, () -> Unit>>()
        val coalescer = WriteCoalescer(
            scheduleTask = { delayMs, task -> tasks += delayMs to task },
            nowMs = { now },
        )

        /** Run the (single) armed task, as the scheduler would when its delay elapses. */
        fun fireArmed() {
            val (_, task) = tasks.removeAt(0)
            task()
        }
    }

    @Test
    fun manyStoresShareOneScheduledTask() {
        val h = Harness()
        val flushed = mutableListOf<String>()
        assertTrue(h.coalescer.schedule("a", 1_500) { flushed += "a" })
        assertTrue(h.coalescer.schedule("b", 1_500) { flushed += "b" })
        assertTrue(h.coalescer.schedule("c", 1_500) { flushed += "c" })
        // One wakeup for the whole burst, armed at the shared deadline.
        assertEquals(1, h.tasks.size)
        assertEquals(1_500L, h.tasks[0].first)
        assertEquals(3, h.coalescer.pendingCount())
        h.now = 1_500L
        h.fireArmed()
        assertEquals(listOf("a", "b", "c"), flushed)
        assertEquals(0, h.coalescer.pendingCount())
    }

    @Test
    fun reschedulingAKeyKeepsTheFirstDeadlineAndUsesTheNewestAction() {
        val h = Harness()
        val flushed = mutableListOf<String>()
        assertTrue(h.coalescer.schedule("a", 1_500) { flushed += "old" })
        h.now = 1_000L
        assertFalse(h.coalescer.schedule("a", 1_500) { flushed += "new" })
        // Still armed for t=1500 (the first deadline), not t=2500.
        assertEquals(1, h.tasks.size)
        assertEquals(1_500L, h.tasks[0].first)
        h.now = 1_500L
        h.fireArmed()
        assertEquals(listOf("new"), flushed)
    }

    @Test
    fun cancelDropsThePendingWrite() {
        val h = Harness()
        val flushed = mutableListOf<String>()
        h.coalescer.schedule("a", 1_500) { flushed += "a" }
        assertTrue(h.coalescer.cancel("a"))
        assertFalse(h.coalescer.cancel("a"))
        h.now = 2_000L
        h.fireArmed()
        assertEquals(emptyList<String>(), flushed)
    }

    @Test
    fun laterDeadlineRearmsAfterTheFirstBatch() {
        val h = Harness()
        val flushed = mutableListOf<String>()
        h.coalescer.schedule("a", 1_000) { flushed += "a" }
        h.coalescer.schedule("b", 3_000) { flushed += "b" }
        h.now = 1_000L
        h.fireArmed()
        assertEquals(listOf("a"), flushed)
        // Re-armed once, for the remaining entry's deadline.
        assertEquals(1, h.tasks.size)
        assertEquals(2_000L, h.tasks[0].first)
        h.now = 3_000L
        h.fireArmed()
        assertEquals(listOf("a", "b"), flushed)
    }

    @Test
    fun aFailingFlushDoesNotStopTheBatch() {
        val h = Harness()
        val flushed = mutableListOf<String>()
        h.coalescer.schedule("a", 100) { throw RuntimeException("disk went away") }
        h.coalescer.schedule("b", 100) { flushed += "b" }
        h.now = 100L
        h.fireArmed()
        assertEquals(listOf("b"), flushed)
        assertEquals(0, h.coalescer.pendingCount())
    }
}

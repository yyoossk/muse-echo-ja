package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cancellation bookkeeping of the :stt split: a request the user
 * talked over has its result dropped exactly once, and the tracker
 * stays bounded however many requests get cancelled.
 */
class SttProtocolTest {

    @Test
    fun unmarkedIdsAreDelivered() {
        val tracker = CancelTracker()
        assertTrue(tracker.consume(1))
        assertTrue(tracker.consume(2))
    }

    @Test
    fun aCancelledResultIsDroppedExactlyOnce() {
        val tracker = CancelTracker()
        tracker.mark(7)
        assertTrue(tracker.isCancelled(7))
        assertFalse(tracker.consume(7)) // dropped
        assertTrue(tracker.consume(7)) // consumed: a (never-arriving) second look is harmless
    }

    @Test
    fun theTrackerIsBounded() {
        val tracker = CancelTracker(capacity = 4)
        for (id in 1..10) tracker.mark(id)
        assertEquals(4, tracker.size())
        // The oldest marks are the ones forgotten.
        assertFalse(tracker.isCancelled(1))
        assertTrue(tracker.isCancelled(10))
    }

    @Test
    fun markingTwiceCountsOnce() {
        val tracker = CancelTracker(capacity = 4)
        tracker.mark(3)
        tracker.mark(3)
        assertEquals(1, tracker.size())
    }
}

package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-5: the wake → recorder microphone parking slot (see TimedParking). */
class TimedParkingTest {
    @Test
    fun freshValueCanBeTaken() {
        val slot = TimedParking<String>(5_000)
        slot.park("mic", nowMs = 1_000)
        assertTrue(slot.isParked())
        assertEquals("mic", slot.takeIfFresh(3_000))
        assertFalse(slot.isParked())
    }

    @Test
    fun staleValueIsNotTakenFreshButCanExpireOut() {
        val slot = TimedParking<String>(5_000)
        slot.park("mic", nowMs = 1_000)
        assertNull(slot.takeIfFresh(7_000))
        // Still parked: the owner reclaims it through expired() to release it.
        assertTrue(slot.isParked())
        assertEquals("mic", slot.expired(7_000))
        assertFalse(slot.isParked())
    }

    @Test
    fun freshValueDoesNotExpire() {
        val slot = TimedParking<String>(5_000)
        slot.park("mic", nowMs = 1_000)
        assertNull(slot.expired(5_999))
        assertTrue(slot.isParked())
    }

    @Test
    fun takeAndClearEmptyTheSlot() {
        val slot = TimedParking<String>(5_000)
        assertNull(slot.take())
        slot.park("mic", nowMs = 0)
        assertEquals("mic", slot.take())
        assertNull(slot.take())
        slot.park("mic2", nowMs = 0)
        assertEquals("mic2", slot.clear())
        assertFalse(slot.isParked())
    }

    @Test
    fun boundaryIsFresh() {
        val slot = TimedParking<String>(5_000)
        slot.park("mic", nowMs = 1_000)
        assertEquals("mic", slot.takeIfFresh(6_000))
    }
}

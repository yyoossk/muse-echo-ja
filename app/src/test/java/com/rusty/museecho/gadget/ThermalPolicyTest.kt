package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Thermal awareness for the decode (round 4): thread caps and the release decision. */
class ThermalPolicyTest {

    @Test
    fun coolDeviceKeepsFullThreads() {
        assertEquals(4, ThermalPolicy.threadCap(ThermalPolicy.STATUS_NONE, 4))
        assertEquals(4, ThermalPolicy.threadCap(ThermalPolicy.STATUS_LIGHT, 4))
        assertEquals(2, ThermalPolicy.threadCap(ThermalPolicy.STATUS_NONE, 2))
    }

    @Test
    fun moderateHeatCapsAtThreeSevereAtTwo() {
        assertEquals(3, ThermalPolicy.threadCap(ThermalPolicy.STATUS_MODERATE, 4))
        assertEquals(2, ThermalPolicy.threadCap(ThermalPolicy.STATUS_SEVERE, 4))
        assertEquals(2, ThermalPolicy.threadCap(ThermalPolicy.STATUS_CRITICAL, 4))
        // The cap never raises a count the note's own sizing chose.
        assertEquals(2, ThermalPolicy.threadCap(ThermalPolicy.STATUS_MODERATE, 2))
    }

    @Test
    fun onlyCriticalAndBeyondReleasesTheRecogniser() {
        assertFalse(ThermalPolicy.shouldRelease(ThermalPolicy.STATUS_SEVERE))
        assertTrue(ThermalPolicy.shouldRelease(ThermalPolicy.STATUS_CRITICAL))
        assertTrue(ThermalPolicy.shouldRelease(ThermalPolicy.STATUS_EMERGENCY))
        assertTrue(ThermalPolicy.shouldRelease(ThermalPolicy.STATUS_SHUTDOWN))
    }
}

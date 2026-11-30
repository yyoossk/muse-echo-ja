package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientVolumeTest {
    @Test
    fun quietRoomGetsTheMinimumFactor() {
        assertEquals(AmbientVolume.MIN_FACTOR, AmbientVolume.factor(0.0), 0.001f)
        assertEquals(AmbientVolume.MIN_FACTOR, AmbientVolume.factor(AmbientVolume.QUIET_RMS), 0.001f)
    }

    @Test
    fun loudRoomGetsFullVolume() {
        assertEquals(AmbientVolume.MAX_FACTOR, AmbientVolume.factor(AmbientVolume.LOUD_RMS), 0.001f)
        assertEquals(AmbientVolume.MAX_FACTOR, AmbientVolume.factor(10_000.0), 0.001f)
    }

    @Test
    fun factorRisesMonotonicallyBetweenTheEnds() {
        var prev = AmbientVolume.factor(AmbientVolume.QUIET_RMS)
        var rms = AmbientVolume.QUIET_RMS * 1.5
        while (rms < AmbientVolume.LOUD_RMS) {
            val f = AmbientVolume.factor(rms)
            assertTrue("$f should be >= $prev", f >= prev)
            assertTrue(f in AmbientVolume.MIN_FACTOR..AmbientVolume.MAX_FACTOR)
            prev = f
            rms *= 1.5
        }
    }
}

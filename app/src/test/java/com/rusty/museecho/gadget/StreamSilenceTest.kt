package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The all-silence streamed-segment skip (round-9 lightweighting, see [StreamSilence]). */
class StreamSilenceTest {
    @Test
    fun allBelowFloorIsSilent() {
        assertTrue(StreamSilence.allSilent(doubleArrayOf(0.0, 10.0, 119.9)))
    }

    @Test
    fun oneFrameAtOrAboveFloorIsNotSilent() {
        assertFalse(StreamSilence.allSilent(doubleArrayOf(0.0, VoiceTrim.SPEECH_RMS_MIN, 0.0)))
        assertFalse(StreamSilence.allSilent(doubleArrayOf(500.0)))
    }

    @Test
    fun emptyIsSilent() {
        assertTrue(StreamSilence.allSilent(DoubleArray(0)))
    }

    @Test
    fun customFloorIsHonoured() {
        assertTrue(StreamSilence.allSilent(doubleArrayOf(50.0), floor = 100.0))
        assertFalse(StreamSilence.allSilent(doubleArrayOf(150.0), floor = 100.0))
    }
}

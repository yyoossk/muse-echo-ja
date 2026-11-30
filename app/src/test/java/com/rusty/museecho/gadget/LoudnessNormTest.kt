package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoudnessNormTest {
    @Test
    fun rmsOfASineLikeSignal() {
        // Alternating ±0.5 has RMS exactly 0.5.
        val samples = FloatArray(100) { if (it % 2 == 0) 0.5f else -0.5f }
        assertEquals(0.5, LoudnessNorm.rms(samples), 1e-9)
        assertEquals(0.5, LoudnessNorm.rms(listOf(samples.copyOfRange(0, 40), samples.copyOfRange(40, 100))), 1e-9)
        assertEquals(0.0, LoudnessNorm.rms(FloatArray(0)), 0.0)
        assertEquals(0.0, LoudnessNorm.rms(FloatArray(16)), 0.0)
    }

    @Test
    fun gainPullsTowardTheTarget() {
        assertEquals(2.0f, LoudnessNorm.gainFor(0.05, 0.10), 1e-6f) // quiet sentence, doubled
        assertEquals(0.5f, LoudnessNorm.gainFor(0.20, 0.10), 1e-6f) // loud sentence, halved
        assertEquals(1.0f, LoudnessNorm.gainFor(0.10, 0.10), 1e-6f) // already there
    }

    @Test
    fun gainIsClampedAndSilenceIsUntouched() {
        assertEquals(LoudnessNorm.MAX_GAIN, LoudnessNorm.gainFor(0.01, 0.10), 1e-6f)
        assertEquals(LoudnessNorm.MIN_GAIN, LoudnessNorm.gainFor(0.40, 0.10), 1e-6f)
        assertEquals(1.0f, LoudnessNorm.gainFor(0.0, 0.10), 1e-6f) // silent sentence
        assertEquals(1.0f, LoudnessNorm.gainFor(0.10, 0.0), 1e-6f) // no target yet
    }

    @Test
    fun targetFollowsSentencesGradually() {
        val first = LoudnessNorm.nextTarget(0.0, 0.10)
        assertEquals(0.10, first, 1e-9) // first sentence sets the target
        val next = LoudnessNorm.nextTarget(first, 0.20)
        assertTrue(next > first && next < 0.20) // moves toward, never jumps
        assertEquals(first, LoudnessNorm.nextTarget(first, 0.0), 0.0) // silence doesn't drag it
    }
}

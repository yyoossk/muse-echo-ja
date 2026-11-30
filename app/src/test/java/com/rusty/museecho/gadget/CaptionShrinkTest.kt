package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionShrinkTest {
    @Test
    fun shortRepliesKeepTheirSize() {
        assertEquals(1.0f, CaptionShrink.factor(0), 0.0f)
        assertEquals(1.0f, CaptionShrink.factor(120), 0.0f)
    }

    @Test
    fun longerRepliesShrinkInSteps() {
        assertEquals(0.92f, CaptionShrink.factor(121), 0.0f)
        assertEquals(0.92f, CaptionShrink.factor(240), 0.0f)
        assertEquals(0.85f, CaptionShrink.factor(241), 0.0f)
        assertEquals(0.85f, CaptionShrink.factor(400), 0.0f)
        assertEquals(0.78f, CaptionShrink.factor(401), 0.0f)
        assertEquals(0.78f, CaptionShrink.factor(10_000), 0.0f)
    }

    @Test
    fun factorNeverGrowsAndNeverVanishes() {
        var prev = Float.MAX_VALUE
        for (len in listOf(0, 60, 120, 121, 240, 241, 400, 401, 900)) {
            val f = CaptionShrink.factor(len)
            assertTrue(f <= prev)
            assertTrue(f >= 0.7f)
            prev = f
        }
    }
}

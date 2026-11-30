package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechRateTest {

    @Test
    fun clampKeepsTheSliderRange() {
        assertEquals(SpeechRate.MIN, SpeechRate.clamp(0.1f), 0.001f)
        assertEquals(SpeechRate.MAX, SpeechRate.clamp(3.0f), 0.001f)
        assertEquals(1.25f, SpeechRate.clamp(1.25f), 0.001f)
    }

    @Test
    fun labelsReadNaturally() {
        assertEquals("1倍（普通）", SpeechRate.label(1.0f))
        assertEquals("0.75倍", SpeechRate.label(0.75f))
        assertEquals("1.25倍", SpeechRate.label(1.25f))
        assertEquals("1.5倍", SpeechRate.label(1.5f))
        assertEquals("2倍", SpeechRate.label(2.0f))
    }
}

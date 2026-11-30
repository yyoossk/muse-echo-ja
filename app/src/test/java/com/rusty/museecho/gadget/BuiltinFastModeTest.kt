package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

class BuiltinFastModeTest {

    @Test
    fun offKeepsThePickedRate() {
        assertEquals(1.0f, BuiltinFastMode.synthSpeed(1.0f, fast = false), 0.001f)
        assertEquals(0.8f, BuiltinFastMode.synthSpeed(0.8f, fast = false), 0.001f)
    }

    @Test
    fun onBoostsTheRate() {
        assertEquals(1.3f, BuiltinFastMode.synthSpeed(1.0f, fast = true), 0.001f)
        assertEquals(1.04f, BuiltinFastMode.synthSpeed(0.8f, fast = true), 0.001f)
    }

    @Test
    fun theBoostStaysInsideTheSliderRange() {
        assertEquals(SpeechRate.MAX, BuiltinFastMode.synthSpeed(2.0f, fast = true), 0.001f)
        assertEquals(SpeechRate.MIN, BuiltinFastMode.synthSpeed(0.1f, fast = true), 0.001f)
    }
}

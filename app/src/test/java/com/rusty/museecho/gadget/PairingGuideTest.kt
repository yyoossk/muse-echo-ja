package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingGuideTest {
    @Test
    fun stepsCoverTheKnownCausesInOrder() {
        val steps = PairingGuide.steps
        assertTrue(steps.size >= 5)
        // Bluetooth first, the same-device trap second, the token third.
        assertTrue(steps[0].contains("Bluetooth"))
        assertTrue(steps[1].contains("別の端末"))
        assertTrue(steps[2].contains("トークン"))
        // Every step is a complete Japanese instruction.
        assertTrue(steps.all { it.endsWith("。") && it.length >= 10 })
    }

    @Test
    fun showsOnFailureOrOnRequest() {
        assertTrue(PairingGuide.shouldShow(failed = true, asked = false))
        assertTrue(PairingGuide.shouldShow(failed = false, asked = true))
        assertFalse(PairingGuide.shouldShow(failed = false, asked = false))
    }

    @Test
    fun stepsAreStable() {
        assertEquals(PairingGuide.steps, PairingGuide.steps.toList())
    }
}

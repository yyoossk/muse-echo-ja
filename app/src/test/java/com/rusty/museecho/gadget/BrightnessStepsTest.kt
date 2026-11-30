package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

class BrightnessStepsTest {

    @Test
    fun fromAutomaticStartsInTheMiddle() {
        assertEquals(50, BrightnessSteps.next(null))
    }

    @Test
    fun tapsStepUpAndWrap() {
        assertEquals(50, BrightnessSteps.next(25))
        assertEquals(75, BrightnessSteps.next(50))
        assertEquals(100, BrightnessSteps.next(75))
        assertEquals(25, BrightnessSteps.next(100))
    }

    @Test
    fun aSliderValueRoundsUpToTheNextStep() {
        assertEquals(75, BrightnessSteps.next(60))
        assertEquals(25, BrightnessSteps.next(10))
        assertEquals(25, BrightnessSteps.next(130))
    }
}

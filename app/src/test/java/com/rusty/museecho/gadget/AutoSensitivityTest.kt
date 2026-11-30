package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoSensitivityTest {

    @Test
    fun quietRoomIsEager() {
        assertEquals(WakeWord.Sensitivity.HIGH, AutoSensitivity.forFloor(30.0))
        assertEquals(WakeWord.Sensitivity.HIGH, AutoSensitivity.forFloor(AutoSensitivity.QUIET_FLOOR - 1))
    }

    @Test
    fun ordinaryRoomIsMedium() {
        assertEquals(WakeWord.Sensitivity.MEDIUM, AutoSensitivity.forFloor(AutoSensitivity.QUIET_FLOOR))
        assertEquals(WakeWord.Sensitivity.MEDIUM, AutoSensitivity.forFloor(150.0))
        assertEquals(WakeWord.Sensitivity.MEDIUM, AutoSensitivity.forFloor(AutoSensitivity.NOISY_FLOOR))
    }

    @Test
    fun noisyRoomIsStrict() {
        assertEquals(WakeWord.Sensitivity.LOW, AutoSensitivity.forFloor(AutoSensitivity.NOISY_FLOOR + 1))
        assertEquals(WakeWord.Sensitivity.LOW, AutoSensitivity.forFloor(900.0))
    }
}

package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wake listener's volume gate (round 4): the decision that keeps Vosk idle in a quiet room. */
class WakeGateTest {

    @Test
    fun thresholdIsTheHigherOfAbsoluteGateAndScaledFloor() {
        // Quiet room: the sensitivity's absolute gate dominates.
        assertEquals(120.0, WakeGate.threshold(120.0, 60.0, 2.0), 0.001)
        // Noisy room (a fan at RMS 100): the scaled floor dominates.
        assertEquals(200.0, WakeGate.threshold(120.0, 100.0, 2.0), 0.001)
    }

    @Test
    fun silenceStaysBelowTheGateAndSpeechCrossesIt() {
        // Room tone at the learned floor never opens the gate.
        assertFalse(WakeGate.isLoud(60.0, 120.0, 60.0, 2.0))
        assertFalse(WakeGate.isLoud(119.0, 120.0, 60.0, 2.0))
        // Speech across the room is far above it.
        assertTrue(WakeGate.isLoud(600.0, 120.0, 60.0, 2.0))
    }

    @Test
    fun aNoisyRoomRaisesTheBarSoTheTvDoesNotOpenTheGate() {
        // TV-level background (floor learned up to 300): speech at
        // 400 no longer suffices at the strict sensitivity.
        assertFalse(WakeGate.isLoud(400.0, 180.0, 300.0, 2.5))
        assertTrue(WakeGate.isLoud(800.0, 180.0, 300.0, 2.5))
    }
}

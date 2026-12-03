package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/** The segment gate's false-trigger backoff (round-9 lightweighting, see [GateBackoff]). */
class GateBackoffTest {
    private val t0 = 1_000_000L

    @Test
    fun belowThresholdNoBoost() {
        val b = GateBackoff()
        assertEquals(0, b.sustainedBoost(t0))
        b.onNoSpeechWake(t0)
        assertEquals(0, b.sustainedBoost(t0))
    }

    @Test
    fun atThresholdBoostIsActive() {
        val b = GateBackoff()
        b.onNoSpeechWake(t0)
        b.onNoSpeechWake(t0 + 1_000)
        assertEquals(GateBackoff.BOOST, b.sustainedBoost(t0 + 1_000))
        assertEquals(GateBackoff.BOOST, b.sustainedBoost(t0 + 1_000 + GateBackoff.WINDOW_MS - 1))
    }

    @Test
    fun expiryRelaxesAndResetsTheCount() {
        val b = GateBackoff()
        b.onNoSpeechWake(t0)
        b.onNoSpeechWake(t0)
        val until = t0 + GateBackoff.WINDOW_MS
        assertEquals(0, b.sustainedBoost(until))
        // The count reset with the window: one more no-speech wake
        // alone does not re-tighten.
        b.onNoSpeechWake(until + 1)
        assertEquals(0, b.sustainedBoost(until + 1))
    }

    @Test
    fun furtherNoSpeechWakesExtendTheWindow() {
        val b = GateBackoff()
        b.onNoSpeechWake(t0)
        b.onNoSpeechWake(t0)
        b.onNoSpeechWake(t0 + GateBackoff.WINDOW_MS - 1)
        // Past the original window's end, the extension still holds.
        assertEquals(GateBackoff.BOOST, b.sustainedBoost(t0 + GateBackoff.WINDOW_MS + 1))
    }

    @Test
    fun speechResetsImmediately() {
        val b = GateBackoff()
        b.onNoSpeechWake(t0)
        b.onNoSpeechWake(t0)
        assertEquals(GateBackoff.BOOST, b.sustainedBoost(t0))
        b.onSpeech()
        assertEquals(0, b.sustainedBoost(t0))
        b.onNoSpeechWake(t0)
        assertEquals(0, b.sustainedBoost(t0))
    }

    @Test
    fun boostedGateNeedsTheLongerSegment() {
        // Base behaviour is unchanged at boost 0 (3 chunks open)…
        val base = SpeechSegmentGate()
        assertEquals(SpeechSegmentGate.Decision.BLOCKED, base.onFrame(true))
        assertEquals(SpeechSegmentGate.Decision.BLOCKED, base.onFrame(true))
        assertEquals(SpeechSegmentGate.Decision.OPENED, base.onFrame(true))
        // …and with the backoff's boost the same segment needs
        // 3 + BOOST chunks.
        val boosted = SpeechSegmentGate()
        boosted.sustainedBoost = GateBackoff.BOOST
        repeat(SpeechSegmentGate.DEFAULT_SUSTAINED_FRAMES + GateBackoff.BOOST - 1) {
            assertEquals(SpeechSegmentGate.Decision.BLOCKED, boosted.onFrame(true))
        }
        assertEquals(SpeechSegmentGate.Decision.OPENED, boosted.onFrame(true))
    }

    @Test
    fun boostIsCappedAtTheGateMaximum() {
        val gate = SpeechSegmentGate()
        gate.sustainedBoost = 100
        repeat(SpeechSegmentGate.MAX_SUSTAINED_FRAMES - 1) {
            assertEquals(SpeechSegmentGate.Decision.BLOCKED, gate.onFrame(true))
        }
        assertEquals(SpeechSegmentGate.Decision.OPENED, gate.onFrame(true))
    }
}

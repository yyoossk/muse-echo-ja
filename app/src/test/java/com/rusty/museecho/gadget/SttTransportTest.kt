package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Shared-memory vs cache-file transport choice for the :stt handoff (round 4). */
class SttTransportTest {

    @Test
    fun sharedMemoryFromApi27Up() {
        assertTrue(SttTransport.useSharedMemory(27, 32_000))
        assertTrue(SttTransport.useSharedMemory(34, 32_000))
        assertFalse(SttTransport.useSharedMemory(26, 32_000))
    }

    @Test
    fun emptyPayloadsNeverUseSharedMemory() {
        assertFalse(SttTransport.useSharedMemory(34, 0))
    }

    // -- Region reuse (round 10) -------------------------------------------

    @Test
    fun capacityRoundsUpToSteps() {
        val step = SttTransport.CAPACITY_STEP_BYTES
        assertEquals(step, SttTransport.capacityFor(1))
        assertEquals(step, SttTransport.capacityFor(step))
        assertEquals(2 * step, SttTransport.capacityFor(step + 1))
        assertEquals(4 * step, SttTransport.capacityFor(4 * step))
        // A non-positive payload still gets a step (defensive; such
        // payloads never take the shared-memory path at all).
        assertEquals(step, SttTransport.capacityFor(0))
    }

    @Test
    fun poolKeepsAtMostTheBound() {
        assertTrue(SttTransport.poolKeeps(0))
        assertTrue(SttTransport.poolKeeps(SttTransport.MAX_POOLED_REGIONS - 1))
        assertFalse(SttTransport.poolKeeps(SttTransport.MAX_POOLED_REGIONS))
        assertFalse(SttTransport.poolKeeps(SttTransport.MAX_POOLED_REGIONS + 3))
    }
}

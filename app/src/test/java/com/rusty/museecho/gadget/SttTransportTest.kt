package com.rusty.museecho.gadget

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
}

package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeMemoryTest {
    @Test
    fun lowMemoryShrinksPreRoll() {
        assertEquals(WakeWord.PRE_ROLL_CHUNKS, WakeMemory.preRollChunks(false))
        assertTrue(WakeMemory.preRollChunks(true) < WakeMemory.preRollChunks(false))
        assertTrue(WakeMemory.preRollChunks(true) >= 1)
    }

    @Test
    fun lowMemoryKeepsTheMinimumBuffer() {
        assertEquals(2048, WakeMemory.audioBufferBytes(2048, lowMemory = true))
        assertEquals(4096, WakeMemory.audioBufferBytes(2048, lowMemory = false))
        // A platform minimum above the usual floor wins either way.
        assertEquals(8192, WakeMemory.audioBufferBytes(8192, lowMemory = true))
        assertEquals(8192, WakeMemory.audioBufferBytes(8192, lowMemory = false))
    }

    @Test
    fun lowMemoryUnloadsTheModelOnStop() {
        assertTrue(WakeMemory.releaseModelOnStop(true))
        assertFalse(WakeMemory.releaseModelOnStop(false))
    }
}

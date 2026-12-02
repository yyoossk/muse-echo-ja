package com.rusty.museecho.gadget

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The recorder's reused byte store: writes append, truncate drops
 * the tail in place, reset empties without shrinking, and the single
 * copy out carries exactly what was written.
 */
class PcmBufferTest {

    @Test
    fun writesAppendInOrder() {
        val buf = PcmBuffer(4)
        buf.write(byteArrayOf(1, 2, 3), 0, 3)
        buf.write(byteArrayOf(9, 4, 5, 6), 1, 3)
        assertEquals(6, buf.size)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), buf.toByteArray())
    }

    @Test
    fun growsPastItsInitialCapacity() {
        val buf = PcmBuffer(2)
        val data = ByteArray(100) { it.toByte() }
        buf.write(data, 0, data.size)
        assertEquals(100, buf.size)
        assertArrayEquals(data, buf.toByteArray())
    }

    @Test
    fun truncateDropsTheTail() {
        val buf = PcmBuffer()
        buf.write(byteArrayOf(1, 2, 3, 4, 5), 0, 5)
        buf.truncate(2)
        assertEquals(2, buf.size)
        assertArrayEquals(byteArrayOf(1, 2), buf.toByteArray())
        // A truncate past the end is a no-op, and a later write lands after the kept bytes.
        buf.truncate(99)
        buf.write(byteArrayOf(7), 0, 1)
        assertArrayEquals(byteArrayOf(1, 2, 7), buf.toByteArray())
    }

    @Test
    fun resetEmptiesAndReuseIsClean() {
        val buf = PcmBuffer()
        buf.write(byteArrayOf(1, 2, 3), 0, 3)
        buf.reset()
        assertEquals(0, buf.size)
        buf.write(byteArrayOf(8), 0, 1)
        assertArrayEquals(byteArrayOf(8), buf.toByteArray())
    }
}

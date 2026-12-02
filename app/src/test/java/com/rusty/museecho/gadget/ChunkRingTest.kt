package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The wake listener's pre-roll ring (round-3 lightweighting): chunks
 * come out oldest-first, the ring evicts the oldest when full, a
 * short read keeps its own length, and clear empties it — the same
 * behaviour the allocating ArrayDeque version had.
 */
class ChunkRingTest {
    private fun chunk(v: Int) = ByteArray(4) { v.toByte() }

    private fun values(ring: ChunkRing): List<Int> =
        ring.snapshot().map { it[0].toInt() }

    @Test
    fun keepsChunksOldestFirst() {
        val ring = ChunkRing(3, 4)
        ring.push(chunk(1), 4)
        ring.push(chunk(2), 4)
        assertEquals(listOf(1, 2), values(ring))
        assertEquals(2, ring.size)
    }

    @Test
    fun evictsOldestWhenFull() {
        val ring = ChunkRing(3, 4)
        for (v in 1..5) ring.push(chunk(v), 4)
        assertEquals(listOf(3, 4, 5), values(ring))
        assertEquals(3, ring.size)
    }

    @Test
    fun shortReadsKeepTheirLength() {
        val ring = ChunkRing(2, 4)
        ring.push(chunk(7), 2)
        val snap = ring.snapshot()
        assertEquals(1, snap.size)
        assertEquals(2, snap[0].size)
        assertEquals(7, snap[0][0].toInt())
    }

    @Test
    fun clearEmpties() {
        val ring = ChunkRing(2, 4)
        ring.push(chunk(1), 4)
        ring.clear()
        assertEquals(0, ring.size)
        assertEquals(emptyList<Int>(), values(ring))
        ring.push(chunk(9), 4)
        assertEquals(listOf(9), values(ring))
    }

    @Test
    fun replayOrderAfterWrapIsOldestFirst() {
        val ring = ChunkRing(3, 4)
        for (v in 1..7) ring.push(chunk(v), 4)
        val seen = mutableListOf<Int>()
        ring.forEachInOrder { buf, n ->
            assertEquals(4, n)
            seen.add(buf[0].toInt())
        }
        assertEquals(listOf(5, 6, 7), seen)
    }
}

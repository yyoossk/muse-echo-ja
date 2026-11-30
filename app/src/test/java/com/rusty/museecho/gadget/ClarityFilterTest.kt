package com.rusty.museecho.gadget

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ClarityFilterTest {
    @Test
    fun zeroAmountReturnsTheInput() {
        val samples = floatArrayOf(0.1f, -0.2f, 0.3f)
        assertSame(samples, ClarityFilter(amount = 0f).process(samples))
    }

    @Test
    fun steadySignalPassesThrough() {
        // A constant (DC) signal has no high-frequency part: once the
        // low-pass settles, the output is the input again.
        val out = ClarityFilter().process(FloatArray(200) { 0.4f })
        assertEquals(0.4f, out.last(), 1e-4f)
    }

    @Test
    fun alternatingSignalIsEmphasised() {
        // A fast alternation is almost all high-frequency: its peaks
        // must come out larger than they went in.
        val input = FloatArray(200) { if (it % 2 == 0) 0.3f else -0.3f }
        val out = ClarityFilter().process(input)
        val peak = out.maxOf { abs(it) }
        assertTrue("peak $peak should exceed the input's 0.3", peak > 0.3f)
        assertTrue("peak $peak must stay in range", peak <= 1.0f)
    }

    @Test
    fun stateCarriesAcrossChunks() {
        // Splitting a signal into chunks must give the same result as
        // processing it whole (the filter is built per sentence, and a
        // sentence arrives in chunks).
        val input = FloatArray(64) { (it % 7 - 3) * 0.1f }
        val whole = ClarityFilter().process(input)
        val split = ClarityFilter()
        val joined = split.process(input.copyOfRange(0, 20)) + split.process(input.copyOfRange(20, 64))
        assertArrayEquals(whole, joined, 1e-6f)
    }
}

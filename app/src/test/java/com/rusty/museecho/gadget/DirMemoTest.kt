package com.rusty.museecho.gadget

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** The memoised model-directory resolution (round-9 lightweighting, see [DirMemo]). */
class DirMemoTest {
    @Test
    fun resolvesOnceThenServesTheCache() {
        val memo = DirMemo()
        var calls = 0
        val dir = File("model")
        val first = memo.resolve { calls++; dir }
        val second = memo.resolve { calls++; File("other") }
        assertSame(dir, first)
        assertSame(dir, second)
        assertEquals(1, calls)
    }

    @Test
    fun invalidateResolvesAgain() {
        val memo = DirMemo()
        var calls = 0
        memo.resolve { calls++; File("model-$calls") }
        memo.invalidate()
        val again = memo.resolve { calls++; File("model-$calls") }
        assertEquals(2, calls)
        assertEquals("model-2", again.name)
    }
}

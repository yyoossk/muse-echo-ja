package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LastContextTest {
    @Test
    fun formatsScreenAndAction() {
        assertEquals(
            "直前の状態：画面：天気予報／操作：音声で質問（3秒前）",
            LastContext.format("天気予報", "音声で質問", 3),
        )
        assertEquals("直前の状態：画面：ホーム（時計）", LastContext.format("ホーム（時計）", null, null))
        assertEquals("直前の状態：操作：設定を開く", LastContext.format(null, "設定を開く", null))
        assertNull(LastContext.format(null, null, null))
        assertNull(LastContext.format("", "  ", null))
    }

    @Test
    fun describesWithElapsedSeconds() {
        LastContext.reset()
        assertNull(LastContext.describe(10_000))
        LastContext.noteScreen("天気予報")
        LastContext.noteAction("音声で質問", 10_000)
        assertEquals(
            "直前の状態：画面：天気予報／操作：音声で質問（3秒前）",
            LastContext.describe(13_500),
        )
        LastContext.reset()
        assertNull(LastContext.describe(20_000))
    }
}

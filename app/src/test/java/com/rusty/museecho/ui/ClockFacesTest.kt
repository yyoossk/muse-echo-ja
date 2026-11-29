package com.rusty.museecho.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ClockFacesTest {
    private fun words(h: Int, m: Int) = timeInWords(h, m).first

    @Test
    fun wordClock() {
        assertEquals("午後6時 ちょうど", words(18, 0))
        assertEquals("午前6時 15分", words(6, 15))
        assertEquals("もうすぐ 午前6時 15分", words(6, 14))
        assertEquals("午前6時 半 すぎたところ", words(6, 31))
        assertEquals("午前6時 45分", words(6, 45))
        assertEquals("もうすぐ 午前7時 ちょうど", words(6, 58))
        assertEquals("午前12時 ちょうど", words(0, 0))
        assertEquals("午後12時 35分", words(12, 35))
    }

    @Test
    fun keyWordsHighlightTheTime() {
        assertEquals(listOf("午前6時", "15分"), timeInWords(6, 15).second)
        assertEquals(listOf("午前7時", "ちょうど"), timeInWords(7, 0).second)
    }
}

class FrameOrderTest {
    private fun files(vararg n: String) = n.map { java.io.File("/tmp/$it") }

    @Test
    fun hiddenNeverAndFavouritesTwice() {
        repeat(50) {
            val order = frameOrder(files("a", "b", "c", "d"), favs = setOf("a"), hidden = setOf("d"), last = "b")
            assertEquals(4, order.size)
            assertEquals(2, order.count { it.name == "a" })
            assertEquals(0, order.count { it.name == "d" })
            org.junit.Assert.assertNotEquals("b", order.first().name)
        }
    }
}

class TimePadTest {
    @Test
    fun timerDigits() {
        assertEquals(330_000L, timerDigitsToMs("530"))
        assertEquals(3_600_000L, timerDigitsToMs("10000"))
        assertEquals(0L, timerDigitsToMs(""))
    }

    @Test
    fun alarmDigits() {
        assertEquals(7 to 30, alarmDigitsToTime("730"))
        assertEquals(12 to 15, alarmDigitsToTime("1215"))
        org.junit.Assert.assertNull(alarmDigitsToTime("75"))
        org.junit.Assert.assertNull(alarmDigitsToTime("1375"))
        org.junit.Assert.assertNull(alarmDigitsToTime("1300"))
    }
}

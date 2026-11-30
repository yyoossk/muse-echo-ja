package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentenceLangTest {
    @Test
    fun splitsMixedReplyIntoLanguageRuns() {
        val segs = SentenceLang.split("今日は晴れです。The weather is nice today. 明日も晴れるでしょう。")
        assertEquals(3, segs.size)
        assertFalse(segs[0].english)
        assertTrue(segs[1].english)
        assertFalse(segs[2].english)
        assertEquals("The weather is nice today.", segs[1].text)
    }

    @Test
    fun mergesAdjacentSameLanguageSentences() {
        val segs = SentenceLang.split("Hello there. It is a fine day. そうですね。")
        assertEquals(2, segs.size)
        assertTrue(segs[0].english)
        assertEquals("Hello there. It is a fine day.", segs[0].text)
    }

    @Test
    fun japaneseSentenceQuotingOneEnglishWordStaysJapanese() {
        assertFalse(SentenceLang.isEnglish("そのアプリは便利です"))
        assertFalse(SentenceLang.isEnglish("OKです"))
        val segs = SentenceLang.split("そのアプリは便利です。")
        assertEquals(1, segs.size)
        assertFalse(segs[0].english)
    }

    @Test
    fun decimalsDoNotSplitSentences() {
        val segs = SentenceLang.split("The price is 1.5 dollars. 安いですね。")
        assertEquals(2, segs.size)
        assertTrue(segs[0].english)
        assertEquals("The price is 1.5 dollars.", segs[0].text)
    }
}

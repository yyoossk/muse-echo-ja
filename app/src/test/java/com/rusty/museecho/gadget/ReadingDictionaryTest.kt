package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingDictionaryTest {
    private fun entry(from: String, to: String) = ReadingDictionary.Entry(from, to)

    @Test
    fun appliesReadings() {
        val dict = listOf(entry("重箱", "じゅうばこ"), entry("明日", "あした"))
        assertEquals("じゅうばことあした、じゅうばこ",
            ReadingDictionary.apply("重箱と明日、重箱", dict))
    }

    @Test
    fun longestOriginalWins() {
        // The specific entry must win over the shorter one it contains,
        // whichever order the user wrote them in.
        val dict = listOf(entry("重箱", "じゅうばこ"), entry("重箱の隅", "じゅうばこのすみ"))
        assertEquals("じゅうばこのすみ", ReadingDictionary.apply("重箱の隅", dict))
        assertEquals("じゅうばこのすみ", ReadingDictionary.apply("重箱の隅", dict.reversed()))
    }

    @Test
    fun blankAndNoopEntriesAreIgnored() {
        val dict = listOf(entry("", "よみ"), entry("言葉", ""), entry("同じ", "同じ"))
        assertEquals("言葉と同じ", ReadingDictionary.apply("言葉と同じ", dict))
        assertEquals("そのまま", ReadingDictionary.apply("そのまま", emptyList()))
    }

    @Test
    fun parseLinesReadsTheEditorFormat() {
        val parsed = ReadingDictionary.parseLines(
            "重箱=じゅうばこ\n  明日 = あした \n区切りなし\n=読みだけ\n言葉=\n\n重箱→じゅうばこ2\n全角＝です",
        )
        assertEquals(
            listOf(entry("重箱", "じゅうばこ"), entry("明日", "あした"), entry("重箱", "じゅうばこ2"), entry("全角", "です")),
            parsed,
        )
    }

    @Test
    fun linesRoundTrip() {
        val dict = listOf(entry("重箱", "じゅうばこ"), entry("明日", "あした"))
        assertEquals(dict, ReadingDictionary.parseLines(ReadingDictionary.formatLines(dict)))
    }

    @Test
    fun jsonRoundTripAndBadInput() {
        val dict = listOf(entry("重箱", "じゅうばこ"))
        assertEquals(dict, ReadingDictionary.decode(ReadingDictionary.encode(dict)))
        assertEquals(emptyList<ReadingDictionary.Entry>(), ReadingDictionary.decode(null))
        assertEquals(emptyList<ReadingDictionary.Entry>(), ReadingDictionary.decode(""))
        assertEquals(emptyList<ReadingDictionary.Entry>(), ReadingDictionary.decode("{壊れた"))
    }
}

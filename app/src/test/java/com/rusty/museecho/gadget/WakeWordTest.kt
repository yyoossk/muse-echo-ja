package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakeWordTest {
    private val json = """{"result":[{"conf":0.98,"word":"so"},{"conf":0.91,"word":"hey"},{"conf":0.72,"word":"pixel"}],"text":"so hey pixel"}"""

    @Test
    fun confidenceIsTheWeakestWordOfThePhrase() {
        assertEquals(0.72, WakeWord.phraseConfidence(json, listOf("hey", "pixel"))!!, 1e-9)
        assertEquals(0.72, WakeWord.phraseConfidence(json, listOf("pixel"))!!, 1e-9)
    }

    @Test
    fun missingPhraseIsNull() {
        assertNull(WakeWord.phraseConfidence(json, listOf("hey", "muse")))
        assertNull(WakeWord.phraseConfidence("""{"text":"hey pixel"}""", listOf("hey", "pixel")))
    }

    @Test
    fun strictIsStricterThanEager() {
        assert(WakeWord.Sensitivity.LOW.minConf > WakeWord.Sensitivity.MEDIUM.minConf)
        assert(WakeWord.Sensitivity.MEDIUM.minConf > WakeWord.Sensitivity.HIGH.minConf)
    }

    // --- Japanese fork: tokenisation, one-word phrases, grammar ---

    @Test
    fun japanesePhraseTokenisesByWords() {
        assertEquals(listOf("ねえ", "ミューズ"), WakeWord.phraseWords("ねえ ミューズ"))
        assertEquals(listOf("ねえ", "ミューズ"), WakeWord.phraseWords("ねえ、ミューズ"))
        assertEquals(listOf("hey", "muse"), WakeWord.phraseWords("hey muse"))
    }

    @Test
    fun oneWordJapanesePhraseIsASingleToken() {
        assertEquals(listOf("ミューズ"), WakeWord.phraseWords("ミューズ"))
        // No short target for a one-word phrase: the whole phrase is the word.
        assertNull(WakeWord.shortTargetFor(listOf("ミューズ"), WakeWord.Sensitivity.HIGH))
        // …while a two-word phrase at eager sensitivity still gets one.
        assertEquals("ミューズ", WakeWord.shortTargetFor(listOf("ねえ", "ミューズ"), WakeWord.Sensitivity.HIGH))
        assertNull(WakeWord.shortTargetFor(listOf("ねえ", "ミューズ"), WakeWord.Sensitivity.MEDIUM))
    }

    @Test
    fun oneWordJapanesePhraseIsDetectedByConfidence() {
        val ja = """{"result":[{"conf":0.93,"word":"ミューズ"}],"text":"ミューズ"}"""
        assertEquals(0.93, WakeWord.phraseConfidence(ja, listOf("ミューズ"))!!, 1e-9)
        val jaTwo = """{"result":[{"conf":0.88,"word":"ねえ"},{"conf":0.95,"word":"ミューズ"}],"text":"ねえ ミューズ"}"""
        assertEquals(0.88, WakeWord.phraseConfidence(jaTwo, WakeWord.phraseWords("ねえ ミューズ"))!!, 1e-9)
        assertNull(WakeWord.phraseConfidence(ja, listOf("ねえ", "ミューズ")))
    }

    @Test
    fun grammarRegistersTwoPhrases() {
        val entries = WakeWord.grammarEntriesMulti(
            listOf(listOf("ねえ", "ミューズ"), listOf("ねえ", "アシスタント")),
            WakeWord.Sensitivity.HIGH,
        )
        assert(entries.contains("ねえ ミューズ"))
        assert(entries.contains("ねえ アシスタント"))
        // At eager sensitivity both phrases also get their last-word short target.
        assert(entries.contains("ミューズ"))
        assert(entries.contains("アシスタント"))
        assert(entries.contains(WakeWord.STOP_WORD))
        assert(entries.contains("[unk]"))
    }

    @Test
    fun grammarForTwoPhrasesSharesAShortTargetOnce() {
        val entries = WakeWord.grammarEntriesMulti(
            listOf(listOf("ねえ", "ミューズ"), listOf("ミューズ")),
            WakeWord.Sensitivity.HIGH,
        )
        assert(entries.contains("ねえ ミューズ"))
        // "ミューズ" is phrase 2 itself and phrase 1's short target: registered once.
        assertEquals(1, entries.count { it == "ミューズ" })
    }

    @Test
    fun narrowedGrammarKeepsOnlyWhatPlaybackNeeds() {
        // Round-5: while music/radio plays, the grammar drops the
        // everyday distractor words and keeps the phrases, their
        // short targets, the stop word and [unk].
        val phrases = listOf(listOf("ねえ", "ミューズ"), listOf("ねえ", "アシスタント"))
        val full = WakeWord.grammarEntriesMulti(phrases, WakeWord.Sensitivity.HIGH)
        val narrow = WakeWord.grammarEntriesMulti(phrases, WakeWord.Sensitivity.HIGH, includeDistractors = false)
        assert(narrow.contains("ねえ ミューズ"))
        assert(narrow.contains("ねえ アシスタント"))
        assert(narrow.contains("ミューズ"))
        assert(narrow.contains(WakeWord.STOP_WORD))
        assert(narrow.contains("[unk]"))
        assert(narrow.size < full.size)
        // Everything the full grammar has beyond the narrowed one is a distractor.
        assert((full - narrow.toSet()).all { it in WakeWord.DISTRACTORS })
    }

    @Test
    fun grammarRegistersOneWordJapanesePhrase() {
        val entries = WakeWord.grammarEntries(listOf("ミューズ"), WakeWord.Sensitivity.HIGH)
        assertEquals("ミューズ", entries.first())
        assert(entries.count { it == "ミューズ" } == 1)
        assert(WakeWord.STOP_WORD in entries)
        assert("[unk]" in entries)
        val two = WakeWord.grammarEntries(WakeWord.phraseWords("ねえ ミューズ"), WakeWord.Sensitivity.HIGH)
        assertEquals("ねえ ミューズ", two.first())
        assert("ミューズ" in two) // the short target
    }
}

package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

class KanaVariantsTest {
    @Test
    fun convertsBetweenScripts() {
        assertEquals("ネエ", KanaVariants.toKatakana("ねえ"))
        assertEquals("みゅーず", KanaVariants.toHiragana("ミューズ"))
        // Kanji and the long-vowel mark pass through untouched.
        assertEquals("天気", KanaVariants.toKatakana("天気"))
        assertEquals("ミューズ", KanaVariants.toKatakana("ミューズ"))
    }

    @Test
    fun variantsCoverBothScripts() {
        // The default phrase mixes scripts itself; both pure forms count.
        assertEquals(
            listOf(listOf("ネエ", "ミューズ"), listOf("ねえ", "みゅーず")),
            KanaVariants.variantsOf(listOf("ねえ", "ミューズ")),
        )
        // A phrase typed all in hiragana gains its katakana form (the
        // script the model's vocabulary actually uses for ミューズ).
        assertEquals(
            listOf(listOf("ネエ", "ミューズ")),
            KanaVariants.variantsOf(listOf("ねえ", "みゅーず")),
        )
    }

    @Test
    fun noKanaNoVariants() {
        assertEquals(emptyList<List<String>>(), KanaVariants.variantsOf(listOf("天気")))
        assertEquals(emptyList<List<String>>(), KanaVariants.variantsOf(emptyList()))
    }

    @Test
    fun expandAddsVariantsWithoutDuplicates() {
        val expanded = KanaVariants.expand(listOf(listOf("ミューズ")))
        assertEquals(listOf(listOf("ミューズ"), listOf("みゅーず")), expanded)
        // Expanding twice changes nothing.
        assertEquals(expanded, KanaVariants.expand(expanded))
    }
}

package com.rusty.museecho.gadget

/**
 * Hiragana / katakana spelling variants of a wake phrase. The Japanese
 * Vosk model's vocabulary writes some words in katakana (ミューズ) and
 * others in hiragana (ねえ), but a user typing the phrase in Setup may
 * use either script for any word — and a phrase tokenised into a script
 * the model never emits can never be heard. Registering the phrase in
 * both scripts (all-katakana and all-hiragana forms) alongside the
 * typed one makes the spelling the user chose stop mattering.
 */
object KanaVariants {
    /** [word] with every hiragana letter rewritten as katakana. */
    fun toKatakana(word: String): String =
        word.map { c -> if (c in 'ぁ'..'ゖ') c + 0x60 else c }.joinToString("")

    /** [word] with every katakana letter rewritten as hiragana. */
    fun toHiragana(word: String): String =
        word.map { c -> if (c in 'ァ'..'ヶ') c - 0x60 else c }.joinToString("")

    /**
     * The spelling variants of a tokenised phrase: its all-katakana form
     * and its all-hiragana form, minus the phrase itself and duplicates.
     * A phrase with no kana at all (kanji only) has no variants.
     */
    fun variantsOf(words: List<String>): List<List<String>> {
        if (words.isEmpty()) return emptyList()
        val kata = words.map { toKatakana(it) }
        val hira = words.map { toHiragana(it) }
        return listOf(kata, hira).filter { it != words }.distinct()
    }

    /** [phrases] plus every spelling variant of each, duplicates removed. */
    fun expand(phrases: List<List<String>>): List<List<String>> =
        phrases.flatMap { listOf(it) + variantsOf(it) }.distinct()
}

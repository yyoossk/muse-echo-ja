package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/** The engine-selection matrix behind Speaker: when the system engine speaks, and when the gadget stays silent. */
class TtsRoutingTest {

    private fun route(
        choice: TtsEngineChoice,
        systemReady: Boolean = false,
        systemJapanese: Boolean = false,
    ) = TtsRouting.route(choice, systemReady, systemJapanese)

    @Test
    fun autoUsesJapaneseSystemVoice() {
        assertEquals(
            TtsRoute.SYSTEM,
            route(TtsEngineChoice.AUTO, systemReady = true, systemJapanese = true),
        )
        assertEquals(
            TtsRoute.SYSTEM,
            route(TtsEngineChoice.AUTO, systemReady = false, systemJapanese = true),
        )
    }

    @Test
    fun autoStaysSilentWithoutJapaneseSystemVoice() {
        // A non-Japanese system voice must not read Japanese text aloud.
        assertEquals(
            TtsRoute.NONE,
            route(TtsEngineChoice.AUTO, systemReady = true, systemJapanese = false),
        )
        assertEquals(TtsRoute.NONE, route(TtsEngineChoice.AUTO))
    }

    @Test
    fun systemChoiceIsSystemOnly() {
        assertEquals(
            TtsRoute.SYSTEM,
            route(TtsEngineChoice.SYSTEM, systemReady = true, systemJapanese = false),
        )
        assertEquals(
            TtsRoute.NONE,
            route(TtsEngineChoice.SYSTEM, systemReady = false),
        )
    }

    @Test
    fun captionsOnlyNeedsJapaneseMissing() {
        // A Japanese system voice is enough to speak.
        assertEquals(false, TtsRouting.captionsOnly(systemJapanese = true))
        // Without one, replies stay captions only (the Setup warning's condition).
        assertEquals(true, TtsRouting.captionsOnly(systemJapanese = false))
    }

    @Test
    fun silentReasonExplainsOnlyWhenSilent() {
        // A voice exists: no reason to show.
        assertEquals(null, TtsRouting.silentReason(
            TtsEngineChoice.AUTO, systemReady = true, systemJapanese = true))
        assertEquals(null, TtsRouting.silentReason(
            TtsEngineChoice.SYSTEM, systemReady = true, systemJapanese = false))
        // AUTO with nothing Japanese at all: say so.
        assertEquals(
            "日本語の音声が無いため、字幕のみで表示しています",
            TtsRouting.silentReason(
                TtsEngineChoice.AUTO, systemReady = true, systemJapanese = false),
        )
        // SYSTEM chosen but the engine isn't up.
        assertEquals(
            "読み上げエンジンの準備ができていないため、字幕のみで表示しています",
            TtsRouting.silentReason(
                TtsEngineChoice.SYSTEM, systemReady = false, systemJapanese = false),
        )
    }

    @Test
    fun namesRoundTripAndDefault() {
        assertEquals(TtsEngineChoice.SYSTEM, TtsEngineChoice.fromName("SYSTEM"))
        assertEquals(TtsEngineChoice.AUTO, TtsEngineChoice.fromName(null))
        assertEquals(TtsEngineChoice.AUTO, TtsEngineChoice.fromName("bogus"))
        // A stored value from when the built-in voice existed falls back to AUTO.
        assertEquals(TtsEngineChoice.AUTO, TtsEngineChoice.fromName("BUILTIN"))
    }

    @Test
    fun sentencesSplitAtJapanesePunctuation() {
        assertEquals(
            listOf("こんにちは。", "今日は良い天気ですね。", "明日は雨かもしれません"),
            SentenceSplit.splitSentences("こんにちは。今日は良い天気ですね。明日は雨かもしれません"),
        )
        assertEquals(emptyList<String>(), SentenceSplit.splitSentences("  "))
    }
}

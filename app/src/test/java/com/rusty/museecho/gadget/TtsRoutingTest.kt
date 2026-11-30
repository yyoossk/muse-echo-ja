package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/** The engine-selection matrix behind Speaker: which engine speaks, and when the gadget stays silent. */
class TtsRoutingTest {

    private fun route(
        choice: TtsEngineChoice,
        systemReady: Boolean = false,
        systemJapanese: Boolean = false,
        builtinReady: Boolean = false,
    ) = TtsRouting.route(choice, systemReady, systemJapanese, builtinReady)

    @Test
    fun autoPrefersJapaneseSystemVoice() {
        assertEquals(
            TtsRoute.SYSTEM,
            route(TtsEngineChoice.AUTO, systemReady = true, systemJapanese = true, builtinReady = true),
        )
        assertEquals(
            TtsRoute.SYSTEM,
            route(TtsEngineChoice.AUTO, systemReady = true, systemJapanese = true, builtinReady = false),
        )
    }

    @Test
    fun autoFallsBackToBuiltinWithoutJapaneseSystemVoice() {
        assertEquals(
            TtsRoute.BUILTIN,
            route(TtsEngineChoice.AUTO, systemReady = true, systemJapanese = false, builtinReady = true),
        )
        assertEquals(
            TtsRoute.BUILTIN,
            route(TtsEngineChoice.AUTO, systemReady = false, systemJapanese = false, builtinReady = true),
        )
    }

    @Test
    fun autoStaysSilentWithNeitherJapaneseSystemNorBuiltin() {
        // A non-Japanese system voice must not read Japanese text aloud.
        assertEquals(
            TtsRoute.NONE,
            route(TtsEngineChoice.AUTO, systemReady = true, systemJapanese = false, builtinReady = false),
        )
        assertEquals(TtsRoute.NONE, route(TtsEngineChoice.AUTO))
    }

    @Test
    fun systemChoiceIsSystemOnly() {
        assertEquals(
            TtsRoute.SYSTEM,
            route(TtsEngineChoice.SYSTEM, systemReady = true, systemJapanese = false, builtinReady = true),
        )
        assertEquals(
            TtsRoute.NONE,
            route(TtsEngineChoice.SYSTEM, systemReady = false, builtinReady = true),
        )
    }

    @Test
    fun builtinChoiceIsBuiltinOnly() {
        assertEquals(
            TtsRoute.BUILTIN,
            route(TtsEngineChoice.BUILTIN, systemReady = true, systemJapanese = true, builtinReady = true),
        )
        assertEquals(
            TtsRoute.NONE,
            route(TtsEngineChoice.BUILTIN, systemReady = true, systemJapanese = true, builtinReady = false),
        )
    }

    @Test
    fun captionsOnlyNeedsBothVoicesMissing() {
        // A Japanese system voice alone is enough to speak.
        assertEquals(false, TtsRouting.captionsOnly(systemJapanese = true, builtinPresent = false))
        assertEquals(false, TtsRouting.captionsOnly(systemJapanese = true, builtinPresent = true))
        // A downloaded built-in pack alone is enough too.
        assertEquals(false, TtsRouting.captionsOnly(systemJapanese = false, builtinPresent = true))
        // Neither: replies stay captions only (the Setup warning's condition).
        assertEquals(true, TtsRouting.captionsOnly(systemJapanese = false, builtinPresent = false))
    }

    @Test
    fun silentReasonExplainsOnlyWhenSilent() {
        // A voice exists: no reason to show.
        assertEquals(null, TtsRouting.silentReason(
            TtsEngineChoice.AUTO, systemReady = true, systemJapanese = true, builtinReady = false, builtinPresent = false))
        assertEquals(null, TtsRouting.silentReason(
            TtsEngineChoice.BUILTIN, systemReady = false, systemJapanese = false, builtinReady = true, builtinPresent = true))
        // AUTO with nothing Japanese at all: say so, and point at the download.
        assertEquals(
            "日本語の音声が無いため、字幕のみで表示しています（設定から内蔵音声のモデルをダウンロードできます）",
            TtsRouting.silentReason(
                TtsEngineChoice.AUTO, systemReady = true, systemJapanese = false, builtinReady = false, builtinPresent = false),
        )
        // AUTO with a pack on disk that won't load is a different problem.
        assertEquals(
            "内蔵音声を読み込めないため、字幕のみで表示しています",
            TtsRouting.silentReason(
                TtsEngineChoice.AUTO, systemReady = true, systemJapanese = false, builtinReady = false, builtinPresent = true),
        )
        // SYSTEM chosen but the engine isn't up.
        assertEquals(
            "読み上げエンジンの準備ができていないため、字幕のみで表示しています",
            TtsRouting.silentReason(
                TtsEngineChoice.SYSTEM, systemReady = false, systemJapanese = false, builtinReady = true, builtinPresent = true),
        )
        // BUILTIN chosen but the pack was never downloaded.
        assertEquals(
            "内蔵音声のモデルが無いため、字幕のみで表示しています（設定からダウンロードできます）",
            TtsRouting.silentReason(
                TtsEngineChoice.BUILTIN, systemReady = true, systemJapanese = true, builtinReady = false, builtinPresent = false),
        )
    }

    @Test
    fun namesRoundTripAndDefault() {
        assertEquals(TtsEngineChoice.BUILTIN, TtsEngineChoice.fromName("BUILTIN"))
        assertEquals(TtsEngineChoice.SYSTEM, TtsEngineChoice.fromName("SYSTEM"))
        assertEquals(TtsEngineChoice.AUTO, TtsEngineChoice.fromName(null))
        assertEquals(TtsEngineChoice.AUTO, TtsEngineChoice.fromName("bogus"))
        assertEquals(BuiltinVoice.MELO, BuiltinVoice.fromName("MELO"))
        assertEquals(BuiltinVoice.MELO, BuiltinVoice.fromName(null))
        assertEquals(BuiltinVoice.MELO, BuiltinVoice.fromName("PIPER"))
    }

    @Test
    fun sentencesSplitAtJapanesePunctuation() {
        assertEquals(
            listOf("こんにちは。", "今日は良い天気ですね。", "明日は雨かもしれません"),
            NeuralVoice.firstChunks("こんにちは。今日は良い天気ですね。明日は雨かもしれません"),
        )
        assertEquals(emptyList<String>(), NeuralVoice.firstChunks("  "))
    }
}

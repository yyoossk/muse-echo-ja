package com.rusty.museecho.gadget

/** Which speech engine the user picked in Setup. Stored by [Enum.name]. */
enum class TtsEngineChoice {
    /** The system TTS engine, but only when it can speak Japanese. */
    AUTO,

    /** The system TTS engine only. */
    SYSTEM;

    companion object {
        fun fromName(name: String?): TtsEngineChoice =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

/** Where one utterance will actually be spoken. */
enum class TtsRoute { SYSTEM, NONE }

/**
 * The engine-selection decision, kept pure so it can be unit-tested.
 *
 * Speech is the system TTS engine only (the built-in neural voice was
 * removed: its Japanese output was incorrect on real hardware). AUTO
 * trusts the system engine only when it can speak Japanese — a
 * non-Japanese system voice must not read Japanese text aloud — while
 * SYSTEM takes the engine as it is. With nothing usable the gadget
 * stays silent (captions only).
 */
object TtsRouting {
    fun route(
        choice: TtsEngineChoice,
        systemReady: Boolean,
        systemJapanese: Boolean,
    ): TtsRoute = when (choice) {
        TtsEngineChoice.AUTO -> if (systemJapanese) TtsRoute.SYSTEM else TtsRoute.NONE
        TtsEngineChoice.SYSTEM -> if (systemReady) TtsRoute.SYSTEM else TtsRoute.NONE
    }

    /**
     * True when the system engine can't speak Japanese: replies stay
     * captions-only, so Setup's 動作 section warns from this same fact
     * and the warning can't drift away from the routing behaviour.
     */
    fun captionsOnly(systemJapanese: Boolean): Boolean = !systemJapanese

    /**
     * Why nothing will be spoken, in one caption line — or null when the
     * utterance does have a voice. Derived from the same facts [route]
     * decides on, so the explanation can't drift from the behaviour.
     */
    fun silentReason(
        choice: TtsEngineChoice,
        systemReady: Boolean,
        systemJapanese: Boolean,
    ): String? {
        if (route(choice, systemReady, systemJapanese) != TtsRoute.NONE) return null
        return when (choice) {
            TtsEngineChoice.AUTO ->
                "日本語の音声が無いため、字幕のみで表示しています"
            TtsEngineChoice.SYSTEM ->
                "読み上げエンジンの準備ができていないため、字幕のみで表示しています"
        }
    }
}

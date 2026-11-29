package com.rusty.museecho.gadget

/** Which speech engine the user picked in Setup. Stored by [Enum.name]. */
enum class TtsEngineChoice {
    /** System TTS when it can speak Japanese, otherwise the built-in voice. */
    AUTO,

    /** The system TTS engine only (the behaviour before the built-in voice). */
    SYSTEM,

    /** The built-in neural voice only. */
    BUILTIN;

    companion object {
        fun fromName(name: String?): TtsEngineChoice =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

/** Where one utterance will actually be spoken. */
enum class TtsRoute { SYSTEM, BUILTIN, NONE }

/**
 * The engine-selection decision, kept pure so it can be unit-tested.
 *
 * AUTO prefers a Japanese-capable system engine; without one it uses the
 * built-in voice, and with neither it stays silent (captions only) rather
 * than reading Japanese text with a non-Japanese system voice.
 */
object TtsRouting {
    fun route(
        choice: TtsEngineChoice,
        systemReady: Boolean,
        systemJapanese: Boolean,
        builtinReady: Boolean,
    ): TtsRoute = when (choice) {
        TtsEngineChoice.AUTO -> when {
            systemJapanese -> TtsRoute.SYSTEM
            builtinReady -> TtsRoute.BUILTIN
            else -> TtsRoute.NONE
        }
        TtsEngineChoice.SYSTEM -> if (systemReady) TtsRoute.SYSTEM else TtsRoute.NONE
        TtsEngineChoice.BUILTIN -> if (builtinReady) TtsRoute.BUILTIN else TtsRoute.NONE
    }

    /**
     * True when no Japanese voice exists on the device at all: the system
     * engine can't speak Japanese and no built-in voice pack is downloaded.
     * In AUTO that is exactly the [TtsRoute.NONE] case (replies stay
     * captions-only), so Setup's 動作 section warns from this same pair of
     * facts and the warning can't drift away from the routing behaviour.
     * [builtinPresent] is the on-disk pack check ([TtsModel.present]); a
     * pack that is present but fails to load is a different problem and
     * doesn't belong in this warning.
     */
    fun captionsOnly(systemJapanese: Boolean, builtinPresent: Boolean): Boolean =
        !systemJapanese && !builtinPresent
}

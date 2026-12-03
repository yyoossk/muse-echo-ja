package com.rusty.museecho.gadget

/**
 * The speech-segment gate's false-trigger backoff (round-9
 * lightweighting). [SpeechSegmentGate] keeps a lone loud chunk from
 * ever reaching Vosk, but a room that keeps producing sustained
 * noise segments (a TV, a radio) still opens it again and again,
 * and each opening costs a recogniser reset and a decode window.
 * When wakes keep ending with NO speech heard — the service's
 * no-speech-wake signal — this backoff temporarily asks the gate
 * for a longer sustained segment before it opens, so the room's
 * noise has to prove itself for longer; real speech, which is
 * sustained by nature, still opens it, and the first heard speech
 * (or simply five quiet minutes) relaxes the gate back to its base
 * requirement.
 *
 * Pure and unit-tested: the clock is the caller's.
 */
class GateBackoff {
    private var consecutiveNoSpeech = 0
    private var tightenedUntilMs = 0L

    /** One more wake that heard no speech: at [TRIGGER_COUNT] in a row the gate tightens for [WINDOW_MS]. */
    fun onNoSpeechWake(nowMs: Long) {
        // A lapsed window resets the count before this wake counts
        // (the same auto-relax sustainedBoost applies).
        if (tightenedUntilMs != 0L && nowMs >= tightenedUntilMs) {
            consecutiveNoSpeech = 0
            tightenedUntilMs = 0L
        }
        consecutiveNoSpeech++
        if (consecutiveNoSpeech >= TRIGGER_COUNT) {
            // Each further no-speech wake extends the window.
            tightenedUntilMs = nowMs + WINDOW_MS
        }
    }

    /** Speech was actually heard: the streak and the tightening end immediately. */
    fun onSpeech() {
        consecutiveNoSpeech = 0
        tightenedUntilMs = 0L
    }

    /**
     * The extra sustained frames the gate should require right now:
     * [BOOST] while tightened, 0 otherwise. Once the window has
     * lapsed the count resets, so the next tightening needs a fresh
     * run of no-speech wakes.
     */
    fun sustainedBoost(nowMs: Long): Int {
        if (tightenedUntilMs == 0L) return 0
        if (nowMs >= tightenedUntilMs) {
            consecutiveNoSpeech = 0
            tightenedUntilMs = 0L
            return 0
        }
        return BOOST
    }

    companion object {
        /** Consecutive no-speech wakes that earn the tightening. */
        const val TRIGGER_COUNT = 2

        /** How long one tightening lasts (extended by each further no-speech wake). */
        const val WINDOW_MS = 5 * 60_000L

        /** Extra sustained chunks the gate requires while tightened. */
        const val BOOST = 2
    }
}

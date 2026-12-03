package com.rusty.museecho.gadget

/**
 * The pre-Vosk speech-segment gate (round-7 lightweighting).
 *
 * The wake listener already had a volume gate ([WakeGate]): a
 * single loud chunk opened the feed to Vosk. One loud chunk is
 * also what a door closing, a cup set down hard or a TV burst
 * looks like, and each false opening costs a recogniser reset, a
 * pre-roll replay and [WakeWord.HOLD_MS] of decoding. This gate
 * sits on the INPUT side, in front of that: a chunk is only fed
 * once the sound has proven to be a sustained segment — at least
 * [sustainedFrames] consecutive chunks above the caller's speech
 * threshold (the listener's existing [WakeGate] judgement against
 * the sensitivity's floor and the learned room floor; neither the
 * wake words nor any threshold changes). Isolated blips never
 * open it, so silence — and everything that is not sustained
 * speech — never reaches Vosk at all.
 *
 * The onset is not clipped by the wait: when the gate opens, the
 * caller replays its pre-roll ring first (the listener keeps
 * [preRollFrames] chunks of it, exactly the ring this gate is
 * sized to match), so the first syllable that started the segment
 * is heard whole. Once open, the gate stays open through short
 * pauses ([hangoverFrames] of quiet) so a phrase's natural gaps
 * don't close it mid-word.
 *
 * This is a feed decision only. Whether a finished utterance is
 * accepted as the wake phrase is still [WakeAcceptance]'s and the
 * listener's confidence logic, untouched. Pure and unit-tested.
 */
class SpeechSegmentGate(
    /** Consecutive speech chunks a segment needs before the gate opens (3 × 100 ms chunks). */
    private val sustainedFrames: Int = DEFAULT_SUSTAINED_FRAMES,
    /** Chunks of pre-roll the caller replays when the gate opens, so the onset survives. */
    val preRollFrames: Int = DEFAULT_PRE_ROLL_FRAMES,
    /** Quiet chunks the open gate tolerates before closing (a phrase's internal pauses). */
    private val hangoverFrames: Int = DEFAULT_HANGOVER_FRAMES,
) {
    /** What one frame's judgement means for the feed. */
    enum class Decision {
        /** The gate is closed: this frame is not fed. */
        BLOCKED,

        /** This frame opens the gate: replay the pre-roll, then feed from here. */
        OPENED,

        /** The gate is open: feed this frame. */
        FEEDING,
    }

    private var consecutiveSpeech = 0
    private var quietWhileOpen = 0

    /** True while a proven segment is being fed. */
    var isOpen: Boolean = false
        private set

    /**
     * Extra sustained chunks currently required before the gate
     * opens (round-9 lightweighting, see [GateBackoff]): the false-
     * trigger backoff raises this after repeated no-speech wakes.
     * The effective requirement is [sustainedFrames] + this, capped
     * at [MAX_SUSTAINED_FRAMES]; at the default 0 the gate behaves
     * exactly as it always has.
     */
    var sustainedBoost: Int = 0

    /** How many pre-roll chunks the caller should replay on the frame that returns [Decision.OPENED]. */
    fun preRollToReplay(): Int = if (isOpen) preRollFrames else 0

    /**
     * Judge one chunk: [speech] is the caller's existing per-chunk
     * speech judgement (in the listener, [WakeGate.isLoud] against
     * the sensitivity and the room floor). Returns whether this
     * chunk may go to the recogniser — see [Decision].
     */
    fun onFrame(speech: Boolean): Decision {
        if (isOpen) {
            if (speech) {
                quietWhileOpen = 0
                return Decision.FEEDING
            }
            quietWhileOpen++
            if (quietWhileOpen > hangoverFrames) {
                close()
                return Decision.BLOCKED
            }
            return Decision.FEEDING
        }
        if (!speech) {
            consecutiveSpeech = 0
            return Decision.BLOCKED
        }
        consecutiveSpeech++
        if (consecutiveSpeech < (sustainedFrames + sustainedBoost).coerceAtMost(MAX_SUSTAINED_FRAMES)) return Decision.BLOCKED
        isOpen = true
        quietWhileOpen = 0
        return Decision.OPENED
    }

    /** Back to closed (the listener paused, the microphone changed hands, a wake fired). */
    fun reset() {
        close()
        consecutiveSpeech = 0
    }

    private fun close() {
        isOpen = false
        consecutiveSpeech = 0
        quietWhileOpen = 0
    }

    companion object {
        /** 3 × 100 ms chunks: a blip is shorter, a spoken word's onset is not. */
        const val DEFAULT_SUSTAINED_FRAMES = 3

        /** Matches the listener's pre-roll ring (WakeWord's ChunkRing sizing, WakeMemory). */
        const val DEFAULT_PRE_ROLL_FRAMES = 8

        /** ~2.5 s of quiet closes the gate — the listener's existing HOLD_MS, in 100 ms chunks. */
        const val DEFAULT_HANGOVER_FRAMES = 25

        /** The effective sustained requirement never exceeds this, however large a boost is set. */
        const val MAX_SUSTAINED_FRAMES = 8
    }
}

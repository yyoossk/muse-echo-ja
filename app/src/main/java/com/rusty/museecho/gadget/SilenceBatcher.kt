package com.rusty.museecho.gadget

/**
 * Batching for pure-silence frames on the wake listener's feed path
 * (round-10 lightweighting).
 *
 * While the segment gate holds the feed open, most of what the
 * microphone hears is silence between and after words, and every
 * 100 ms chunk used to cost its own `acceptWaveForm` JNI call into
 * Vosk. Vosk is stream-based: it consumes a byte stream, and the
 * samples are identical whether they arrive in one call or four, so
 * consecutive pure-silence chunks can be buffered and handed over in
 * one call without changing any recognition result. Speech chunks
 * are never batched: the frame that carries sound flushes whatever
 * silence is buffered (in order) and then goes through the ordinary
 * per-frame path, so final-result checks still happen on exactly
 * the frames they happened on before.
 *
 * The batch is bounded ([MAX_CHUNKS]): a long silence still flushes
 * every [MAX_CHUNKS] chunks, so Vosk's endpointer finalises a
 * finished utterance at most that much later than it used to (the
 * final-result check runs on the flush frame).
 *
 * "Pure silence" is the caller's call, made with the existing
 * energy classification (the chunk's RMS under
 * [VoiceTrim.SPEECH_RMS_MIN] — the floor every other stage already
 * treats as silence, see [StreamSilence]). This class only decides
 * the batching; it is pure and unit-tested.
 */
class SilenceBatcher(private val maxChunks: Int = MAX_CHUNKS) {

    /** What the caller should do with the frame it just classified. */
    enum class Action {
        /** Hold the frame in the batch buffer; do not feed it (or check for a result) yet. */
        BUFFER,

        /** Feed the buffered frames first (in order), then this frame, then check for a result. */
        FEED,
    }

    /** Silence frames currently held in the caller's batch buffer. */
    var pending: Int = 0
        private set

    /**
     * Decide for one frame: [silent] is the caller's pure-silence
     * classification of THIS frame. A silent frame is buffered
     * until the batch is full; a non-silent frame always feeds
     * (flushing the batch ahead of itself).
     */
    fun onFrame(silent: Boolean): Action {
        if (!silent) {
            pending = 0
            return Action.FEED
        }
        if (pending >= maxChunks) {
            // The batch is full: this frame flushes it (and rides
            // along), so a finished utterance's trailing silence
            // reaches the endpointer within one batch window.
            pending = 0
            return Action.FEED
        }
        pending++
        return Action.BUFFER
    }

    /** Drop the batch bookkeeping (the recogniser was reset; its buffered silence is moot). */
    fun reset() {
        pending = 0
    }

    companion object {
        /** 100 ms chunks per batch at most: a flush at least every 400 ms of pure silence. */
        const val MAX_CHUNKS = 4
    }
}

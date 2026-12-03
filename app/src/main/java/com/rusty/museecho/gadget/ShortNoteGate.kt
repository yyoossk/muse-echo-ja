package com.rusty.museecho.gadget

/**
 * Decides whether a voice note takes the streamed transcription
 * path or the one-shot path (round-6 lightweighting).
 *
 * Streaming pays off when the note is long: the head is decoded
 * while the user is still talking. For a short note it is pure
 * overhead — a stream open (gate claim, :stt handshake), per-segment
 * staging and IPC, all to decode a couple of seconds. So sealed
 * segments are buffered here first; only when the buffered speech
 * reaches [THRESHOLD_BYTES] does the gate ask the caller to open
 * the stream and hand over everything buffered so far. A note that
 * ends below the threshold is finished as one buffer and decoded
 * in a single one-shot call — no stream was ever opened.
 *
 * The threshold lives here, in one tested place: [THRESHOLD_BYTES]
 * of sealed speech. Sealed segments have their silence already
 * dropped by the live trim, and PCM runs at 32,000 bytes/second,
 * so the threshold is ~5 s of actual speech.
 *
 * State machine: BUFFERING → (threshold reached) → OPENING →
 * STREAMING (the stream opened) or DECLINED (it couldn't) — and
 * [finish] closes the gate from any state. While OPENING, segments
 * keep buffering; [streamOpened] hands back the ones that arrived
 * during the open. After DECLINED everything keeps buffering and
 * the note finishes one-shot. All methods are synchronized; the
 * recorder thread offers, the service opens and finishes.
 */
class ShortNoteGate(private val thresholdBytes: Int = THRESHOLD_BYTES) {

    sealed interface Offer {
        /** Nothing to forward: the segment was buffered (or the note is not streaming). */
        data object Buffered : Offer

        /** First threshold trip: open the stream, then forward [buffered] (and whatever [streamOpened] returns). */
        data class OpenStream(val buffered: List<ByteArray>) : Offer

        /** The stream is open: forward [segment] to it now. */
        data class Forward(val segment: ByteArray) : Offer
    }

    sealed interface Finish {
        /** The note streamed; finish the stream with the recorder's tail as usual. */
        data object Streamed : Finish

        /** The note never streamed: [pcm] is the whole note (buffered segments + tail). */
        data class OneShot(val pcm: ByteArray) : Finish
    }

    private enum class State { BUFFERING, OPENING, STREAMING, DECLINED, CLOSED }

    private var state = State.BUFFERING
    private val buffer = mutableListOf<ByteArray>()
    private var bufferedBytes = 0
    private var flushedCount = 0

    /** Sealed speech so far, in bytes (diagnostics/tests). */
    val pendingBytes: Int get() = synchronized(this) { bufferedBytes }

    @Synchronized
    fun offer(segment: ByteArray): Offer {
        if (segment.isEmpty() || state == State.CLOSED) return Offer.Buffered
        return when (state) {
            State.BUFFERING -> {
                buffer.add(segment)
                bufferedBytes += segment.size
                if (bufferedBytes >= thresholdBytes) {
                    state = State.OPENING
                    flushedCount = buffer.size
                    Offer.OpenStream(buffer.toList())
                } else {
                    Offer.Buffered
                }
            }
            State.OPENING, State.DECLINED -> {
                buffer.add(segment)
                bufferedBytes += segment.size
                Offer.Buffered
            }
            State.STREAMING -> Offer.Forward(segment)
            State.CLOSED -> Offer.Buffered
        }
    }

    /**
     * The stream the caller opened for the [Offer.OpenStream] trip
     * is ready: returns the segments buffered while it was opening,
     * or null when the gate has moved on (finished meanwhile) and
     * the caller must abandon the stream it opened.
     */
    @Synchronized
    fun streamOpened(): List<ByteArray>? {
        if (state != State.OPENING) return null
        state = State.STREAMING
        val extra = buffer.drop(flushedCount)
        buffer.clear()
        bufferedBytes = 0
        flushedCount = 0
        return extra
    }

    /** The stream couldn't be opened: keep buffering; the note will finish one-shot. */
    @Synchronized
    fun streamDeclined() {
        if (state == State.OPENING) state = State.DECLINED
    }

    /** True once [finish] has run (an in-flight stream open must abandon its stream). */
    @Synchronized
    fun isClosed(): Boolean = state == State.CLOSED

    /**
     * End the note with the recorder's [tail]. Streamed notes finish
     * through their stream; anything else gets the whole note back
     * as one buffer (buffered segments followed by the tail, in
     * order) for the one-shot decode.
     */
    @Synchronized
    fun finish(tail: ByteArray): Finish {
        val was = state
        state = State.CLOSED
        if (was == State.STREAMING) return Finish.Streamed
        var size = tail.size
        for (s in buffer) size += s.size
        val out = ByteArray(size)
        var pos = 0
        for (s in buffer) {
            System.arraycopy(s, 0, out, pos, s.size)
            pos += s.size
        }
        System.arraycopy(tail, 0, out, pos, tail.size)
        buffer.clear()
        bufferedBytes = 0
        return Finish.OneShot(out)
    }

    companion object {
        /** ~5 s of speech: PCM 16 kHz / 16-bit / mono runs at 32,000 bytes per second. */
        const val THRESHOLD_BYTES = 160_000
    }
}

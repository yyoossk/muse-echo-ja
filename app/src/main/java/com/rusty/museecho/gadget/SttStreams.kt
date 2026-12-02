package com.rusty.museecho.gadget

/**
 * The :stt side's bookkeeping for streamed transcription
 * (round-3 lightweighting, the recording/recognition overlap):
 * while a long note is still being recorded, its sealed head is
 * already being decoded here, part by part; this class holds each
 * in-flight stream's part texts in arrival order and joins them
 * when the final part lands.
 *
 * Pure and unit-tested; [SttService] owns one instance and feeds it
 * decoded texts, [SenseVoice] (main process) drives the protocol.
 * A stream that is cancelled (the user talked over it) or whose
 * client goes away is dropped whole — its text is never delivered,
 * matching the non-streamed path's cancel shape. Streams are
 * bounded: a part arriving for an unknown or finished id starts
 * nothing, and at most [MAX_STREAMS] streams are held (in practice
 * there is exactly one note at a time; the bound is a leak guard).
 */
class SttStreams(private val maxStreams: Int = MAX_STREAMS) {
    private val parts = LinkedHashMap<Int, MutableList<String>>()
    private val cancelled = CancelTracker()

    /** Open a stream for request [id]; false when [id] is already open or was cancelled. */
    @Synchronized
    fun begin(id: Int): Boolean {
        if (cancelled.isCancelled(id)) return false
        if (parts.containsKey(id)) return false
        while (parts.size >= maxStreams) {
            // Leak guard: the oldest stream's client is gone; drop it.
            val eldest = parts.keys.firstOrNull() ?: break
            parts.remove(eldest)
        }
        parts[id] = mutableListOf()
        return true
    }

    /** Record one decoded [text] part for [id], in order. False when the stream isn't open (unknown/cancelled/finished). */
    @Synchronized
    fun addPart(id: Int, text: String): Boolean {
        val list = parts[id] ?: return false
        list.add(text)
        return true
    }

    /**
     * Close stream [id] with its final part's [text] ("" when the
     * note ended exactly on a part boundary) and return the whole
     * note's text, parts joined in order. Null when the stream
     * isn't open — the caller treats that as a failed transcription
     * (the note falls back to audio, as always).
     */
    @Synchronized
    fun finish(id: Int, text: String): String? {
        val list = parts.remove(id) ?: return null
        list.add(text)
        return VoiceChunks.joinTexts(list)
    }

    /** Drop stream [id] without delivering anything (cancelled by the client). */
    @Synchronized
    fun cancel(id: Int) {
        parts.remove(id)
        cancelled.mark(id)
    }

    /** Whether stream [id] is currently open. */
    @Synchronized
    fun isOpen(id: Int): Boolean = parts.containsKey(id)

    /** Open stream count (tests/diagnostics). */
    @Synchronized
    fun openCount(): Int = parts.size

    companion object {
        const val MAX_STREAMS = 4
    }
}

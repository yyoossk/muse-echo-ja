package com.rusty.museecho.gadget

/**
 * A growable byte buffer for recorded PCM that the owner keeps and
 * reuses across notes (round-2 lightweighting: the recording path used
 * to grow a fresh ByteArrayOutputStream per note and copy it several
 * times on the way out — BAOS growth copies, toByteArray, the WAV
 * wrap, the transcription's header strip). One buffer, kept at the
 * largest size it has ever needed:
 *
 *  - [reset] empties it without giving the capacity back, so the next
 *    note reuses the same array instead of allocating a new one.
 *  - [truncate] shortens it in place, which is what the live silence
 *    trim needs (dropping frames off the tail must not copy the rest).
 *  - [toByteArray] is the single copy out, taken once when the note is
 *    finished.
 *
 * Not thread-safe; the recorder's worker thread writes and the
 * stopping thread reads after joining the worker, as before.
 */
class PcmBuffer(initialCapacity: Int = 32_768) {
    private var buf = ByteArray(initialCapacity)

    var size: Int = 0
        private set

    fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        ensure(size + length)
        System.arraycopy(bytes, offset, buf, size, length)
        size += length
    }

    /** Drop everything past [newSize] bytes (a no-op when [newSize] is not smaller). */
    fun truncate(newSize: Int) {
        if (newSize < size) size = maxOf(newSize, 0)
    }

    /**
     * Drop the first [count] bytes, shifting the rest down in place
     * (round-3 lightweighting: the live-trimmed note hands its sealed
     * head to the recogniser while recording continues — the head
     * leaves the buffer without a copy of the whole note). The
     * capacity is kept, like everywhere else here.
     */
    fun dropFront(count: Int) {
        val n = count.coerceIn(0, size)
        if (n == 0) return
        System.arraycopy(buf, n, buf, 0, size - n)
        size -= n
    }

    /** The first [count] bytes as a fresh array (the sealed head leaving; see [dropFront]). */
    fun head(count: Int): ByteArray = buf.copyOf(count.coerceIn(0, size))

    /** Empty the buffer, keeping its capacity for the next note. */
    fun reset() {
        size = 0
    }

    /** The buffered bytes as a fresh array — the one copy out. */
    fun toByteArray(): ByteArray = buf.copyOf(size)

    private fun ensure(needed: Int) {
        if (needed <= buf.size) return
        var cap = buf.size
        while (cap < needed) cap = cap * 2 + 1024
        buf = buf.copyOf(cap)
    }
}

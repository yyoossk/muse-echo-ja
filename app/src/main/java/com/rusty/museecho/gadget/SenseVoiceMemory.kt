package com.rusty.museecho.gadget

/**
 * Memory decisions for the on-device SenseVoice recogniser (keep it
 * resident for fast starts, but bounded — released under system
 * memory pressure or after an idle, and a decode is skipped only
 * when memory is critically low). Pure and unit-tested; the Android
 * side (SenseVoiceEngine / SttService) only supplies the readings.
 */
object SenseVoiceMemory {
    /**
     * The "memory is tight" line for the IDLE bound only (see
     * [idleBoundMs]): below this much available memory a resident
     * recogniser is handed back sooner. It no longer gates decodes
     * (see [CRITICAL_AVAILABLE_BYTES]).
     */
    const val LOW_AVAILABLE_BYTES = 256L * 1024 * 1024

    /**
     * Below this much available memory, a transcription attempt is
     * skipped and the note goes as audio. This is the ONLY memory
     * gate on a decode now. The previous gate skipped the attempt
     * whenever the system's low-memory flag was set OR availability
     * fell under 256 MB — on a 1 GB device with the dashboard
     * resident (the Echo Show 5) one of those was true almost all
     * the time, so on-device transcription silently never ran even
     * with the model installed and verified, and every note went to
     * the server's transcription (which hears Japanese as English).
     * Attempting is strictly better than never attempting: the
     * decode runs in the sacrificial :stt process, and if the
     * system kills it under pressure the note still falls back to
     * audio, exactly as a skip would have sent it.
     */
    const val CRITICAL_AVAILABLE_BYTES = 128L * 1024 * 1024

    /**
     * A resident recogniser unused for this long is released
     * (3 minutes; round 2 shortened the first round's 10 — the model
     * is the biggest resident cost in the :stt process, and a reload
     * is a few seconds, paid only by the first note after an idle).
     */
    const val IDLE_RELEASE_MS = 3 * 60_000L

    /**
     * The idle bound when available memory is already below
     * [LOW_AVAILABLE_BYTES]: a resident recogniser the device can't
     * afford is released after half a minute unused, not three
     * minutes.
     */
    const val IDLE_RELEASE_LOW_MEMORY_MS = 30_000L

    // android.content.ComponentCallbacks2 trim levels, mirrored as
    // literals so this object stays plain-JVM testable.
    const val TRIM_RUNNING_CRITICAL = 15
    const val TRIM_MODERATE = 60

    /**
     * True when a decode should not start for memory reasons: only
     * when available memory is critically low (see
     * [CRITICAL_AVAILABLE_BYTES]). [lowMemory] is kept for signature
     * compatibility with the old gate; the system's low-memory flag
     * by itself no longer skips a decode — on a small device it is
     * set most of the time, which is exactly what silently disabled
     * transcription (see the constant's doc).
     */
    fun shouldFallback(availableBytes: Long, lowMemory: Boolean): Boolean =
        availableBytes < CRITICAL_AVAILABLE_BYTES

    /** True when a system trim-memory signal should release the resident recogniser. */
    fun shouldReleaseForTrim(level: Int): Boolean =
        level >= TRIM_MODERATE || level == TRIM_RUNNING_CRITICAL

    /** The idle bound for the current memory situation. */
    fun idleBoundMs(availableBytes: Long): Long =
        if (availableBytes < LOW_AVAILABLE_BYTES) IDLE_RELEASE_LOW_MEMORY_MS else IDLE_RELEASE_MS

    /** True when the recogniser has sat unused past the idle bound. */
    fun idleExpired(lastUsedMs: Long, nowMs: Long): Boolean =
        idleExpired(lastUsedMs, nowMs, Long.MAX_VALUE)

    /** True when the recogniser has sat unused past the idle bound for [availableBytes]. */
    fun idleExpired(lastUsedMs: Long, nowMs: Long, availableBytes: Long): Boolean =
        lastUsedMs > 0L && nowMs - lastUsedMs >= idleBoundMs(availableBytes)
}

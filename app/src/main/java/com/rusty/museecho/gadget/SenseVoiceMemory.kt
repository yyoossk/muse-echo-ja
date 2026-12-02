package com.rusty.museecho.gadget

/**
 * Memory decisions for the on-device SenseVoice recogniser (keep it
 * resident for fast starts, but bounded — released under system
 * memory pressure or after an idle, and never loaded when memory is
 * already tight). Pure and unit-tested; the Android side
 * (SenseVoiceEngine / SttService) only supplies the readings.
 */
object SenseVoiceMemory {
    /**
     * Below this much available memory, a transcription attempt is
     * skipped (and the recogniser released): the model alone is
     * 239 MB on disk and needs several hundred MB resident, so
     * starting a decode here risks the process on a 1–1.5 GB device.
     * The note then goes as audio, exactly as before transcription
     * existed.
     */
    const val LOW_AVAILABLE_BYTES = 256L * 1024 * 1024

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

    /** True when a decode should not start (or continue to be held) for memory reasons. */
    fun shouldFallback(availableBytes: Long, lowMemory: Boolean): Boolean =
        lowMemory || availableBytes < LOW_AVAILABLE_BYTES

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

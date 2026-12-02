package com.rusty.museecho.gadget

/**
 * Memory decisions for the on-device SenseVoice recogniser (speed
 * fixes: keep it resident for fast starts, but bounded — released
 * under system memory pressure or after a long idle, and never loaded
 * when memory is already tight). Pure and unit-tested; the Android
 * side (SenseVoice / GadgetService) only supplies the readings.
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

    /** A resident recogniser unused for this long is released (10 minutes). */
    const val IDLE_RELEASE_MS = 10 * 60_000L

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

    /** True when the recogniser has sat unused past the idle bound. */
    fun idleExpired(lastUsedMs: Long, nowMs: Long): Boolean =
        lastUsedMs > 0L && nowMs - lastUsedMs >= IDLE_RELEASE_MS
}

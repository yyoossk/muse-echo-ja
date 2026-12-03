package com.rusty.museecho.gadget

/**
 * How a note's audio crosses to the :stt process (round-4
 * lightweighting). Writing every note and every stream part to a
 * cache file costs flash I/O and leaves files behind on crashes; on
 * API 27+ the audio rides an android.os.SharedMemory region instead —
 * the bytes are mapped, never written to disk. Older devices (and any
 * failure setting the region up) keep the cache-file path, which the
 * round-2 design already made safe.
 */
object SttTransport {
    /** SharedMemory exists from API 27; the app's minSdk is 26. */
    const val MIN_SDK = 27

    /** Whether to try shared memory for a payload of [sizeBytes] on [sdkInt]. */
    fun useSharedMemory(sdkInt: Int, sizeBytes: Int): Boolean =
        sdkInt >= MIN_SDK && sizeBytes > 0

    // -- Region reuse (round-10 lightweighting) ----------------------------

    /**
     * Staging regions are allocated once per process and reused
     * (see SenseVoice's region pool): a region's capacity is the
     * payload size rounded up to a [CAPACITY_STEP_BYTES] step, so
     * notes of similar size share one region instead of each note
     * paying a fresh ashmem allocation. The payload's true length
     * rides the message separately (SttProtocol.KEY_LENGTH) — the
     * region may be larger than the note it carries.
     */
    const val CAPACITY_STEP_BYTES = 256 * 1024

    /** How many freed regions the pool keeps for reuse; extras are closed on return. */
    const val MAX_POOLED_REGIONS = 2

    /** The capacity a fresh region gets for a payload of [sizeBytes] (≥ 1 step, step-rounded). */
    fun capacityFor(sizeBytes: Int): Int {
        if (sizeBytes <= 0) return CAPACITY_STEP_BYTES
        val steps = (sizeBytes + CAPACITY_STEP_BYTES - 1) / CAPACITY_STEP_BYTES
        return steps * CAPACITY_STEP_BYTES
    }

    /** Whether a returned region is kept when [freeCount] regions are already pooled. */
    fun poolKeeps(freeCount: Int): Boolean = freeCount < MAX_POOLED_REGIONS
}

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
}

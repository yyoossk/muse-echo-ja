package com.rusty.museecho.gadget

/**
 * Thermal awareness for the transcription decode (round-4
 * lightweighting). Decoding a note is the app's hottest work: four
 * threads of neural inference on a passively cooled tablet. When the
 * device reports thermal pressure (PowerManager's thermal status,
 * API 29+), the recognizer is built with fewer decode threads, and at
 * CRITICAL the resident recognizer is released outright so the device
 * can cool — the next note rebuilds it (with the capped thread count)
 * or falls back to audio if memory is also tight.
 *
 * The status values mirror android.os.PowerManager's thermal status
 * constants (NONE=0 … SHUTDOWN=6) so this decision stays pure and
 * unit-testable; the platform read lives in SttService.
 */
object ThermalPolicy {
    const val STATUS_NONE = 0
    const val STATUS_LIGHT = 1
    const val STATUS_MODERATE = 2
    const val STATUS_SEVERE = 3
    const val STATUS_CRITICAL = 4
    const val STATUS_EMERGENCY = 5
    const val STATUS_SHUTDOWN = 6

    /**
     * The decode-thread cap for a thermal [status]: full speed while
     * cool, one thread less under moderate pressure, the minimum the
     * config allows once severe. Never raises the count the note's
     * own sizing chose.
     */
    fun threadCap(status: Int, threads: Int): Int = when {
        status >= STATUS_SEVERE -> minOf(threads, 2)
        status >= STATUS_MODERATE -> minOf(threads, 3)
        else -> threads
    }

    /** Whether a thermal status change should drop the resident recognizer so the device can cool. */
    fun shouldRelease(status: Int): Boolean = status >= STATUS_CRITICAL
}

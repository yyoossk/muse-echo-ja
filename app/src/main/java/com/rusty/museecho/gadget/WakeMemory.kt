package com.rusty.museecho.gadget

/**
 * The wake-word listener's memory trade-offs. On a 1 GB device (the
 * Echo Show) the Vosk model is the listener's big resident cost, and
 * its buffers ride on top. Low-memory mode gives memory back wherever
 * it can: the pre-roll ring shrinks, the microphone buffer stays at
 * the platform minimum, and — the big one — the model is unloaded
 * whenever listening stops, instead of staying cached for the next
 * start. The price is paid in latency: every start reloads the model
 * from disk, so the first call after a pause takes longer to hear.
 */
object WakeMemory {
    /** Chunks of pre-roll audio kept so a phrase's start isn't clipped. */
    fun preRollChunks(lowMemory: Boolean): Int = if (lowMemory) 2 else WakeWord.PRE_ROLL_CHUNKS

    /** The AudioRecord buffer size to request. */
    fun audioBufferBytes(minBuffer: Int, lowMemory: Boolean): Int =
        if (lowMemory) minBuffer else maxOf(minBuffer, 4096)

    /** Whether [WakeWord.stop] should also unload the model. */
    fun releaseModelOnStop(lowMemory: Boolean): Boolean = lowMemory
}

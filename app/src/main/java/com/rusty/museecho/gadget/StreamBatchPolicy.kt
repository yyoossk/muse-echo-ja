package com.rusty.museecho.gadget

/**
 * How much sealed speech the recorder accumulates before handing a
 * stream part to the transcription stream (round-9 lightweighting).
 *
 * The normal batch is [VoiceChunks.BATCH_FRAMES] (2 s). Under load —
 * the device reporting thermal pressure at [ThermalPolicy]'s
 * MODERATE or above, or the app under critical memory pressure —
 * each drain is a file write, an IPC and a decode start in the :stt
 * process, so the batch grows to [ENLARGED]: fewer, larger parts,
 * the same total audio, the same seams (the drain amount still
 * follows [VoiceChunks.streamDrainFrames]' chunk-cut rule). The
 * pause-boundary flush is unchanged, so a finished phrase still
 * goes out promptly even while enlarged.
 *
 * Pure and unit-tested; the platform reads (thermal status, trim
 * level) live in GadgetService.
 */
object StreamBatchPolicy {
    /** The batch on a cool, unpressured device: [VoiceChunks.BATCH_FRAMES] (2 s of frames). */
    const val NORMAL = VoiceChunks.BATCH_FRAMES

    /** The batch under thermal or memory pressure: 5 s of frames. */
    const val ENLARGED = 100

    /** The batch size for the device's current [thermalStatus] and memory pressure. */
    fun batchFrames(thermalStatus: Int, memoryCritical: Boolean): Int =
        if (thermalStatus >= ThermalPolicy.STATUS_MODERATE || memoryCritical) ENLARGED else NORMAL
}

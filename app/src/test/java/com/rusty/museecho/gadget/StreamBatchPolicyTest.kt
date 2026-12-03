package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/** The under-load stream batch policy (round-9 lightweighting, see [StreamBatchPolicy]). */
class StreamBatchPolicyTest {
    @Test
    fun coolAndUnpressuredIsNormal() {
        assertEquals(StreamBatchPolicy.NORMAL, StreamBatchPolicy.batchFrames(ThermalPolicy.STATUS_NONE, memoryCritical = false))
        assertEquals(StreamBatchPolicy.NORMAL, StreamBatchPolicy.batchFrames(ThermalPolicy.STATUS_LIGHT, memoryCritical = false))
        assertEquals(VoiceChunks.BATCH_FRAMES, StreamBatchPolicy.NORMAL)
    }

    @Test
    fun moderateHeatEnlarges() {
        assertEquals(StreamBatchPolicy.ENLARGED, StreamBatchPolicy.batchFrames(ThermalPolicy.STATUS_MODERATE, memoryCritical = false))
        assertEquals(StreamBatchPolicy.ENLARGED, StreamBatchPolicy.batchFrames(ThermalPolicy.STATUS_CRITICAL, memoryCritical = false))
    }

    @Test
    fun criticalMemoryEnlargesEvenWhenCool() {
        assertEquals(StreamBatchPolicy.ENLARGED, StreamBatchPolicy.batchFrames(ThermalPolicy.STATUS_NONE, memoryCritical = true))
    }

    @Test
    fun enlargedBatchDrainsFewerLargerParts() {
        // The batchFrames parameter of streamDrainFrames (round-9):
        // with the enlarged batch, 55 sealed frames mid-phrase are
        // still held (they would drain whole at the normal batch),
        // a full enlarged batch drains whole, and the total audio
        // handed over across drains is unchanged.
        val frameSamples = VoiceTrim.FRAME_SAMPLES
        fun rms(frames: Int) = DoubleArray(frames) { 100.0 }
        assertEquals(55, VoiceChunks.streamDrainFrames(55, rms(55), frameSamples, trailingSilenceFrames = 0))
        assertEquals(0, VoiceChunks.streamDrainFrames(55, rms(55), frameSamples, trailingSilenceFrames = 0, batchFrames = StreamBatchPolicy.ENLARGED))
        assertEquals(100, VoiceChunks.streamDrainFrames(100, rms(100), frameSamples, trailingSilenceFrames = 0, batchFrames = StreamBatchPolicy.ENLARGED))
        // A pause boundary still flushes early under the enlarged batch.
        assertEquals(20, VoiceChunks.streamDrainFrames(20, rms(20), frameSamples, trailingSilenceFrames = VoiceChunks.PAUSE_FRAMES, batchFrames = StreamBatchPolicy.ENLARGED))
    }
}

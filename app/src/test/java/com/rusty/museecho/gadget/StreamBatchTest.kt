package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The streaming cadence batching (round 4): stream parts go out at
 * ~2 s of sealed speech or at a pause boundary — never as the
 * per-buffer crumbs round 3 produced after its first drain.
 */
class StreamBatchTest {
    private val frameSamples = VoiceTrim.FRAME_SAMPLES

    private fun rms(frames: Int) = DoubleArray(frames) { 100.0 }

    @Test
    fun crumbsAreHeldBack() {
        // 0.5 s sealed, no pause yet: nothing is sent.
        assertEquals(0, VoiceChunks.streamDrainFrames(10, rms(10), frameSamples, trailingSilenceFrames = 0))
        // 1.5 s sealed, still mid-phrase: still batched.
        assertEquals(0, VoiceChunks.streamDrainFrames(30, rms(30), frameSamples, trailingSilenceFrames = 0))
    }

    @Test
    fun twoSecondsOfSpeechDrainWhole() {
        assertEquals(40, VoiceChunks.streamDrainFrames(40, rms(40), frameSamples, trailingSilenceFrames = 0))
        assertEquals(55, VoiceChunks.streamDrainFrames(55, rms(55), frameSamples, trailingSilenceFrames = 0))
    }

    @Test
    fun aPauseBoundaryFlushesEarly() {
        // 1 s of speech followed by a 0.5 s pause: the phrase goes
        // out now instead of waiting for the batch to fill.
        assertEquals(20, VoiceChunks.streamDrainFrames(20, rms(20), frameSamples, trailingSilenceFrames = VoiceChunks.PAUSE_FRAMES))
        // But even at a pause, less than the minimum part is held.
        assertEquals(0, VoiceChunks.streamDrainFrames(5, rms(5), frameSamples, trailingSilenceFrames = VoiceChunks.PAUSE_FRAMES))
    }

    @Test
    fun overlongHeadsAreCutAtTheChunkSeam() {
        // 20 s sealed in one go (a drain that was starved): the part
        // is cut at the quietest frame near the 15 s mark, like the
        // post-stop chunker would cut it.
        val frames = 400
        val energies = DoubleArray(frames) { 500.0 }
        energies[300] = 1.0 // the quiet frame at exactly 15 s
        val drained = VoiceChunks.streamDrainFrames(frames, energies, frameSamples, trailingSilenceFrames = 0)
        assertEquals(300, drained)
    }
}

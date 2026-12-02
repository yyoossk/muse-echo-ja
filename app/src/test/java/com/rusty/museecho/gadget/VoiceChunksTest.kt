package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chunked decoding for on-device transcription: a long note is cut at
 * the quietest frame near each 15 s mark and the chunk texts are
 * joined in order.
 */
class VoiceChunksTest {
    private val rate = VoiceRecorder.RATE

    @Test
    fun shortNoteIsOneChunk() {
        val pcm = ByteArray(10 * rate * 2)
        val chunks = VoiceChunks.split(pcm)
        assertEquals(1, chunks.size)
        assertTrue(pcm === chunks[0])
    }

    @Test
    fun rangesCoverEverythingAndStayBounded() {
        val total = 40 * rate
        val rms = DoubleArray(total / VoiceTrim.FRAME_SAMPLES) { 5000.0 }
        val ranges = VoiceChunks.splitRanges(total, rms, VoiceTrim.FRAME_SAMPLES)
        assertEquals(0, ranges.first().first)
        assertEquals(total, ranges.last().second)
        for (i in 1 until ranges.size) assertEquals(ranges[i - 1].second, ranges[i].first)
        val bound = VoiceChunks.MAX_CHUNK_SAMPLES + VoiceChunks.SEARCH_SAMPLES
        ranges.forEach { (s, e) -> assertTrue("chunk ${e - s} <= $bound", e - s <= bound) }
    }

    @Test
    fun cutLandsOnTheQuietFrame() {
        val total = 40 * rate
        val frames = total / VoiceTrim.FRAME_SAMPLES
        val rms = DoubleArray(frames) { 5000.0 }
        val quietFrame = 16 * rate / VoiceTrim.FRAME_SAMPLES // 16 s: inside the ±3 s search window
        rms[quietFrame] = 0.0
        val ranges = VoiceChunks.splitRanges(total, rms, VoiceTrim.FRAME_SAMPLES)
        assertEquals(quietFrame * VoiceTrim.FRAME_SAMPLES, ranges[0].second)
    }

    @Test
    fun splitProducesCoveringChunks() {
        // 40 s of quiet (RMS analysis still runs): chunks tile the input.
        val pcm = ByteArray(40 * rate * 2)
        val chunks = VoiceChunks.split(pcm)
        assertTrue(chunks.size >= 2)
        assertEquals(pcm.size, chunks.sumOf { it.size })
    }

    @Test
    fun joinTextsDropsBlanksAndConcatenates() {
        assertEquals(
            "こんにちは。天気は？",
            VoiceChunks.joinTexts(listOf(" こんにちは。", "", "  ", "天気は？ ")),
        )
        assertEquals("", VoiceChunks.joinTexts(listOf("", " ")))
        assertEquals("", VoiceChunks.joinTexts(emptyList()))
    }
}

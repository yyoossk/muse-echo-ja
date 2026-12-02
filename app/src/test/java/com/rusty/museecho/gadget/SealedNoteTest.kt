package com.rusty.museecho.gadget

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The recording/recognition overlap's foundations (round-3
 * lightweighting):
 *  - a live note's sealed head can be drained mid-recording and
 *    the note still finishes to exactly the same bytes as an
 *    undrained one;
 *  - the chunk splitter's ranges are contiguous — each starts
 *    where the previous ended — so no sample is ever decoded
 *    twice at a seam (the no-double-recognition proof);
 *  - the seal-drain sizing keeps a segment inside one decode
 *    chunk, cut where the after-the-fact splitter would cut.
 */
class SealedNoteTest {
    private val speech = 1_000.0
    private val quiet = 10.0

    private fun note() = LiveTrimmedNote(padFrames = 2, keptSilenceFrames = 3, longSilenceFrames = 5)

    /** Feed (tag, rms) frames of 4 bytes each, like LiveTrimmedNoteTest. */
    private fun feed(note: LiveTrimmedNote, frames: List<Pair<Int, Double>>) {
        for ((tag, rms) in frames) {
            val frame = byteArrayOf(tag.toByte(), 0, 0, 0)
            note.writeFrame(frame, frame.size, rms)
        }
    }

    private fun tags(pcm: ByteArray): List<Int> = pcm.toList().chunked(4).map { it[0].toInt() }

    /** quiet pad, speech, a mid pause (compressed), more speech, trailing quiet. */
    private fun script(): List<Pair<Int, Double>> {
        val out = mutableListOf<Pair<Int, Double>>()
        for (i in 0 until 4) out.add(i to quiet) // pre-speech: only the pad survives
        for (i in 4 until 10) out.add(i to speech)
        for (i in 10 until 18) out.add(i to quiet) // long pause: compressed to keptSilenceFrames
        for (i in 18 until 24) out.add(i to speech)
        for (i in 24 until 28) out.add(i to quiet) // trailing run
        return out
    }

    @Test
    fun nothingIsSealedBeforeSpeech() {
        val n = note()
        feed(n, listOf(0 to quiet, 1 to quiet, 2 to quiet))
        assertEquals(0, n.sealedFrameCount())
    }

    @Test
    fun sealedExcludesTheTrailingQuietRun() {
        val n = note()
        feed(n, script())
        // Stored: pad 2 + speech 6 + pause compressed to 3 + speech
        // 6 + trailing run 4 = 21 frames; the trailing run is not
        // final (finish may still cut it), so 17 are sealed.
        assertEquals(17, n.sealedFrameCount())
        val drained = n.drainSealed(17)
        assertEquals(17, drained.second.size)
        // What remains finishes to the pad-cut tail: 21 - 17 stored,
        // cut from 4 to the 2-frame pad = 2 frames; 17 + 2 = the
        // undrained finish's 19.
        val rest = n.finish()
        assertEquals(2, rest.first.size / 4)
        val whole = note()
        feed(whole, script())
        assertEquals(19, whole.finish().first.size / 4)
    }

    @Test
    fun drainedPlusFinishedEqualsUndrained() {
        val frames = script()
        val a = note()
        feed(a, frames)
        val sealed = a.sealedFrameCount()
        assertTrue(sealed > 0)
        val head = a.drainSealed(sealed / 2)
        val tailA = a.finish()
        val b = note()
        feed(b, frames)
        val whole = b.finish()
        assertArrayEquals(whole.first, head.first + tailA.first)
        assertTrue((head.second + tailA.second).contentEquals(whole.second))
    }

    @Test
    fun drainZeroIsANoOp() {
        val n = note()
        feed(n, script())
        val (pcm, rms) = n.drainSealed(0)
        assertEquals(0, pcm.size)
        assertEquals(0, rms.size)
        val whole = note()
        feed(whole, script())
        assertArrayEquals(whole.finish().first, n.finish().first)
    }

    @Test
    fun pcmBufferHeadAndDropFront() {
        val buf = PcmBuffer()
        val src = byteArrayOf(1, 2, 3, 4, 5, 6)
        buf.write(src, 0, src.size)
        assertArrayEquals(byteArrayOf(1, 2), buf.head(2))
        buf.dropFront(2)
        assertArrayEquals(byteArrayOf(3, 4, 5, 6), buf.toByteArray())
        buf.dropFront(99)
        assertEquals(0, buf.size)
    }

    // -- The chunk seam proof -------------------------------------

    @Test
    fun splitRangesAreContiguousAndCoverEverything() {
        val frameSamples = VoiceTrim.FRAME_SAMPLES
        val total = VoiceChunks.MAX_CHUNK_SAMPLES * 2 + 12_345
        val rms = DoubleArray(total / frameSamples + 2) { 500.0 }
        // One deep quiet spot near the first mark: the cut moves to it.
        rms[VoiceChunks.MAX_CHUNK_SAMPLES / frameSamples + 10] = 1.0
        val ranges = VoiceChunks.splitRanges(total, rms, frameSamples)
        assertTrue(ranges.size >= 3)
        assertEquals(0, ranges.first().first)
        assertEquals(total, ranges.last().second)
        for (i in 1 until ranges.size) {
            // Each range starts exactly where the previous ended:
            // no overlap (nothing decoded twice), no gap (nothing lost).
            assertEquals(ranges[i - 1].second, ranges[i].first)
        }
        assertEquals(total, ranges.sumOf { it.second - it.first })
        for ((s, e) in ranges) {
            assertTrue(e - s <= VoiceChunks.MAX_CHUNK_SAMPLES + VoiceChunks.SEARCH_SAMPLES)
            assertTrue(e > s)
        }
    }

    @Test
    fun splitBytesReassembleExactly() {
        val total = VoiceChunks.MAX_CHUNK_SAMPLES + 5_000
        val pcm = ByteArray(total * 2) { (it % 251).toByte() }
        val parts = VoiceChunks.split(pcm)
        assertTrue(parts.size >= 2)
        var joined = ByteArray(0)
        for (part in parts) joined += part
        assertArrayEquals(pcm, joined)
    }

    @Test
    fun sealDrainNeedsTheMinimumAndStaysInOneChunk() {
        val frameSamples = VoiceTrim.FRAME_SAMPLES
        // Below the minimum: nothing drains.
        assertEquals(0, VoiceChunks.sealDrainFrames(VoiceChunks.MIN_SEAL_FRAMES - 1, DoubleArray(0), frameSamples))
        // A short sealed head drains whole.
        val shortFrames = VoiceChunks.MIN_SEAL_FRAMES + 40
        assertEquals(
            shortFrames,
            VoiceChunks.sealDrainFrames(shortFrames, DoubleArray(shortFrames) { 500.0 }, frameSamples),
        )
        // A long sealed head drains only up to the first chunk cut.
        val longFrames = (VoiceChunks.MAX_CHUNK_SAMPLES / frameSamples) * 2
        val drained = VoiceChunks.sealDrainFrames(longFrames, DoubleArray(longFrames) { 500.0 }, frameSamples)
        assertTrue(drained in 1..longFrames)
        assertTrue(drained * frameSamples <= VoiceChunks.MAX_CHUNK_SAMPLES + VoiceChunks.SEARCH_SAMPLES)
    }
}

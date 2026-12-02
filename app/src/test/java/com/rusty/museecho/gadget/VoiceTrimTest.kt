package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Silence trimming for on-device transcription: only the speech in a
 * note is decoded, so the leading/trailing quiet is cut and long
 * pauses are compressed — with the speech itself untouched.
 * Synthetic PCM: constant-amplitude frames (RMS = |amplitude|),
 * 0 = silence, 8000 = clear speech.
 */
class VoiceTrimTest {
    private val frame = VoiceTrim.FRAME_SAMPLES

    /** PCM built from (amplitude, frameCount) segments. */
    private fun pcm(vararg segments: Pair<Int, Int>): ByteArray {
        val total = segments.sumOf { it.second } * frame
        val out = ByteArray(total * 2)
        var sample = 0
        for ((amp, frames) in segments) {
            repeat(frames * frame) {
                out[2 * sample] = (amp and 0xFF).toByte()
                out[2 * sample + 1] = ((amp shr 8) and 0xFF).toByte()
                sample++
            }
        }
        return out
    }

    private fun framesOf(pcm: ByteArray): Int = pcm.size / 2 / frame

    @Test
    fun frameRmsOfConstantToneIsItsAmplitude() {
        val rms = VoiceTrim.frameRms(pcm(1000 to 3))
        assertEquals(3, rms.size)
        rms.forEach { assertEquals(1000.0, it, 0.01) }
    }

    @Test
    fun leadingAndTrailingSilenceAreCut() {
        // 20 quiet + 10 speech + 20 quiet: only the speech ± pad survives.
        val out = VoiceTrim.trim(pcm(0 to 20, 8000 to 10, 0 to 20))
        assertEquals(10 + 2 * VoiceTrim.PAD_FRAMES, framesOf(out))
    }

    @Test
    fun longInternalSilenceIsCompressed() {
        // A 40-frame (2 s) pause between two phrases becomes 6 frames.
        // (Speech touches both ends of the note, so the pad is clamped
        // by the note boundary and adds nothing here.)
        val out = VoiceTrim.trim(pcm(8000 to 5, 0 to 40, 8000 to 5))
        assertEquals(5 + VoiceTrim.KEPT_SILENCE_FRAMES + 5, framesOf(out))
    }

    @Test
    fun shortInternalSilenceIsKept() {
        val out = VoiceTrim.trim(pcm(8000 to 5, 0 to 10, 8000 to 5))
        assertEquals(5 + 10 + 5, framesOf(out))
    }

    @Test
    fun allSilenceIsLeftAlone() {
        val input = pcm(0 to 30)
        assertTrue(input === VoiceTrim.trim(input))
    }

    @Test
    fun speechOnlyIsLeftEssentiallyAlone() {
        val out = VoiceTrim.trim(pcm(8000 to 10))
        assertEquals(10, framesOf(out))
    }

    @Test
    fun mismatchedPrecomputedRmsIsIgnored() {
        val input = pcm(0 to 20, 8000 to 10, 0 to 20)
        val out = VoiceTrim.trim(input, precomputedRms = doubleArrayOf(1.0, 2.0))
        assertEquals(10 + 2 * VoiceTrim.PAD_FRAMES, framesOf(out))
    }

    @Test
    fun matchingPrecomputedRmsIsUsed() {
        // The recorder's energy map says frame 25..34 is the speech,
        // even though the audio itself is all quiet: the map wins.
        val input = pcm(0 to 50)
        val rms = DoubleArray(50) { if (it in 25..34) 8000.0 else 0.0 }
        val out = VoiceTrim.trim(input, precomputedRms = rms)
        assertEquals(10 + 2 * VoiceTrim.PAD_FRAMES, framesOf(out))
    }
}

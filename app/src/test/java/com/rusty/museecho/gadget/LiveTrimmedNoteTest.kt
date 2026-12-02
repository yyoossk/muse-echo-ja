package com.rusty.museecho.gadget

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The recorder's live silence trim: quiet before the first speech is
 * dropped down to the pad as it arrives, a long mid-note pause is
 * compressed to the kept length while it is still growing, and the
 * trailing quiet is cut to the pad at the end. Frames are 4-byte
 * stand-ins here (one value per frame) so the kept frames can be
 * identified exactly; RMS values steer speech vs silence.
 */
class LiveTrimmedNoteTest {
    private val speech = 1_000.0
    private val quiet = 10.0

    private fun note() = LiveTrimmedNote(padFrames = 2, keptSilenceFrames = 3, longSilenceFrames = 5)

    /** Feed [frames] as (tag, rms) pairs, one 4-byte frame each. */
    private fun feed(note: LiveTrimmedNote, frames: List<Pair<Int, Double>>) {
        for ((tag, rms) in frames) {
            val frame = byteArrayOf(tag.toByte(), 0, 0, 0)
            note.writeFrame(frame, frame.size, rms)
        }
    }

    private fun tags(pcm: ByteArray): List<Int> = pcm.toList().chunked(4).map { it[0].toInt() }

    @Test
    fun leadingSilenceIsDroppedToThePad() {
        val n = note()
        feed(n, listOf(1 to quiet, 2 to quiet, 3 to quiet, 4 to quiet, 5 to speech, 6 to speech))
        val (pcm, rms) = n.finish()
        // Only the last two quiet frames before speech survive (the pad).
        assertEquals(listOf(3, 4, 5, 6), tags(pcm))
        assertEquals(4, rms.size)
        assertArrayEquals(doubleArrayOf(quiet, quiet, speech, speech), rms, 0.0)
    }

    @Test
    fun longInternalSilenceIsCompressedWhileRecording() {
        val n = note()
        val frames = mutableListOf(1 to speech)
        for (i in 2..12) frames.add(i to quiet) // an 11-frame pause
        frames.add(13 to speech)
        feed(n, frames)
        val (pcm, _) = n.finish()
        // The pause is cut to the kept length: its first 3 frames.
        assertEquals(listOf(1, 2, 3, 4, 13), tags(pcm))
    }

    @Test
    fun shortInternalSilenceIsKeptWhole() {
        val n = note()
        feed(n, listOf(1 to speech, 2 to quiet, 3 to quiet, 4 to quiet, 5 to quiet, 6 to speech))
        val (pcm, _) = n.finish()
        assertEquals(listOf(1, 2, 3, 4, 5, 6), tags(pcm))
    }

    @Test
    fun trailingSilenceIsCutToThePad() {
        val n = note()
        feed(n, listOf(1 to speech, 2 to speech, 3 to quiet, 4 to quiet, 5 to quiet, 6 to quiet, 7 to quiet))
        val (pcm, rms) = n.finish()
        assertEquals(listOf(1, 2, 3, 4), tags(pcm))
        assertEquals(pcm.size / 4, rms.size)
    }

    @Test
    fun noSpeechKeepsOnlyThePad() {
        val n = note()
        feed(n, listOf(1 to quiet, 2 to quiet, 3 to quiet, 4 to quiet))
        val (pcm, rms) = n.finish()
        assertEquals(listOf(3, 4), tags(pcm))
        assertEquals(2, rms.size)
    }

    @Test
    fun sizeShrinksAsSilenceArrives() {
        val n = note()
        feed(n, listOf(1 to speech))
        val afterSpeech = n.sizeBytes
        feed(n, (2..30).map { it to quiet })
        // 29 quiet frames arrived; the stored note must not hold them all.
        assertTrue(n.sizeBytes <= afterSpeech + 6 * 4)
        assertTrue(n.frameCount <= 1 + 6)
    }
}

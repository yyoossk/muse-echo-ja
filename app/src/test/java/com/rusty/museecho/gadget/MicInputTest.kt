package com.rusty.museecho.gadget

import android.media.MediaRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicInputTest {
    @Test
    fun sourcesAreVoiceRecognitionThenMicThenDefault() {
        assertEquals(
            listOf(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.DEFAULT,
            ),
            MicInput.SOURCES,
        )
    }

    @Test
    fun orderWithoutPreferenceIsTheCanonicalOrder() {
        assertEquals(MicInput.SOURCES, MicInput.order(null))
    }

    @Test
    fun orderPutsThePreferredSourceFirstAndKeepsTheRestCanonical() {
        assertEquals(
            listOf(
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.DEFAULT,
            ),
            MicInput.order(MediaRecorder.AudioSource.MIC),
        )
        assertEquals(
            listOf(
                MediaRecorder.AudioSource.DEFAULT,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC,
            ),
            MicInput.order(MediaRecorder.AudioSource.DEFAULT),
        )
        // Already first: unchanged.
        assertEquals(MicInput.SOURCES, MicInput.order(MediaRecorder.AudioSource.VOICE_RECOGNITION))
    }

    @Test
    fun orderIgnoresAnUnknownPreferredSource() {
        assertEquals(MicInput.SOURCES, MicInput.order(999))
        assertEquals(MicInput.SOURCES, MicInput.order(-1))
    }

    @Test
    fun isAllZeroOnlyForExactZeros() {
        assertTrue(MicInput.isAllZero(ByteArray(320), 320))
        assertTrue(MicInput.isAllZero(byteArrayOf(0, 0, 1), 2)) // beyond n doesn't count
        assertFalse(MicInput.isAllZero(byteArrayOf(0, 0, 1), 3))
        assertFalse(MicInput.isAllZero(byteArrayOf(1), 1))
        assertTrue(MicInput.isAllZero(ByteArray(0), 0))
    }

    @Test
    fun deadAfterThreeSecondsOfZerosRightAfterOpening() {
        val d = DeadInputDetector()
        d.reset(1_000)
        assertFalse(d.onChunk(true, 1_000))
        assertFalse(d.onChunk(true, 2_000))
        assertFalse(d.onChunk(true, 3_999))
        assertTrue(d.onChunk(true, 4_000)) // 3 s after opening
        // Fires once only.
        assertFalse(d.onChunk(true, 5_000))
    }

    @Test
    fun aSingleNonZeroChunkResetsTheZeroRun() {
        val d = DeadInputDetector()
        d.reset(0)
        assertFalse(d.onChunk(true, 0))
        assertFalse(d.onChunk(true, 2_900))
        assertFalse(d.onChunk(false, 2_950)) // one real chunk: run broken
        assertFalse(d.onChunk(true, 3_000))
        assertFalse(d.onChunk(true, 5_900))
    }

    @Test
    fun afterRealInputALaterDeadStretchNeedsFiveSeconds() {
        val d = DeadInputDetector()
        d.reset(0)
        assertFalse(d.onChunk(false, 100)) // the path works
        assertFalse(d.onChunk(true, 200))
        assertFalse(d.onChunk(true, 3_200)) // 3 s of zeros: not enough any more
        assertFalse(d.onChunk(true, 5_199))
        assertTrue(d.onChunk(true, 5_200)) // 5 s after the run started
    }

    @Test
    fun quietButNonZeroInputNeverCountsAsDead() {
        val d = DeadInputDetector()
        d.reset(0)
        // A silent room through a working mic: chunks are never exactly
        // zero, however quiet — no switch, however long it goes on.
        var t = 0L
        repeat(600) {
            t += 100
            assertFalse(d.onChunk(false, t))
        }
    }

    @Test
    fun resetReArmsAfterAFire() {
        val d = DeadInputDetector()
        d.reset(0)
        assertTrue(d.onChunk(true, 3_000))
        d.reset(10_000) // reopened on the next source
        assertFalse(d.onChunk(true, 10_100))
        assertTrue(d.onChunk(true, 13_000))
    }
}

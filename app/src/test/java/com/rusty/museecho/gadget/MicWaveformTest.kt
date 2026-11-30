package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MicWaveformTest {
    @Test
    fun silenceNormalisesToZero() {
        assertEquals(0f, MicWaveform.normalizeRms(0.0), 0f)
        assertEquals(0f, MicWaveform.normalizeRms(-50.0), 0f)
    }

    @Test
    fun loudSoundsNormaliseToOneAndClamp() {
        assertEquals(1f, MicWaveform.normalizeRms(MicWaveform.FULL_RMS), 0f)
        assertEquals(1f, MicWaveform.normalizeRms(40_000.0), 0f)
    }

    @Test
    fun normalisationIsMonotonicAndSpeechSitsInTheMiddle() {
        var prev = -1f
        for (rms in listOf(0.0, 60.0, 200.0, 500.0, 1_500.0, 4_000.0, 9_000.0)) {
            val f = MicWaveform.normalizeRms(rms)
            assertTrue(f > prev)
            assertTrue(f in 0f..1f)
            prev = f
        }
        // Ordinary speech across a room: clearly off the floor, not pinned to the top.
        val speech = MicWaveform.normalizeRms(1_500.0)
        assertTrue(speech in 0.25f..0.6f)
    }

    @Test
    fun anUntouchedHistoryIsFlatAndFullWidth() {
        val wave = MicWaveform()
        val snap = wave.snapshot(100_000L)
        assertEquals(MicWaveform.SLOTS, snap.size)
        assertTrue(snap.all { it == 0f })
    }

    @Test
    fun pushesAppearNewestLast() {
        val wave = MicWaveform()
        wave.push(0.5f, 1_000L) // slot 10
        var snap = wave.snapshot(1_000L)
        assertEquals(0.5f, snap.last(), 0f)
        assertTrue(snap.dropLast(1).all { it == 0f })
        wave.push(0.25f, 1_100L) // slot 11
        snap = wave.snapshot(1_100L)
        assertEquals(0.25f, snap.last(), 0f)
        assertEquals(0.5f, snap[snap.size - 2], 0f)
    }

    @Test
    fun aSlotKeepsItsLoudestPush() {
        val wave = MicWaveform()
        wave.push(0.3f, 1_000L)
        wave.push(0.7f, 1_050L) // same 100 ms slot
        wave.push(0.2f, 1_099L) // same slot again, quieter
        assertEquals(0.7f, wave.snapshot(1_099L).last(), 0f)
    }

    @Test
    fun oldSamplesFallOutOfTheWindow() {
        val wave = MicWaveform()
        wave.push(0.9f, 0L) // slot 0
        // One slot before the window slides past it, it's the oldest bar.
        val before = wave.snapshot(MicWaveform.WINDOW_MS - MicWaveform.SLOT_MS)
        assertEquals(0.9f, before.first(), 0f)
        // A full window later it is gone.
        val after = wave.snapshot(MicWaveform.WINDOW_MS)
        assertTrue(after.all { it == 0f })
    }

    @Test
    fun clearEmptiesTheHistory() {
        val wave = MicWaveform()
        wave.push(0.8f, 5_000L)
        wave.clear()
        assertTrue(wave.snapshot(5_000L).all { it == 0f })
    }
}

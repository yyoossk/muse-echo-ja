package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The adaptive silence floor (round-3 lightweighting): the floor is
 * the room's ambient level scaled, inside safe bounds, and an
 * unknown ambient reading keeps the old fixed floor.
 */
class NoiseCalibratorTest {
    @Test
    fun quietRoomLowersTheFloor() {
        // Ambient 40 RMS -> floor 80: below the fixed 120, so soft
        // trailing syllables survive, room tone (at 40) still cut.
        assertEquals(80.0, NoiseCalibrator.speechFloor(40.0), 0.001)
    }

    @Test
    fun noisyRoomRaisesTheFloorAboveTheTone() {
        // Ambient 150 RMS (a fan, a TV next door) -> floor 300: the
        // tone itself no longer counts as speech.
        assertEquals(300.0, NoiseCalibrator.speechFloor(150.0), 0.001)
        assertTrue(NoiseCalibrator.speechFloor(150.0) > 150.0)
    }

    @Test
    fun floorIsClampedBothWays() {
        assertEquals(NoiseCalibrator.MIN_FLOOR, NoiseCalibrator.speechFloor(1.0), 0.001)
        assertEquals(NoiseCalibrator.MAX_FLOOR, NoiseCalibrator.speechFloor(10_000.0), 0.001)
    }

    @Test
    fun unknownAmbientKeepsTheFixedFloor() {
        assertEquals(VoiceTrim.SPEECH_RMS_MIN, NoiseCalibrator.speechFloor(0.0), 0.001)
        assertEquals(VoiceTrim.SPEECH_RMS_MIN, NoiseCalibrator.speechFloor(-5.0), 0.001)
        assertEquals(VoiceTrim.SPEECH_RMS_MIN, NoiseCalibrator.speechFloor(Double.NaN), 0.001)
        assertEquals(VoiceTrim.SPEECH_RMS_MIN, NoiseCalibrator.speechFloor(Double.POSITIVE_INFINITY), 0.001)
    }

    @Test
    fun ambientOfReadsTheLeadingQuietFrames() {
        // Three quiet frames then speech: ambient is their RMS.
        val rms = doubleArrayOf(30.0, 40.0, 50.0, 900.0, 800.0)
        val expected = Math.sqrt((30.0 * 30.0 + 40.0 * 40.0 + 50.0 * 50.0) / 3)
        assertEquals(expected, NoiseCalibrator.ambientOf(rms), 0.001)
    }

    @Test
    fun ambientOfAllQuietIsTheWholeNote() {
        val rms = doubleArrayOf(20.0, 20.0)
        assertEquals(20.0, NoiseCalibrator.ambientOf(rms), 0.001)
    }

    @Test
    fun ambientOfEmptyOrInstantSpeechIsUnknown() {
        assertEquals(0.0, NoiseCalibrator.ambientOf(DoubleArray(0)), 0.001)
        assertEquals(0.0, NoiseCalibrator.ambientOf(doubleArrayOf(900.0)), 0.001)
    }
}

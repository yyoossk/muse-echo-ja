package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/** The between-sentence pause (batch 3 item 2). */
class SentencePauseTest {

    @Test
    fun noPauseMeansNoSilence() {
        assertEquals(0, SentencePause.silenceSamples(44_100, 0))
        assertEquals(0, SentencePause.silenceSamples(22_050, 0))
    }

    @Test
    fun silenceLengthFollowsRateAndPause() {
        assertEquals(26_460, SentencePause.silenceSamples(44_100, 600))
        assertEquals(11_025, SentencePause.silenceSamples(22_050, 500))
        assertEquals(16_000, SentencePause.silenceSamples(16_000, 1_000))
    }

    @Test
    fun pauseIsClamped() {
        assertEquals(0, SentencePause.clampMs(-300))
        assertEquals(0, SentencePause.silenceSamples(44_100, -300))
        assertEquals(SentencePause.MAX_MS, SentencePause.clampMs(60_000))
        assertEquals(88_200, SentencePause.silenceSamples(44_100, 60_000))
    }

    @Test
    fun badSampleRateMeansNoSilence() {
        assertEquals(0, SentencePause.silenceSamples(0, 600))
        assertEquals(0, SentencePause.silenceSamples(-1, 600))
    }
}

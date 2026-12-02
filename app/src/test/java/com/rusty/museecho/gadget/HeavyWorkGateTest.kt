package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The heavy-work gate: a transcription never waits behind a model
 * download (the note goes as audio instead), and a download never
 * starts over a running decode (it polls [HeavyWorkGate.isTranscriptionActive]
 * and waits it out).
 */
class HeavyWorkGateTest {

    @Before
    fun reset() = HeavyWorkGate.resetForTest()

    @Test
    fun transcriptionIsRefusedWhileADownloadHoldsTheGate() {
        assertTrue(HeavyWorkGate.beginDownload())
        assertFalse(HeavyWorkGate.beginTranscription())
        HeavyWorkGate.endDownload()
        assertTrue(HeavyWorkGate.beginTranscription())
        HeavyWorkGate.endTranscription()
    }

    @Test
    fun onlyOneDownloadAtATime() {
        assertTrue(HeavyWorkGate.beginDownload())
        assertFalse(HeavyWorkGate.beginDownload())
        HeavyWorkGate.endDownload()
        assertTrue(HeavyWorkGate.beginDownload())
        HeavyWorkGate.endDownload()
    }

    @Test
    fun downloadSeesATranscriptionInFlight() {
        assertTrue(HeavyWorkGate.beginTranscription())
        assertTrue(HeavyWorkGate.isTranscriptionActive())
        assertTrue(HeavyWorkGate.beginDownload()) // claiming is fine; the download loop waits on the flag
        HeavyWorkGate.endTranscription()
        assertFalse(HeavyWorkGate.isTranscriptionActive())
        HeavyWorkGate.endDownload()
    }

    @Test
    fun onlyOneTranscriptionAtATime() {
        assertTrue(HeavyWorkGate.beginTranscription())
        assertFalse(HeavyWorkGate.beginTranscription())
        HeavyWorkGate.endTranscription()
        assertFalse(HeavyWorkGate.isTranscriptionActive())
    }
}

package com.rusty.museecho.gadget

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NeuralVoiceGainTest {
    @Test
    fun unityGainReturnsTheInput() {
        val samples = floatArrayOf(0.1f, -0.2f, 0.0f)
        assertSame(samples, NeuralVoice.applyGain(samples, 1.0f))
    }

    @Test
    fun gainScalesSamples() {
        val out = NeuralVoice.applyGain(floatArrayOf(0.1f, -0.25f, 0.0f), 2.0f)
        assertArrayEquals(floatArrayOf(0.2f, -0.5f, 0.0f), out, 1e-6f)
    }

    @Test
    fun gainClipsInsteadOfWrapping() {
        val out = NeuralVoice.applyGain(floatArrayOf(0.8f, -0.9f, 0.4f), 3.0f)
        assertArrayEquals(floatArrayOf(1.0f, -1.0f, 1.0f), out, 1e-6f)
    }
}

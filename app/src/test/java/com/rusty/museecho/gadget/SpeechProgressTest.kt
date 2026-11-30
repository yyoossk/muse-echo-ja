package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechProgressTest {
    @Test
    fun labelsMultiSentenceProgress() {
        assertEquals("1 / 8 文", SpeechProgress.label(1, 8))
        assertEquals("3 / 8 文", SpeechProgress.label(3, 8))
        assertEquals("8 / 8 文", SpeechProgress.label(8, 8))
    }

    @Test
    fun hidesSingleSentenceAndOutOfRange() {
        assertNull(SpeechProgress.label(1, 1))
        assertNull(SpeechProgress.label(0, 5))
        assertNull(SpeechProgress.label(6, 5))
        assertNull(SpeechProgress.label(1, 0))
    }
}

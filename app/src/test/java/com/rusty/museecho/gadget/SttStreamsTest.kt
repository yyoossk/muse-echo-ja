package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The :stt process's streamed-transcription bookkeeping (round-3
 * lightweighting): parts join in order at finish, cancelled streams
 * refuse parts, unknown ids finish to null (the caller falls back
 * to audio), and the open-stream cap drops the eldest.
 */
class SttStreamsTest {
    @Test
    fun partsJoinInOrderAtFinish() {
        val streams = SttStreams()
        assertTrue(streams.begin(1))
        assertTrue(streams.addPart(1, "今日は"))
        assertTrue(streams.addPart(1, "いい天気"))
        assertEquals("今日はいい天気ですね", streams.finish(1, "ですね"))
        assertFalse(streams.isOpen(1))
    }

    @Test
    fun finishWithEmptyTailKeepsParts() {
        val streams = SttStreams()
        streams.begin(2)
        streams.addPart(2, "テスト")
        assertEquals("テスト", streams.finish(2, ""))
    }

    @Test
    fun unknownStreamFinishesToNull() {
        val streams = SttStreams()
        assertNull(streams.finish(99, "x"))
        assertFalse(streams.addPart(99, "x"))
    }

    @Test
    fun cancelledStreamRefusesEverything() {
        val streams = SttStreams()
        streams.begin(3)
        streams.addPart(3, "途中")
        streams.cancel(3)
        assertFalse(streams.isOpen(3))
        assertFalse(streams.begin(3)) // a cancelled id stays refused
        assertNull(streams.finish(3, "x"))
    }

    @Test
    fun duplicateBeginIsRefused() {
        val streams = SttStreams()
        assertTrue(streams.begin(4))
        assertFalse(streams.begin(4))
    }

    @Test
    fun capDropsTheEldestStream() {
        val streams = SttStreams(maxStreams = 2)
        streams.begin(1)
        streams.begin(2)
        streams.begin(3)
        assertEquals(2, streams.openCount())
        assertFalse(streams.isOpen(1))
        assertTrue(streams.isOpen(3))
    }
}

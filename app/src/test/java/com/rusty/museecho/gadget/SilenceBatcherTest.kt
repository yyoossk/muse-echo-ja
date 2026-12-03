package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Silence batching on the wake feed path (round-10
 * lightweighting): pure-silence frames are held up to the batch
 * bound, speech frames always feed at once (flushing the batch
 * ahead of themselves), and a full batch flushes so a finished
 * utterance's trailing silence still reaches the endpointer.
 */
class SilenceBatcherTest {

    @Test
    fun silenceBuffersUpToTheBoundThenFlushes() {
        val b = SilenceBatcher(maxChunks = 4)
        repeat(4) {
            assertEquals(SilenceBatcher.Action.BUFFER, b.onFrame(silent = true))
        }
        assertEquals(4, b.pending)
        // The fifth silent frame flushes the full batch (and rides along).
        assertEquals(SilenceBatcher.Action.FEED, b.onFrame(silent = true))
        assertEquals(0, b.pending)
    }

    @Test
    fun speechFeedsImmediatelyAndFlushesTheBatch() {
        val b = SilenceBatcher(maxChunks = 4)
        assertEquals(SilenceBatcher.Action.BUFFER, b.onFrame(silent = true))
        assertEquals(SilenceBatcher.Action.BUFFER, b.onFrame(silent = true))
        assertEquals(SilenceBatcher.Action.FEED, b.onFrame(silent = false))
        assertEquals(0, b.pending)
        // And speech with an empty batch is just a feed.
        assertEquals(SilenceBatcher.Action.FEED, b.onFrame(silent = false))
    }

    @Test
    fun resetDropsThePendingCount() {
        val b = SilenceBatcher(maxChunks = 4)
        b.onFrame(silent = true)
        b.onFrame(silent = true)
        b.reset()
        assertEquals(0, b.pending)
        // After a reset the batch starts over: silence buffers again.
        assertEquals(SilenceBatcher.Action.BUFFER, b.onFrame(silent = true))
    }

    @Test
    fun defaultBoundIsFourChunks() {
        assertEquals(4, SilenceBatcher.MAX_CHUNKS)
        val b = SilenceBatcher()
        repeat(SilenceBatcher.MAX_CHUNKS) {
            assertEquals(SilenceBatcher.Action.BUFFER, b.onFrame(silent = true))
        }
        assertEquals(SilenceBatcher.Action.FEED, b.onFrame(silent = true))
    }
}

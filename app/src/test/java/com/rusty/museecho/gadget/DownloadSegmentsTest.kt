package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The SenseVoice model's parallel download plan (round-3
 * lightweighting): segments tile the file exactly, a legacy prefix
 * partial converts into segment counts, progress state round-trips
 * and rejects anything malformed, and range headers resume inside
 * a segment.
 */
class DownloadSegmentsTest {
    private val total = 239_233_841L // the real model size
    private val segments = DownloadSegments.plan(total)

    @Test
    fun planTilesTheFileExactly() {
        assertEquals(DownloadSegments.SEGMENT_COUNT, segments.size)
        assertEquals(0L, segments.first().start)
        assertEquals(total, segments.last().end)
        for (i in 1 until segments.size) {
            assertEquals(segments[i - 1].end, segments[i].start)
        }
        assertEquals(total, segments.sumOf { it.size })
    }

    @Test
    fun planHandlesTinyFiles() {
        val small = DownloadSegments.plan(10, 4)
        assertEquals(10L, small.sumOf { it.size })
        assertEquals(10L, small.last().end)
    }

    @Test
    fun prefixConvertsToSegmentCounts() {
        val seg = segments[0]
        // A prefix ending mid-second-segment fills segment 0 and
        // part of segment 1, nothing beyond.
        val prefix = seg.size + 1000L
        val done = DownloadSegments.doneFromPrefix(segments, prefix)
        assertEquals(seg.size, done[0])
        assertEquals(1000L, done[1])
        assertEquals(0L, done[2])
        assertEquals(prefix, DownloadSegments.totalDone(segments, done))
        assertFalse(DownloadSegments.complete(segments, done))
    }

    @Test
    fun fullPrefixIsComplete() {
        val done = DownloadSegments.doneFromPrefix(segments, total)
        assertTrue(DownloadSegments.complete(segments, done))
        assertEquals(total, DownloadSegments.totalDone(segments, done))
    }

    @Test
    fun stateRoundTrips() {
        // One count per planned segment (the plan's size is
        // DownloadSegments.SEGMENT_COUNT — 8 since round 6).
        val done = LongArray(segments.size) { i -> (i * 37L) % 1000L }
        val back = DownloadSegments.decodeState(DownloadSegments.encodeState(done), segments)
        assertTrue(done.contentEquals(back!!))
    }

    @Test
    fun stateRejectsMalformed() {
        val n = segments.size
        assertNull(DownloadSegments.decodeState("1\n2\n3", segments)) // wrong count
        assertNull(DownloadSegments.decodeState(List(n) { "a" }.joinToString("\n"), segments)) // not numbers
        assertNull(DownloadSegments.decodeState((List(n - 1) { "0" } + "999999999999").joinToString("\n"), segments)) // beyond segment size
        assertNull(DownloadSegments.decodeState((listOf("-1") + List(n - 1) { "0" }).joinToString("\n"), segments)) // negative
        assertNull(DownloadSegments.decodeState("", segments))
    }

    @Test
    fun rangeHeaderResumesInsideTheSegment() {
        val seg = segments[1]
        assertEquals("bytes=${seg.start}-${seg.end - 1}", DownloadSegments.rangeHeader(seg, 0))
        assertEquals("bytes=${seg.start + 500}-${seg.end - 1}", DownloadSegments.rangeHeader(seg, 500))
    }
}

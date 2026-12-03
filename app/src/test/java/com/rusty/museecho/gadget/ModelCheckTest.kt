package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCheckTest {
    private val required = listOf("am", "graph", "conf", "ivector")

    @Test
    fun completeFolderIsFine() {
        val present = setOf("am", "graph", "conf", "ivector", "README")
        assertEquals(emptyList<String>(), ModelCheck.missing(present, required))
        assertFalse(ModelCheck.isCorrupt(present, required))
    }

    @Test
    fun partialFolderIsCorruptAndNamesWhatsMissing() {
        val present = setOf("am", "graph")
        assertEquals(listOf("conf", "ivector"), ModelCheck.missing(present, required))
        assertTrue(ModelCheck.isCorrupt(present, required))
    }

    @Test
    fun absentFolderIsNotCorrupt() {
        assertEquals(required, ModelCheck.missing(emptySet(), required))
        assertFalse(ModelCheck.isCorrupt(emptySet(), required))
    }

    @Test
    fun fingerprintIsStableForTheSameState() {
        val parts = listOf(Triple("am", 100L, 7L), Triple("graph", 50L, 9L))
        assertEquals(ModelCheck.fingerprint(parts), ModelCheck.fingerprint(parts.reversed()))
    }

    // -- PartialStamp (round-10: head/tail periodic verification) ---------

    private fun part(size: Long, head: String, tail: String) = PartialStamp.Part(size, head, tail)

    @Test
    fun chunkRangesCoverHeadAndTail() {
        val big = PartialStamp.chunkRanges(3L * PartialStamp.CHUNK_BYTES)
        assertEquals(2, big.size)
        assertEquals(0L, big[0].first)
        assertEquals(PartialStamp.CHUNK_BYTES - 1L, big[0].last)
        assertEquals(2L * PartialStamp.CHUNK_BYTES, big[1].first)
        assertEquals(3L * PartialStamp.CHUNK_BYTES - 1L, big[1].last)
    }

    @Test
    fun chunkRangesForSmallFilesAreTheWholeFile() {
        assertEquals(listOf(0L until 100L), PartialStamp.chunkRanges(100L))
        assertEquals(
            listOf(0L until PartialStamp.CHUNK_BYTES.toLong()),
            PartialStamp.chunkRanges(PartialStamp.CHUNK_BYTES.toLong()),
        )
        assertTrue(PartialStamp.chunkRanges(0L).isEmpty())
    }

    @Test
    fun v2StampRoundTripsBaseAndParts() {
        val parts = listOf(part(239L, "aa", "bb"), part(31L, "cc", "cc"))
        val content = PartialStamp.encode("239:1:31:2", parts)
        assertEquals("239:1:31:2", PartialStamp.baseOf(content))
        assertEquals(parts, PartialStamp.partsOf(content))
        assertEquals(
            PartialStamp.Verdict.MATCH,
            PartialStamp.verdict(content, "239:1:31:2", parts),
        )
    }

    @Test
    fun changedChunkIsAMismatchNotCorruption() {
        val recorded = listOf(part(239L, "aa", "bb"))
        val content = PartialStamp.encode("base", recorded)
        val now = listOf(part(239L, "aa", "CHANGED"))
        assertEquals(PartialStamp.Verdict.MISMATCH, PartialStamp.verdict(content, "base", now))
    }

    @Test
    fun legacyAndMissingStampsAreStaleFormat() {
        val parts = listOf(part(239L, "aa", "bb"))
        // A v1 stamp (the plain base) and no stamp at all both mean
        // "run the full check once", never a corruption verdict.
        assertEquals(PartialStamp.Verdict.STALE_FORMAT, PartialStamp.verdict("base", "base", parts))
        assertEquals(PartialStamp.Verdict.STALE_FORMAT, PartialStamp.verdict(null, "base", parts))
        assertEquals(PartialStamp.Verdict.STALE_FORMAT, PartialStamp.verdict("", "base", parts))
        assertEquals("base", PartialStamp.baseOf("base"))
        assertEquals(null, PartialStamp.baseOf(null))
    }

    @Test
    fun baseMismatchIsStaleFormatEvenForV2() {
        val parts = listOf(part(239L, "aa", "bb"))
        val content = PartialStamp.encode("old-base", parts)
        assertEquals(PartialStamp.Verdict.STALE_FORMAT, PartialStamp.verdict(content, "new-base", parts))
    }

    @Test
    fun fingerprintChangesWhenAPartChanges() {
        val base = listOf(Triple("am", 100L, 7L), Triple("graph", 50L, 9L))
        val resized = listOf(Triple("am", 101L, 7L), Triple("graph", 50L, 9L))
        val retimed = listOf(Triple("am", 100L, 8L), Triple("graph", 50L, 9L))
        val removed = listOf(Triple("am", 100L, 7L), Triple("graph", -1L, -1L))
        assertFalse(ModelCheck.fingerprint(base) == ModelCheck.fingerprint(resized))
        assertFalse(ModelCheck.fingerprint(base) == ModelCheck.fingerprint(retimed))
        assertFalse(ModelCheck.fingerprint(base) == ModelCheck.fingerprint(removed))
    }
}

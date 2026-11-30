package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pre-download free-space guard (batch 3 item 1). */
class StorageSpaceTest {

    @Test
    fun exactlyEnoughSpaceIsFine() {
        assertFalse(StorageSpace.insufficient(freeBytes = 100L, neededBytes = 100L))
        assertFalse(StorageSpace.insufficient(freeBytes = 101L, neededBytes = 100L))
    }

    @Test
    fun oneByteShortIsInsufficient() {
        assertTrue(StorageSpace.insufficient(freeBytes = 99L, neededBytes = 100L))
        assertTrue(StorageSpace.insufficient(freeBytes = 0L, neededBytes = 100L))
    }

    @Test
    fun alreadyDownloadedBytesCountTowardsTheNeed() {
        // Half the pack is already on disk from an interrupted attempt:
        // only the other half still needs room.
        assertFalse(StorageSpace.insufficient(freeBytes = 50L, neededBytes = 100L, alreadyHaveBytes = 50L))
        assertTrue(StorageSpace.insufficient(freeBytes = 49L, neededBytes = 100L, alreadyHaveBytes = 50L))
        // Everything is already here: no space needed at all.
        assertFalse(StorageSpace.insufficient(freeBytes = 0L, neededBytes = 100L, alreadyHaveBytes = 100L))
        assertFalse(StorageSpace.insufficient(freeBytes = 0L, neededBytes = 100L, alreadyHaveBytes = 250L))
    }

    @Test
    fun megaBytesRoundsUp() {
        assertEquals(0L, StorageSpace.megaBytes(0L))
        assertEquals(1L, StorageSpace.megaBytes(1L))
        assertEquals(1L, StorageSpace.megaBytes(1_000_000L))
        assertEquals(2L, StorageSpace.megaBytes(1_000_001L))
        assertEquals(140L, StorageSpace.megaBytes(StorageSpace.WAKE_MODEL_NEEDED_BYTES))
    }

    @Test
    fun ttsEstimateIsThreeTimesTheZip() {
        // The parts, the reassembled zip and the extracted model at once.
        assertEquals(158_427_654L * 3, StorageSpace.ttsModelNeededBytes(BuiltinVoice.MELO))
    }

    @Test
    fun shortageMessageNamesBothAmounts() {
        val msg = StorageSpace.shortageMessage(neededBytes = 140_000_000L, freeBytes = 12_300_000L)
        assertTrue(msg, msg.contains("約140MB必要"))
        assertTrue(msg, msg.contains("約13MBしかありません"))
    }
}

package com.rusty.museecho.integrations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shared archive-retention policy (round-10 lightweighting):
 * newest K of a kind survive, the newest is never deleted,
 * non-archives and pairing/identity files are never touched.
 */
class ArchiveRetentionTest {
    private fun entry(name: String, mtime: Long) = ArchiveRetention.Entry(name, mtime)
    private val isBackup: (String) -> Boolean = { it.startsWith("muse-echo-backup-") && it.endsWith(".json") }

    @Test
    fun keepsTheNewestThreeByMtime() {
        val entries = listOf(
            entry("muse-echo-backup-20260101-0900.json", 100L),
            entry("muse-echo-backup-20260104-0900.json", 400L),
            entry("muse-echo-backup-20260102-0900.json", 200L),
            entry("muse-echo-backup-20260103-0900.json", 300L),
            entry("muse-echo-backup-20260105-0900.json", 500L),
        )
        assertEquals(
            listOf("muse-echo-backup-20260102-0900.json", "muse-echo-backup-20260101-0900.json"),
            ArchiveRetention.deletions(entries, keep = 3, matches = isBackup),
        )
    }

    @Test
    fun theNewestIsNeverDeletedEvenWithKeepZero() {
        val entries = listOf(
            entry("muse-echo-backup-a.json", 1L),
            entry("muse-echo-backup-b.json", 2L),
        )
        assertEquals(
            listOf("muse-echo-backup-a.json"),
            ArchiveRetention.deletions(entries, keep = 0, matches = isBackup),
        )
    }

    @Test
    fun pairingAndIdentityFilesAreNeverDeleted() {
        val entries = listOf(
            entry("identity.json", 1L),
            entry("pairing.json", 2L),
            entry("sdk_token", 3L),
            entry("muse-echo-backup-a.json", 4L),
            entry("muse-echo-backup-b.json", 5L),
            entry("muse-echo-backup-c.json", 6L),
            entry("muse-echo-backup-d.json", 7L),
            entry("notes.txt", 8L),
        )
        // Even a match-everything pattern must not reach them.
        val doomed = ArchiveRetention.deletions(entries, keep = 1) { true }
        assertTrue(doomed.none { it in ArchiveRetention.PROTECTED_NAMES })
        assertEquals(
            setOf("identity.json", "pairing.json", "sdk_token"),
            ArchiveRetention.PROTECTED_NAMES,
        )
    }

    @Test
    fun nonMatchingNamesAreUntouched() {
        val entries = listOf(
            entry("photo.jpg", 900L),
            entry("muse-echo-backup-a.json", 100L),
            entry("muse-echo-backup-b.json", 200L),
            entry("muse-echo-backup-c.json", 300L),
            entry("muse-echo-backup-d.json", 400L),
        )
        assertEquals(
            listOf("muse-echo-backup-a.json"),
            ArchiveRetention.deletions(entries, keep = 3, matches = isBackup),
        )
    }

    @Test
    fun nameOnlyFormMatchesTheHistoricalNameSortedPruning() {
        val names = listOf(
            "muse-echo-backup-20260102-0900.json",
            "muse-echo-backup-20260101-0900.json",
            "muse-echo-backup-20260103-0900.json",
            "other.json",
        )
        assertEquals(
            listOf("muse-echo-backup-20260101-0900.json"),
            ArchiveRetention.deletionsByName(names, keep = 2, matches = isBackup),
        )
        assertEquals(emptyList<String>(), ArchiveRetention.deletionsByName(names, keep = 3, matches = isBackup))
    }

    @Test
    fun defaultKeepIsThree() {
        assertEquals(3, ArchiveRetention.DEFAULT_KEEP)
    }
}

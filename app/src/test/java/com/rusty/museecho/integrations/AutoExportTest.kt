package com.rusty.museecho.integrations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scheduled export's due-check and file naming. */
class AutoExportTest {

    private val hour = 60 * 60_000L
    private val day = 24 * hour
    private val now = 1_700_000_000_000L

    private fun due(
        freq: AutoExportFreq = AutoExportFreq.DAILY,
        hasFolder: Boolean = true,
        lastMs: Long = 0L,
        lastTryMs: Long = 0L,
        nowMs: Long = now,
    ) = AutoExport.isDue(freq, hasFolder, lastMs, lastTryMs, nowMs)

    @Test
    fun offOrNoFolderIsNeverDue() {
        assertFalse(due(freq = AutoExportFreq.OFF))
        assertFalse(due(hasFolder = false))
        assertFalse(due(freq = AutoExportFreq.OFF, hasFolder = false, lastMs = now - 30 * day))
    }

    @Test
    fun neverExportedIsDue() {
        assertTrue(due())
        assertTrue(due(freq = AutoExportFreq.WEEKLY))
    }

    @Test
    fun dailyWaitsADay() {
        assertFalse(due(lastMs = now - 23 * hour, lastTryMs = now - 23 * hour))
        assertTrue(due(lastMs = now - day, lastTryMs = now - day))
        assertTrue(due(lastMs = now - 2 * day, lastTryMs = now - 2 * day))
    }

    @Test
    fun weeklyWaitsAWeek() {
        assertFalse(due(freq = AutoExportFreq.WEEKLY, lastMs = now - 6 * day, lastTryMs = now - 6 * day))
        assertTrue(due(freq = AutoExportFreq.WEEKLY, lastMs = now - 7 * day, lastTryMs = now - 7 * day))
    }

    @Test
    fun recentTrySuppressesRetry() {
        // A failed try half an hour ago: not due again yet, even though no
        // export has ever succeeded — the watchdog must not spam retries.
        assertFalse(due(lastTryMs = now - 30 * 60_000L))
        // An hour later it may try again.
        assertTrue(due(lastTryMs = now - 2 * hour))
    }

    @Test
    fun freqNamesRoundTripAndDefault() {
        assertEquals(AutoExportFreq.DAILY, AutoExportFreq.fromName("DAILY"))
        assertEquals(AutoExportFreq.WEEKLY, AutoExportFreq.fromName("WEEKLY"))
        assertEquals(AutoExportFreq.OFF, AutoExportFreq.fromName("OFF"))
        assertEquals(AutoExportFreq.OFF, AutoExportFreq.fromName(null))
        assertEquals(AutoExportFreq.OFF, AutoExportFreq.fromName("bogus"))
    }

    @Test
    fun pruneKeepsOnlyTheNewestGenerations() {
        val names = listOf(
            "muse-echo-backup-20261120-0900.json",
            "muse-echo-backup-20261127-0900.json",
            "muse-echo-backup-20261125-0900.json",
            "muse-echo-backup-20261129-0900.json",
        )
        // Timestamped names sort by age; keeping 2 drops the oldest two.
        assertEquals(
            listOf("muse-echo-backup-20261125-0900.json", "muse-echo-backup-20261120-0900.json"),
            AutoExport.pruneCandidates(names, keep = 2),
        )
        assertEquals(emptyList<String>(), AutoExport.pruneCandidates(names, keep = 4))
        assertEquals(emptyList<String>(), AutoExport.pruneCandidates(names, keep = 10))
    }

    @Test
    fun pruneNeverTouchesOtherFiles() {
        val names = listOf(
            "muse-echo-backup-20261120-0900.json",
            "muse-echo-backup-20261129-0900.json",
            "大切なメモ.json",
            "muse-echo-backup.json", // not one of ours: no timestamp
            "写真.jpg",
        )
        assertEquals(
            listOf("muse-echo-backup-20261120-0900.json"),
            AutoExport.pruneCandidates(names, keep = 1),
        )
        // A keep of 0 or less still keeps the newest one.
        assertEquals(
            listOf("muse-echo-backup-20261120-0900.json"),
            AutoExport.pruneCandidates(names, keep = 0),
        )
    }

    @Test
    fun fileNameIsTimestampedJson() {
        val name = AutoExport.fileName(now)
        assertTrue(name, name.matches(Regex("muse-echo-backup-\\d{8}-\\d{4}\\.json")))
    }
}

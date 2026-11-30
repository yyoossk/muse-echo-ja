package com.rusty.museecho.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreUpdateBackupTest {

    @Test
    fun fileNamesSortChronologically() {
        val older = PreUpdateBackup.fileName(1_700_000_000_000L)
        val newer = PreUpdateBackup.fileName(1_700_000_100_000L)
        assertTrue(older.startsWith("pre-update-backup-") && older.endsWith(".json"))
        assertTrue(newer > older)
    }

    @Test
    fun pruneKeepsOnlyTheNewestAndNeverTouchesOtherFiles() {
        val names = listOf(
            "pre-update-backup-20261129-120000.json",
            "pre-update-backup-20261130-120000.json",
            "pre-update-backup-20261128-120000.json",
            "pre-update-backup-20261127-120000.json",
            "errors.json",
            "timers.json",
        )
        assertEquals(
            listOf("pre-update-backup-20261127-120000.json"),
            PreUpdateBackup.pruneCandidates(names, keep = 3),
        )
        assertEquals(emptyList<String>(), PreUpdateBackup.pruneCandidates(names.take(2), keep = 3))
    }
}

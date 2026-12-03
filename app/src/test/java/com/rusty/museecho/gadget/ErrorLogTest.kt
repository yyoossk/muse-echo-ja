package com.rusty.museecho.gadget

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorLogTest {

    @Test
    fun recordsNewestLastAndCapsAtMax() {
        val file = Files.createTempFile("errors", ".json").toFile()
        val log = ErrorLog(file)
        repeat(ErrorLog.MAX + 5) { log.add("error $it") }
        val entries = log.read()
        assertEquals(ErrorLog.MAX, entries.size)
        // The oldest five were dropped; what remains runs error 5 .. error 29.
        assertTrue(entries.first().endsWith("error 5"))
        assertTrue(entries.last().endsWith("error ${ErrorLog.MAX + 4}"))
        file.delete()
    }

    @Test
    fun survivesReopenAndClears() {
        val file = Files.createTempFile("errors", ".json").toFile()
        val log = ErrorLog(file)
        log.add("boom")
        // Round-7: writes are buffered — a flush (a documented
        // flush point, as at service stop) puts the entry on disk.
        log.flush()
        assertEquals(1, ErrorLog(file).read().size)
        ErrorLog(file).clear()
        assertTrue(ErrorLog(file).read().isEmpty())
        file.delete()
    }

    @Test
    fun bufferedEntriesAreReadableBeforeTheyReachTheFile() {
        val file = Files.createTempFile("errors", ".json").toFile()
        val log = ErrorLog(file)
        log.add("first")
        log.add("second")
        // In-process reads see buffered entries immediately…
        assertEquals(2, log.read().size)
        // …while a fresh instance (the file alone) does not, until
        // a flush point.
        assertTrue(ErrorLog(file).read().isEmpty())
        log.flush()
        assertEquals(2, ErrorLog(file).read().size)
        file.delete()
    }

    @Test
    fun severeEntriesFlushImmediately() {
        val file = Files.createTempFile("errors", ".json").toFile()
        val log = ErrorLog(file)
        log.add("CRASH in main: IllegalStateException: boom @ somewhere")
        // No explicit flush: a crash record is on disk at once.
        assertEquals(1, ErrorLog(file).read().size)
        assertTrue(ErrorLog.isSevere("2026-11-30 12:00:00  CRASH in main"))
        assertFalse(ErrorLog.isSevere("2026-11-30 12:00:00  普通のエラー"))
        file.delete()
    }

    @Test
    fun countBoundFlushesTheBatch() {
        val file = Files.createTempFile("errors", ".json").toFile()
        val log = ErrorLog(file)
        repeat(ErrorLog.FLUSH_COUNT) { log.add("burst $it") }
        assertEquals(ErrorLog.FLUSH_COUNT, ErrorLog(file).read().size)
        file.delete()
    }

    @Test
    fun pruneOldDropsOnlyDatedStaleEntries() {
        val file = Files.createTempFile("errors", ".json").toFile()
        val log = ErrorLog(file)
        // Entries as add() writes them: "yyyy-MM-dd HH:mm:ss  message".
        val now = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            .parse("2026-11-30 12:00:00")!!.time
        file.writeText(
            """["2026-10-01 09:00:00  古いエラー","2026-11-29 09:00:00  新しいエラー","日付のない記録"]""",
        )
        assertEquals(1, log.pruneOld(now))
        val kept = log.read()
        assertEquals(2, kept.size)
        assertTrue(kept.none { it.contains("古いエラー") })
        assertTrue(kept.any { it.contains("新しいエラー") })
        assertTrue(kept.any { it.contains("日付のない記録") })
        // Nothing stale left: a second pass drops nothing.
        assertEquals(0, log.pruneOld(now))
        file.delete()
    }

    @Test
    fun duplicatesWithinTheWindowAreRecognised() {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        val t0 = fmt.parse("2026-11-30 12:00:00")!!.time
        val first = "2026-11-30 12:00:00  同じエラー"
        val again = "2026-11-30 12:00:05  同じエラー"
        val different = "2026-11-30 12:00:05  別のエラー"
        assertTrue(ErrorLog.isDuplicate(first, again, t0 + 5_000L))
        assertFalse(ErrorLog.isDuplicate(first, different, t0 + 5_000L))
        // Outside the window the same text is a new occurrence.
        assertFalse(ErrorLog.isDuplicate(first, again, t0 + ErrorLog.DEDUPE_WINDOW_MS + 1_000L))
        // No previous entry, or an undatable one: never a duplicate.
        assertFalse(ErrorLog.isDuplicate(null, again, t0))
        assertFalse(ErrorLog.isDuplicate("日付のない記録", again, t0))
    }

    @Test
    fun entriesCarryTheContextProvider() {
        val file = Files.createTempFile("errors", ".json").toFile()
        val log = ErrorLog(file)
        try {
            // No provider (the Setup viewer, tests): entries stay plain.
            log.add("plain")
            ErrorLog.contextProvider = { "直前の状態：画面：天気予報／操作：音声で質問（3秒前）" }
            log.add("with context")
            ErrorLog.contextProvider = { null }
            log.add("no context known")
        } finally {
            ErrorLog.contextProvider = null
        }
        val entries = log.read()
        assertEquals(3, entries.size)
        assertTrue(entries[0].endsWith("plain"))
        assertTrue(entries[1].endsWith("with context ｜ 直前の状態：画面：天気予報／操作：音声で質問（3秒前）"))
        assertTrue(entries[2].endsWith("no context known"))
        file.delete()
    }

    @Test
    fun missingOrBrokenFileReadsEmpty() {
        val file = Files.createTempFile("errors", ".json").toFile()
        file.writeText("not json")
        assertTrue(ErrorLog(file).read().isEmpty())
        file.delete()
    }
}

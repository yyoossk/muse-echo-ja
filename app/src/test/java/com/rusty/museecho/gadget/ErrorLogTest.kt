package com.rusty.museecho.gadget

import java.nio.file.Files
import org.junit.Assert.assertEquals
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
        ErrorLog(file).add("boom")
        assertEquals(1, ErrorLog(file).read().size)
        ErrorLog(file).clear()
        assertTrue(ErrorLog(file).read().isEmpty())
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

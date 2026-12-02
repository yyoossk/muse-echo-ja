package com.rusty.museecho.integrations

import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Board stores coalesce their file writes (round-3
 * lightweighting): an update is visible in the flow at once, the
 * file catches up on flush (or the debounce), a burst costs one
 * write with the latest value, and flushAll reaches every store.
 */
class JsonFileStateCoalesceTest {
    private fun store(dir: File, name: String = "store.json") =
        JsonFileState(File(dir, name), String.serializer(), "default")

    @Test
    fun updateIsVisibleImmediatelyButWrittenOnFlush() {
        val dir = Files.createTempDirectory("jfs").toFile()
        val file = File(dir, "store.json")
        val s = store(dir)
        s.update { "one" }
        assertEquals("one", s.value.value)
        // The debounce has not fired and nothing flushed: no file yet.
        assertFalse(file.exists())
        s.flush()
        assertTrue(file.exists())
        assertEquals("\"one\"", file.readText())
    }

    @Test
    fun burstCoalescesToTheLatestValue() {
        val dir = Files.createTempDirectory("jfs").toFile()
        val file = File(dir, "store.json")
        val s = store(dir)
        s.update { "a" }
        s.update { "b" }
        s.update { "c" }
        s.flush()
        assertEquals("\"c\"", file.readText())
        // A second flush with nothing new is a no-op (file untouched).
        val stamp = file.lastModified()
        Thread.sleep(20)
        s.flush()
        assertEquals(stamp, file.lastModified())
    }

    @Test
    fun flushAllReachesEveryStore() {
        val dir = Files.createTempDirectory("jfs").toFile()
        val a = store(dir, "a.json")
        val b = store(dir, "b.json")
        a.update { "A" }
        b.update { "B" }
        JsonFileState.flushAll()
        assertEquals("\"A\"", File(dir, "a.json").readText())
        assertEquals("\"B\"", File(dir, "b.json").readText())
    }

    @Test
    fun valueSurvivesReloadAfterFlush() {
        val dir = Files.createTempDirectory("jfs").toFile()
        val s = store(dir)
        s.update { "kept" }
        s.flush()
        val reloaded = store(dir)
        assertEquals("kept", reloaded.value.value)
    }
}

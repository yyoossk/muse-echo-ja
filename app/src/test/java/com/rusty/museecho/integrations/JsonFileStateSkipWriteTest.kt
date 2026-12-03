package com.rusty.museecho.integrations

import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The differential store write (round-6 lightweighting): a flush
 * whose value encodes to exactly what the file already holds does
 * not rewrite the file; a changed value still does. Proved with a
 * sentinel: if the second flush rewrote the file, the sentinel
 * planted in it would be gone.
 */
class JsonFileStateSkipWriteTest {

    @Test
    fun unchangedValueIsNotRewrittenButAChangedOneIs() {
        val dir = Files.createTempDirectory("jfs-skip").toFile()
        val file = File(dir, "store.json")
        val s = JsonFileState(file, String.serializer(), "default")
        s.update { "one" }
        s.flush()
        assertEquals("\"one\"", file.readText())

        file.writeText("sentinel")
        s.update { it } // an update that lands on the same value
        s.flush()
        assertEquals("sentinel", file.readText())

        s.update { "two" }
        s.flush()
        assertEquals("\"two\"", file.readText())
    }

    @Test
    fun aFreshStoreOverAnExistingFileSkipsAnUnchangedFlush() {
        val dir = Files.createTempDirectory("jfs-skip2").toFile()
        val file = File(dir, "store.json")
        file.writeText("\"kept\"")
        val s = JsonFileState(file, String.serializer(), "default")
        assertEquals("kept", s.value.value)
        file.writeText("sentinel")
        s.update { it }
        s.flush()
        assertEquals("sentinel", file.readText())
    }
}

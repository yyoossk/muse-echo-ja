package com.rusty.museecho.gadget

import com.rusty.museecho.protocol.Store
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingExportTest {
    @Test
    fun nothingToExportWhenUnpaired() {
        val dir = Files.createTempDirectory("pairexport").toFile()
        assertTrue(PairingExport.stateFiles(dir).isEmpty())
        assertEquals(
            listOf("identity.json", "pairing.json", "sdk_token"),
            PairingExport.FILE_NAMES,
        )
        // The names are Store's constants — the same set importDroppedFiles reads.
        assertEquals(Store.IDENTITY_FILE, PairingExport.FILE_NAMES[0])
        assertEquals(Store.PAIRING_FILE, PairingExport.FILE_NAMES[1])
        assertEquals(Store.SDK_TOKEN_FILE, PairingExport.FILE_NAMES[2])
    }

    @Test
    fun stateFilesComeInExportOrderAndSkipMissing() {
        val dir = Files.createTempDirectory("pairexport").toFile()
        // Written in reverse order on disk; export order stays fixed.
        File(dir, Store.SDK_TOKEN_FILE).writeText("mgst_x")
        File(dir, Store.IDENTITY_FILE).writeText("""{"mac":"AA:BB:CC:DD:EE:FF"}""")
        val files = PairingExport.stateFiles(dir)
        assertEquals(listOf("identity.json", "sdk_token"), files.map { it.name })

        File(dir, Store.PAIRING_FILE).writeText("{}")
        assertEquals(
            listOf("identity.json", "pairing.json", "sdk_token"),
            PairingExport.stateFiles(dir).map { it.name },
        )
    }

    @Test
    fun directoriesWithPairingNamesDoNotCount() {
        val dir = Files.createTempDirectory("pairexport").toFile()
        File(dir, Store.PAIRING_FILE).mkdir()
        assertTrue(PairingExport.stateFiles(dir).isEmpty())
    }
}

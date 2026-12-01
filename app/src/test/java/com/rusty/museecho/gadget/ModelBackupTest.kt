package com.rusty.museecho.gadget

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelBackupTest {
    private fun tempDir(): File = Files.createTempDirectory("model-backup-test").toFile()

    private fun File.write(rel: String, text: String = "x") {
        val f = File(this, rel)
        f.parentFile?.mkdirs()
        f.writeText(text)
    }

    @Test
    fun collectEntriesCoversTheWakeModel() {
        val root = tempDir()
        val wake = File(root, "vosk-model").apply {
            write("am/model.bin")
            write("graph/Gr.fst")
            write("conf/mfcc.conf")
            write("ivector/ivector.bin")
        }
        val entries = ModelBackup.collectEntries(wake)
        assertEquals(
            listOf(
                "wake/am/model.bin",
                "wake/conf/mfcc.conf",
                "wake/graph/Gr.fst",
                "wake/ivector/ivector.bin",
            ),
            entries.map { it.path },
        )
        assertTrue(entries.all { it.bytes > 0 })
        // A missing dir contributes nothing rather than failing.
        assertTrue(ModelBackup.collectEntries(File(root, "nope")).isEmpty())
    }

    @Test
    fun manifestRoundTripsAndRejectsForeignContent() {
        val entries = listOf(
            ModelBackup.Entry("wake/am/model.bin", 12L),
        )
        assertEquals(entries, ModelBackup.decodeManifest(ModelBackup.encodeManifest(entries)))
        assertNull(ModelBackup.decodeManifest("not json"))
        assertNull(ModelBackup.decodeManifest("""{"files":[{"path":"../evil","bytes":1}]}"""))
        assertNull(ModelBackup.decodeManifest("""{"files":[{"path":"settings/x","bytes":1}]}"""))
        assertNull(ModelBackup.decodeManifest("""{"files":[{"path":"wake//am","bytes":1}]}"""))
    }

    @Test
    fun oldBackupsWithBuiltinEntriesDecodeToWakeOnly() {
        // Backups written while the built-in voice existed also list its
        // pack under tts/; those entries are ignored, not an error.
        val manifest = ModelBackup.encodeManifest(listOf(
            ModelBackup.Entry("wake/am/model.bin", 12L),
            ModelBackup.Entry("tts/melo-ja/model.onnx", 34L),
        ))
        assertEquals(
            listOf(ModelBackup.Entry("wake/am/model.bin", 12L)),
            ModelBackup.decodeManifest(manifest),
        )
    }

    @Test
    fun missingModelsNamesWhatIsIncomplete() {
        val complete = listOf(
            "wake/am/a", "wake/graph/a", "wake/conf/a", "wake/ivector/a",
        ).map { ModelBackup.Entry(it, 1L) }
        assertEquals(emptyList<String>(), ModelBackup.missingModels(complete))
        // No wake entries at all: that model simply isn't in this backup.
        assertEquals(emptyList<String>(), ModelBackup.missingModels(emptyList()))
        val brokenWake = complete.filter { !it.path.startsWith("wake/graph") }
        assertEquals(listOf("ウェイクワードのモデル"), ModelBackup.missingModels(brokenWake))
    }
}

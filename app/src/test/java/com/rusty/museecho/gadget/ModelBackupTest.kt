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
    fun collectEntriesCoversBothModels() {
        val root = tempDir()
        val wake = File(root, "vosk-model").apply {
            write("am/model.bin")
            write("graph/Gr.fst")
            write("conf/mfcc.conf")
            write("ivector/ivector.bin")
        }
        val tts = File(root, "melo-ja").apply {
            write("model.onnx")
            write("lexicon.txt")
            write("tokens.txt")
        }
        val entries = ModelBackup.collectEntries(wake, tts)
        assertEquals(
            listOf(
                "tts/melo-ja/lexicon.txt",
                "tts/melo-ja/model.onnx",
                "tts/melo-ja/tokens.txt",
                "wake/am/model.bin",
                "wake/conf/mfcc.conf",
                "wake/graph/Gr.fst",
                "wake/ivector/ivector.bin",
            ),
            entries.map { it.path },
        )
        assertTrue(entries.all { it.bytes > 0 })
        // A missing dir contributes nothing rather than failing.
        assertTrue(ModelBackup.collectEntries(File(root, "nope"), File(root, "nada")).isEmpty())
    }

    @Test
    fun manifestRoundTripsAndRejectsForeignContent() {
        val entries = listOf(
            ModelBackup.Entry("wake/am/model.bin", 12L),
            ModelBackup.Entry("tts/melo-ja/model.onnx", 34L),
        )
        assertEquals(entries, ModelBackup.decodeManifest(ModelBackup.encodeManifest(entries)))
        assertNull(ModelBackup.decodeManifest("not json"))
        assertNull(ModelBackup.decodeManifest("""{"files":[{"path":"../evil","bytes":1}]}"""))
        assertNull(ModelBackup.decodeManifest("""{"files":[{"path":"settings/x","bytes":1}]}"""))
        assertNull(ModelBackup.decodeManifest("""{"files":[{"path":"wake//am","bytes":1}]}"""))
    }

    @Test
    fun missingModelsNamesWhatIsIncomplete() {
        val complete = listOf(
            "wake/am/a", "wake/graph/a", "wake/conf/a", "wake/ivector/a",
            "tts/melo-ja/model.onnx", "tts/melo-ja/lexicon.txt", "tts/melo-ja/tokens.txt",
        ).map { ModelBackup.Entry(it, 1L) }
        assertEquals(emptyList<String>(), ModelBackup.missingModels(complete))
        // No wake entries at all: that model simply isn't in this backup.
        assertEquals(emptyList<String>(), ModelBackup.missingModels(complete.drop(4)))
        val brokenWake = complete.filter { !it.path.startsWith("wake/graph") }
        assertEquals(listOf("ウェイクワードのモデル"), ModelBackup.missingModels(brokenWake))
        val brokenTts = complete.filter { it.path != "tts/melo-ja/tokens.txt" }
        assertEquals(listOf("内蔵音声のモデル"), ModelBackup.missingModels(brokenTts))
    }
}

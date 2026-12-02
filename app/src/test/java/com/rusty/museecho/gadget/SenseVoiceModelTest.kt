package com.rusty.museecho.gadget

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The SenseVoice model's presence check: both hosted files must be in
 * the model folder before a voice note is transcribed on the device —
 * with only one of them, transcription would fail and the note would
 * fall back to audio anyway, so the check must not claim otherwise.
 */
class SenseVoiceModelTest {
    private fun tempDir(): File = Files.createTempDirectory("sense-voice-test").toFile()

    private fun File.write(rel: String) {
        val f = File(this, rel)
        f.parentFile?.mkdirs()
        f.writeText("x")
    }

    @Test
    fun emptyDirIsAbsent() {
        assertFalse(SenseVoiceModel.presentIn(tempDir()))
    }

    @Test
    fun modelAloneIsAbsent() {
        val dir = tempDir()
        dir.write(SenseVoiceModel.MODEL_FILE)
        assertFalse(SenseVoiceModel.presentIn(dir))
    }

    @Test
    fun tokensAloneIsAbsent() {
        val dir = tempDir()
        dir.write(SenseVoiceModel.TOKENS_FILE)
        assertFalse(SenseVoiceModel.presentIn(dir))
    }

    @Test
    fun bothFilesArePresent() {
        val dir = tempDir()
        dir.write(SenseVoiceModel.MODEL_FILE)
        dir.write(SenseVoiceModel.TOKENS_FILE)
        assertTrue(SenseVoiceModel.presentIn(dir))
    }

    @Test
    fun directoriesDoNotCount() {
        val dir = tempDir()
        File(dir, SenseVoiceModel.MODEL_FILE).mkdirs()
        File(dir, SenseVoiceModel.TOKENS_FILE).mkdirs()
        assertFalse(SenseVoiceModel.presentIn(dir))
    }

    @Test
    fun unverifiedUntilTheStampMatches() {
        val dir = tempDir()
        dir.write(SenseVoiceModel.MODEL_FILE)
        dir.write(SenseVoiceModel.TOKENS_FILE)
        // No stamp: the background SHA-256 check has not passed (yet).
        assertFalse(SenseVoiceModel.verifiedIn(dir))
        File(dir, SenseVoiceModel.VERIFIED_FILE).writeText(SenseVoiceModel.stampOf(dir))
        assertTrue(SenseVoiceModel.verifiedIn(dir))
    }

    @Test
    fun aReplacedFileInvalidatesTheStamp() {
        val dir = tempDir()
        dir.write(SenseVoiceModel.MODEL_FILE)
        dir.write(SenseVoiceModel.TOKENS_FILE)
        File(dir, SenseVoiceModel.VERIFIED_FILE).writeText(SenseVoiceModel.stampOf(dir))
        assertTrue(SenseVoiceModel.verifiedIn(dir))
        // Different bytes under the same name: size (part of the stamp) changes.
        File(dir, SenseVoiceModel.MODEL_FILE).writeText("longer content")
        assertFalse(SenseVoiceModel.verifiedIn(dir))
    }
}

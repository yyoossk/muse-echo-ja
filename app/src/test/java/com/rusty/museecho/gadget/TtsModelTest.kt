package com.rusty.museecho.gadget

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The multi-part hosting contract for the built-in voice pack: the app
 * reassembles part1..part4 in order and only trusts the zip when its
 * SHA-256 matches the pinned value. */
class TtsModelTest {

    @Test
    fun meloPartsAreFourInOrderUnderTheHostingRelease() {
        val parts = BuiltinVoice.MELO.partUrls
        assertEquals(4, parts.size)
        parts.forEachIndexed { index, url ->
            assertEquals(
                "https://github.com/yyoossk/muse-echo-ja/releases/download/" +
                    "tts-melo-ja-v2/tts-model-melo-ja-v2.zip.part${index + 1}",
                url,
            )
        }
    }

    @Test
    fun meloPackHashAndSizeArePinned() {
        assertEquals(
            "d72579682214b880d8fe5602ba2ca42c423fc7371a047342ca29db76b7857f13",
            BuiltinVoice.MELO.zipSha256,
        )
        assertEquals(158_427_654L, BuiltinVoice.MELO.zipBytes)
    }

    @Test
    fun meloSupersededDirsCoverTheV1PackOnly() {
        val parent = File("tts")
        assertEquals(
            listOf(File(parent, "melo-ja")),
            TtsModel.supersededDirs(parent, BuiltinVoice.MELO),
        )
        // The current pack's own directory must never be on the list.
        assertTrue(
            TtsModel.supersededDirs(parent, BuiltinVoice.MELO)
                .none { it.name == BuiltinVoice.MELO.dirName },
        )
    }

    @Test
    fun sha256HexMatchesKnownDigest() {
        val file = File.createTempFile("tts-model-test", ".bin")
        try {
            file.writeText("abc")
            // SHA-256("abc"), the FIPS 180-4 example value.
            assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                TtsModel.sha256Hex(file),
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun sha256HexDiffersForDifferentContent() {
        val file = File.createTempFile("tts-model-test", ".bin")
        try {
            file.writeText("abd")
            assertTrue(TtsModel.sha256Hex(file) != BuiltinVoice.MELO.zipSha256)
        } finally {
            file.delete()
        }
    }
}

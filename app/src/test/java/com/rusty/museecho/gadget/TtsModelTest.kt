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
                    "tts-melo-ja-v1/tts-model-melo-ja.zip.part${index + 1}",
                url,
            )
        }
    }

    @Test
    fun meloPackHashAndSizeArePinned() {
        assertEquals(
            "7246bc5f57bb464429f90aad2f20bc80c687bc85aaf9f7f3955b35d211460769",
            BuiltinVoice.MELO.zipSha256,
        )
        assertEquals(158_396_013L, BuiltinVoice.MELO.zipBytes)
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

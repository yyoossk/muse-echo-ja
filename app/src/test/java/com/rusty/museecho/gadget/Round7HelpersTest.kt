package com.rusty.museecho.gadget

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-7 lightweighting: the wake grammar cache, the pre-Vosk
 * speech-segment gate, the learned short-note threshold, the
 * fixed-phrase speech allowlist, the wake model's verified stamp,
 * the HTTP cache's token guard and the per-path thread counts.
 */
class Round7HelpersTest {

    // -- GrammarCache ------------------------------------------------

    @Test
    fun grammarFingerprintFollowsWordsAndModel() {
        val entries = listOf("ねえ ミューズ", "ストップ", "[unk]")
        val base = GrammarCache.fingerprint(entries, "model-a")
        assertEquals(base, GrammarCache.fingerprint(entries, "model-a"))
        // A word change or a model change names a different grammar.
        assertNotEquals(base, GrammarCache.fingerprint(entries + "はい", "model-a"))
        assertNotEquals(base, GrammarCache.fingerprint(entries, "model-b"))
        assertTrue(GrammarCache.fileNameFor(base).endsWith(GrammarCache.FILE_SUFFIX))
        assertEquals(GrammarCache.fileNameFor(base), GrammarCache.fileNameFor(base))
    }

    @Test
    fun grammarCacheReusesUntilTheFingerprintChanges() {
        val dir = Files.createTempDirectory("grammar-cache").toFile()
        var builds = 0
        val entries = listOf("ねえ ミューズ", "[unk]")
        val first = GrammarCache.grammar(dir, entries, "stamp-1") { builds++; "grammar-one" }
        assertEquals("grammar-one", first)
        assertEquals(1, builds)
        // Same words, same model: read back, not rebuilt.
        val second = GrammarCache.grammar(dir, entries, "stamp-1") { builds++; "grammar-two" }
        assertEquals("grammar-one", second)
        assertEquals(1, builds)
        // A replaced model invalidates the cached grammar.
        val third = GrammarCache.grammar(dir, entries, "stamp-2") { builds++; "grammar-three" }
        assertEquals("grammar-three", third)
        assertEquals(2, builds)
        dir.deleteRecursively()
    }

    @Test
    fun grammarCacheServesFromMemoryAfterTheFileIsGone() {
        // Round-9: the in-memory layer — once a grammar has been
        // built (or read), deleting its cache file does not force
        // a rebuild; clear() drops the memory layer too.
        val dir = Files.createTempDirectory("grammar-cache-mem").toFile()
        var builds = 0
        val entries = listOf("ねえ ミューズ", "[unk]")
        val first = GrammarCache.grammar(dir, entries, "stamp-mem") { builds++; "grammar-mem" }
        assertEquals("grammar-mem", first)
        dir.listFiles()?.forEach { it.delete() }
        val second = GrammarCache.grammar(dir, entries, "stamp-mem") { builds++; "grammar-rebuilt" }
        assertEquals("grammar-mem", second)
        assertEquals(1, builds)
        GrammarCache.clear(dir)
        val third = GrammarCache.grammar(dir, entries, "stamp-mem") { builds++; "grammar-rebuilt" }
        assertEquals("grammar-rebuilt", third)
        assertEquals(2, builds)
        GrammarCache.clear(dir)
        dir.deleteRecursively()
    }

    @Test
    fun grammarModelStampChangesWithTheModelFolder() {
        val dir = Files.createTempDirectory("wake-model").toFile()
        File(dir, "am").mkdirs()
        val before = GrammarCache.modelStamp(dir)
        File(dir, "am/final.mdl").writeBytes(byteArrayOf(1, 2, 3))
        assertNotEquals(before, GrammarCache.modelStamp(dir))
        dir.deleteRecursively()
    }

    // -- SpeechSegmentGate --------------------------------------------

    @Test
    fun segmentGateSilenceNeverPasses() {
        val gate = SpeechSegmentGate()
        repeat(200) {
            assertEquals(SpeechSegmentGate.Decision.BLOCKED, gate.onFrame(false))
        }
        assertFalse(gate.isOpen)
        assertEquals(0, gate.preRollToReplay())
    }

    @Test
    fun segmentGateSustainedSpeechPasses() {
        val gate = SpeechSegmentGate(sustainedFrames = 3)
        assertEquals(SpeechSegmentGate.Decision.BLOCKED, gate.onFrame(true))
        assertEquals(SpeechSegmentGate.Decision.BLOCKED, gate.onFrame(true))
        assertEquals(SpeechSegmentGate.Decision.OPENED, gate.onFrame(true))
        assertTrue(gate.isOpen)
        assertEquals(SpeechSegmentGate.Decision.FEEDING, gate.onFrame(true))
    }

    @Test
    fun segmentGateBlipsNeverOpenIt() {
        val gate = SpeechSegmentGate(sustainedFrames = 3)
        // Loud, quiet, loud, loud, quiet…: never three in a row.
        val pattern = listOf(true, false, true, true, false, true, true, false, true)
        for (speech in pattern) {
            assertEquals(SpeechSegmentGate.Decision.BLOCKED, gate.onFrame(speech))
        }
        assertFalse(gate.isOpen)
    }

    @Test
    fun segmentGateOnsetPreRollIsPreserved() {
        val gate = SpeechSegmentGate(sustainedFrames = 3, preRollFrames = 8)
        repeat(3) { gate.onFrame(true) }
        // The frame that opened the gate reports the full pre-roll,
        // so the caller replays the onset the gate waited through.
        assertEquals(8, gate.preRollToReplay())
    }

    @Test
    fun segmentGateHoldsThroughPausesThenCloses() {
        val gate = SpeechSegmentGate(sustainedFrames = 2, hangoverFrames = 3)
        gate.onFrame(true)
        assertEquals(SpeechSegmentGate.Decision.OPENED, gate.onFrame(true))
        // A short pause inside the phrase keeps the gate open.
        assertEquals(SpeechSegmentGate.Decision.FEEDING, gate.onFrame(false))
        assertEquals(SpeechSegmentGate.Decision.FEEDING, gate.onFrame(true))
        // A long quiet run closes it again.
        repeat(3) { assertEquals(SpeechSegmentGate.Decision.FEEDING, gate.onFrame(false)) }
        assertEquals(SpeechSegmentGate.Decision.BLOCKED, gate.onFrame(false))
        assertFalse(gate.isOpen)
    }

    // -- AdaptiveNoteThreshold -----------------------------------------

    @Test
    fun adaptiveThresholdTargetsFollowDecodeSpeed() {
        // At the reference RTF the boundary is the round-6 default.
        assertEquals(5.0, AdaptiveNoteThreshold.targetSeconds(AdaptiveNoteThreshold.REFERENCE_RTF), 1e-9)
        // Faster decoding earns a later streaming boundary…
        assertTrue(AdaptiveNoteThreshold.targetSeconds(0.25) > 5.0)
        // …slower decoding an earlier one.
        assertTrue(AdaptiveNoteThreshold.targetSeconds(1.0) < 5.0)
        // No measurement: the default.
        assertEquals(5.0, AdaptiveNoteThreshold.targetSeconds(0.0), 1e-9)
        assertEquals(5.0, AdaptiveNoteThreshold.targetSeconds(Double.NaN), 1e-9)
    }

    @Test
    fun adaptiveThresholdIsClampedToSafeLimits() {
        assertEquals(AdaptiveNoteThreshold.MIN_SECONDS, AdaptiveNoteThreshold.targetSeconds(100.0), 1e-9)
        assertEquals(AdaptiveNoteThreshold.MAX_SECONDS, AdaptiveNoteThreshold.targetSeconds(0.001), 1e-9)
        // Even a wild stored value or a wild measurement stays in range.
        assertTrue(AdaptiveNoteThreshold.updatedThreshold(10_000_000, 0.5) <= AdaptiveNoteThreshold.MAX_BYTES)
        assertTrue(AdaptiveNoteThreshold.updatedThreshold(1, 0.5) >= AdaptiveNoteThreshold.MIN_BYTES)
        assertTrue(AdaptiveNoteThreshold.updatedThreshold(160_000, 100.0) >= AdaptiveNoteThreshold.MIN_BYTES)
    }

    @Test
    fun adaptiveThresholdWalksTowardTheTarget() {
        // A fast decode (RTF 0.25 → target 10 s) raises the boundary…
        val raised = AdaptiveNoteThreshold.updatedThreshold(160_000, 0.25)
        assertTrue(raised > 160_000)
        // …but only a step: one measurement never swings it fully.
        assertTrue(raised < AdaptiveNoteThreshold.MAX_BYTES)
        // A slow decode (RTF 2 → target 2 s) lowers it.
        val lowered = AdaptiveNoteThreshold.updatedThreshold(160_000, 2.0)
        assertTrue(lowered < 160_000)
        assertTrue(lowered > AdaptiveNoteThreshold.MIN_BYTES)
        // RTF math: 5 s of audio decoded in 2.5 s is RTF 0.5.
        assertEquals(0.5, AdaptiveNoteThreshold.rtfOf(160_000, 2_500), 1e-9)
        assertEquals(0.0, AdaptiveNoteThreshold.rtfOf(0, 100), 0.0)
    }

    // -- FixedPhraseSpeech ----------------------------------------------

    @Test
    fun fixedPhrasesAreExactlyTheCountdownNumbers() {
        assertTrue(FixedPhraseSpeech.isFixed("三"))
        assertTrue(FixedPhraseSpeech.isFixed("二"))
        assertTrue(FixedPhraseSpeech.isFixed("一"))
        assertEquals(
            setOf(TimerCountdown.word(1), TimerCountdown.word(2), TimerCountdown.word(3)),
            FixedPhraseSpeech.PHRASES,
        )
    }

    @Test
    fun arbitraryTextIsNeverFixed() {
        // Conversation text, dynamic announcements and even the
        // fixed Setup sample (it auditions the current voice) are
        // never cacheable.
        assertFalse(FixedPhraseSpeech.isFixed("こんにちは。ミューズです。この声と速さで読み上げます。"))
        assertFalse(FixedPhraseSpeech.isFixed("タイマー が終わりました"))
        assertFalse(FixedPhraseSpeech.isFixed("三時です"))
        assertFalse(FixedPhraseSpeech.isFixed(""))
        assertFalse(FixedPhraseSpeech.isFixed("三 "))
    }

    @Test
    fun fixedPhraseFileNamesAreStableAndDistinct() {
        assertEquals(FixedPhraseSpeech.fileNameFor("三"), FixedPhraseSpeech.fileNameFor("三"))
        assertNotEquals(FixedPhraseSpeech.fileNameFor("三"), FixedPhraseSpeech.fileNameFor("二"))
        assertFalse(FixedPhraseSpeech.isPlayable(null))
        assertFalse(FixedPhraseSpeech.isPlayable(File("/nonexistent/fixed.wav")))
    }

    // -- WakeModel verified stamp ----------------------------------------

    @Test
    fun wakeModelStampProvesAndInvalidates() {
        val dir = Files.createTempDirectory("wake-model-stamp").toFile()
        File(dir, "am").mkdirs()
        File(dir, "graph").mkdirs()
        // Present but unproven: no stamp, not verified.
        assertTrue(WakeModel.presentIn(dir))
        assertFalse(WakeModel.verifiedIn(dir))
        WakeModel.markVerified(dir)
        assertTrue(WakeModel.verifiedIn(dir))
        // A part changing under the stamp invalidates it.
        File(dir, "am/extra.mdl").writeBytes(byteArrayOf(9))
        assertFalse(WakeModel.verifiedIn(dir))
        dir.deleteRecursively()
    }

    // -- SharedHttp token guard -------------------------------------------

    @Test
    fun httpCacheTokenGuard() {
        assertTrue(SharedHttp.carriesToken(setOf("Authorization"), emptySet()))
        assertTrue(SharedHttp.carriesToken(emptySet(), setOf("access_token")))
        assertTrue(SharedHttp.carriesToken(emptySet(), setOf("TOKEN")))
        assertFalse(SharedHttp.carriesToken(setOf("User-Agent"), setOf("latitude", "longitude")))
        assertEquals(10L * 1024 * 1024, SharedHttp.DISK_CACHE_BYTES)
    }

    // -- SenseVoiceConfig per-path threads ---------------------------------

    @Test
    fun threadsForPathSplitsOneShotAndStreaming() {
        // One-shot: the device's full (bounded) share.
        assertEquals(4, SenseVoiceConfig.threadsForPath(4, streaming = false))
        assertEquals(4, SenseVoiceConfig.threadsForPath(8, streaming = false))
        assertEquals(3, SenseVoiceConfig.threadsForPath(3, streaming = false))
        // Streaming: the few-thread build, whatever the device.
        assertEquals(2, SenseVoiceConfig.threadsForPath(4, streaming = true))
        assertEquals(2, SenseVoiceConfig.threadsForPath(8, streaming = true))
        // Thermal reduction still applies on top of either path.
        assertEquals(2, ThermalPolicy.threadCap(ThermalPolicy.STATUS_SEVERE, SenseVoiceConfig.threadsForPath(8, streaming = false)))
    }
}

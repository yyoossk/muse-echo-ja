package com.rusty.museecho.gadget

import com.rusty.museecho.integrations.History
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-8 lightweighting: the single-pass audio pipeline, the
 * coarsened timer tick, source-aligned fetch cadence, the :stt
 * idle exit, the shared/private model decisions, and the smaller
 * policies (history retention, executor sizing, decode config,
 * watcher freshness).
 */
class Round8HelpersTest {

    private val frame = VoiceTrim.FRAME_SAMPLES

    /** PCM built from (amplitude, frameCount) segments (constant amplitude: RMS = |amplitude|). */
    private fun pcm(vararg segments: Pair<Int, Int>): ByteArray {
        val total = segments.sumOf { it.second } * frame
        val out = ByteArray(total * 2)
        var sample = 0
        for ((amp, frames) in segments) {
            repeat(frames * frame) {
                out[2 * sample] = (amp and 0xFF).toByte()
                out[2 * sample + 1] = ((amp shr 8) and 0xFF).toByte()
                sample++
            }
        }
        return out
    }

    // -- Item 2: AudioPrep is VoiceTrim.trim, plus its energy map -------------

    private fun assertPrepEqualsTrim(input: ByteArray, floor: Double = VoiceTrim.SPEECH_RMS_MIN) {
        val prepared = AudioPrep.prepare(input, frame, null, floor)
        val trimmed = VoiceTrim.trim(input, frame, null, floor)
        assertArrayEquals(trimmed, prepared.pcm)
        assertArrayEquals(VoiceTrim.frameRms(trimmed), prepared.frameRms, 0.001)
    }

    @Test
    fun prepMatchesTrimAcrossShapes() {
        assertPrepEqualsTrim(pcm(0 to 20, 8000 to 10, 0 to 20)) // head/tail cut
        assertPrepEqualsTrim(pcm(8000 to 5, 0 to 40, 8000 to 5)) // long internal silence compressed
        assertPrepEqualsTrim(pcm(0 to 30)) // no speech at all
        assertPrepEqualsTrim(pcm(8000 to 12)) // all speech
        assertPrepEqualsTrim(pcm(0 to 3, 8000 to 4, 0 to 3, 8000 to 4, 0 to 3)) // short pauses kept whole
        assertPrepEqualsTrim(pcm(0 to 20, 8000 to 10, 0 to 20), floor = 40.0) // room-calibrated floor
        assertPrepEqualsTrim(ByteArray(0))
        assertPrepEqualsTrim(ByteArray(37)) // not a whole frame
    }

    @Test
    fun prepReturnsTheInputItselfWhenNothingIsCut() {
        val input = pcm(8000 to 12)
        val prepared = AudioPrep.prepare(input)
        assertSame(input, prepared.pcm)
        assertArrayEquals(VoiceTrim.frameRms(input), prepared.frameRms, 0.001)
    }

    @Test
    fun prepHonoursPrecomputedRms() {
        val input = pcm(0 to 20, 8000 to 10, 0 to 20)
        val rms = VoiceTrim.frameRms(input)
        val prepared = AudioPrep.prepare(input, frame, rms, VoiceTrim.SPEECH_RMS_MIN)
        assertArrayEquals(VoiceTrim.trim(input, frame, rms, VoiceTrim.SPEECH_RMS_MIN), prepared.pcm)
    }

    // -- Item 8: the timer tick policy ----------------------------------------

    @Test
    fun tickIsFineOnScreenOnOrRinging() {
        assertEquals(TimerTickPolicy.FINE_MS, TimerTickPolicy.delayMs(screenOff = false, nearestDueInMs = 3_600_000, ringing = false))
        assertEquals(TimerTickPolicy.FINE_MS, TimerTickPolicy.delayMs(screenOff = true, nearestDueInMs = 3_600_000, ringing = true))
    }

    @Test
    fun tickCoarsensOnlyWhenFarAndNeverOvershootsTheDeadline() {
        assertEquals(TimerTickPolicy.COARSE_CAP_MS, TimerTickPolicy.delayMs(true, 3_600_000, false))
        assertEquals(20_000L, TimerTickPolicy.delayMs(true, 20_000, false))
        assertEquals(TimerTickPolicy.FINE_MS, TimerTickPolicy.delayMs(true, 10_000, false))
        assertEquals(TimerTickPolicy.FINE_MS, TimerTickPolicy.delayMs(true, -5_000, false)) // overdue: fire now
        assertEquals(TimerTickPolicy.COARSE_CAP_MS, TimerTickPolicy.delayMs(true, null, false))
        // The exactness property: for any future deadline, the sleep
        // is never longer than the time left to it (past the fine
        // window, where the sleep is the fine tick by design).
        for (due in listOf(15_001L, 16_000L, 29_999L, 30_000L, 30_001L, 90_000L, 86_400_000L)) {
            val d = TimerTickPolicy.delayMs(true, due, false)
            assertTrue("due=$due delay=$d", d <= due)
            assertTrue("due=$due delay=$d", d >= TimerTickPolicy.FINE_MS)
        }
    }

    @Test
    fun nearestDuePicksTheMinimum() {
        assertEquals(5_000L, TimerTickPolicy.nearestDueInMs(listOf(10_000, 5_000, 9_000), 0))
        assertEquals(null, TimerTickPolicy.nearestDueInMs(emptyList(), 0))
    }

    // -- Item 9: fetch cadence -------------------------------------------------

    @Test
    fun weatherCadenceWaitsForTheSourceCycleWithTheOldCadenceAsFloor() {
        val t0 = 1_700_000_000_000L
        // A fetch just made: the next one is a full source cycle away.
        assertEquals(FetchCadence.WEATHER_SOURCE_CYCLE_MS, FetchCadence.afterSuccessMs(t0, t0))
        // Half a cycle later: still half a cycle to wait (above the floor).
        assertEquals(30 * 60_000L, FetchCadence.afterSuccessMs(t0, t0 + 30 * 60_000L))
        // A fetch already older than a cycle: refetch at the floor, not at once.
        assertEquals(FetchCadence.WEATHER_FLOOR_MS, FetchCadence.afterSuccessMs(t0, t0 + 3_600_000L))
    }

    // -- Item 4: the :stt idle exit --------------------------------------------

    @Test
    fun sttExitsOnlyWhenLongIdleReleasedAndStreamless() {
        val t0 = 1_000_000L
        assertTrue(SttIdleExit.shouldExit(t0, t0 + SttIdleExit.IDLE_EXIT_MS, recognizerResident = false, streamsOpen = false))
        assertFalse(SttIdleExit.shouldExit(t0, t0 + SttIdleExit.IDLE_EXIT_MS - 1, false, false))
        assertFalse(SttIdleExit.shouldExit(t0, t0 + SttIdleExit.IDLE_EXIT_MS, recognizerResident = true, streamsOpen = false))
        assertFalse(SttIdleExit.shouldExit(t0, t0 + SttIdleExit.IDLE_EXIT_MS, recognizerResident = false, streamsOpen = true))
        assertFalse(SttIdleExit.shouldExit(0L, t0 + SttIdleExit.IDLE_EXIT_MS * 10, false, false)) // never served
        // The exit bound must stay beyond the recogniser's own idle release.
        assertTrue(SttIdleExit.IDLE_EXIT_MS > SenseVoiceMemory.IDLE_RELEASE_MS)
    }

    // -- Item 13: private-copy reclaim ------------------------------------------

    @Test
    fun reclaimNeedsSharedVerifiedInUseAndPrivatePresent() {
        val base = Files.createTempDirectory("reclaim-test").toFile()
        val shared = File(base, "shared").apply { mkdirs() }
        val priv = File(base, "private").apply { mkdirs() }
        assertTrue(PrivateModelReclaim.shouldReclaim(priv, shared, resolvedVerified = true, privatePresent = true))
        assertFalse(PrivateModelReclaim.shouldReclaim(priv, shared, resolvedVerified = false, privatePresent = true))
        assertFalse(PrivateModelReclaim.shouldReclaim(priv, shared, resolvedVerified = true, privatePresent = false))
        // The resolved dir IS the private dir: the only copy — never deleted.
        assertFalse(PrivateModelReclaim.shouldReclaim(priv, priv, resolvedVerified = true, privatePresent = true))
    }

    @Test
    fun reclaimDeletesOnlyThePrivateTree() {
        val base = Files.createTempDirectory("reclaim-del").toFile()
        val shared = File(base, "shared").apply { mkdirs() }
        val priv = File(base, "private").apply { mkdirs() }
        File(shared, "model.onnx").writeText("shared")
        File(priv, "model.onnx").writeText("private-copy")
        val freed = PrivateModelReclaim.deleteRecursively(priv)
        assertTrue(freed > 0)
        assertFalse(priv.exists())
        assertTrue(File(shared, "model.onnx").isFile)
    }

    // -- Item 12: the shared verification stamp ---------------------------------

    @Test
    fun stampInTheSharedDirIsHonouredFromThatDirAndOnlyForItsFingerprint() {
        // Both apps resolve the SAME shared dir when it is in use;
        // a stamp one app wrote there is read by whichever app
        // resolves the dir next — that is the whole mechanism, and
        // it only ever trusts the exact fingerprint.
        val dir = Files.createTempDirectory("shared-stamp").toFile()
        File(dir, "model.int8.onnx").writeText("model-bytes")
        File(dir, "tokens.txt").writeText("tokens")
        assertFalse(SenseVoiceModel.verifiedIn(dir))
        File(dir, SenseVoiceModel.VERIFIED_FILE).writeText(SenseVoiceModel.stampOf(dir))
        assertTrue(SenseVoiceModel.verifiedIn(dir))
        File(dir, "model.int8.onnx").writeText("model-bytes-changed!")
        assertFalse(SenseVoiceModel.verifiedIn(dir))
    }

    // -- Item 5: opaque decode policy -------------------------------------------

    @Test
    fun rgb565OnlyForJpeg() {
        assertTrue(OpaqueDecodePolicy.allowsRgb565("image/jpeg"))
        assertTrue(OpaqueDecodePolicy.allowsRgb565("IMAGE/JPEG"))
        assertFalse(OpaqueDecodePolicy.allowsRgb565("image/png"))
        assertFalse(OpaqueDecodePolicy.allowsRgb565("image/webp"))
        assertFalse(OpaqueDecodePolicy.allowsRgb565(null))
    }

    // -- Item 7: slide copy format ----------------------------------------------

    @Test
    fun slideCopyFormatIsWebPEverywhere() {
        assertEquals(android.graphics.Bitmap.CompressFormat.WEBP_LOSSY, SlideCopies.formatFor(30))
        assertEquals(android.graphics.Bitmap.CompressFormat.WEBP_LOSSY, SlideCopies.formatFor(35))
        @Suppress("DEPRECATION")
        assertEquals(android.graphics.Bitmap.CompressFormat.WEBP, SlideCopies.formatFor(29))
    }

    // -- Item 21: history retention tiers ----------------------------------------

    @Test
    fun historyRetentionFollowsMemoryClass() {
        assertEquals(50, History.retentionFor(512))
        assertEquals(50, History.retentionFor(256))
        assertEquals(40, History.retentionFor(128))
        assertEquals(30, History.retentionFor(64))
        assertEquals(20, History.retentionFor(32))
        assertEquals(20, History.retentionFor(0))
    }

    // -- Item 22: executor pool sizing -------------------------------------------

    @Test
    fun executorPoolStaysBetweenTwoAndFour() {
        assertEquals(2, AppExecutorPolicy.poolSize(4, 128)) // the Echo's shape
        assertEquals(2, AppExecutorPolicy.poolSize(8, 128))
        assertEquals(3, AppExecutorPolicy.poolSize(8, 256))
        assertEquals(4, AppExecutorPolicy.poolSize(8, 512))
        assertEquals(4, AppExecutorPolicy.poolSize(16, 1024))
        assertEquals(2, AppExecutorPolicy.poolSize(1, 0))
    }

    // -- Item 24: watcher freshness ------------------------------------------------

    @Test
    fun watcherFreshnessWindow() {
        assertTrue(WatcherFreshness.isFresh(1_000, 1_000 + 29_999, 30_000))
        assertFalse(WatcherFreshness.isFresh(1_000, 1_000 + 30_000, 30_000))
        assertFalse(WatcherFreshness.isFresh(0, 1_000, 30_000)) // never fetched
    }

    // -- Item 25: caption updates throttled to the display frame rate ------------

    @Test
    fun captionThrottlePublishesAtMostOncePerFrame() {
        assertTrue(CaptionThrottle.shouldPublish(0L, 1_000L)) // first partial of a turn
        assertFalse(CaptionThrottle.shouldPublish(1_000L, 1_000L + CaptionThrottle.FRAME_MS - 1))
        assertTrue(CaptionThrottle.shouldPublish(1_000L, 1_000L + CaptionThrottle.FRAME_MS))
        assertTrue(CaptionThrottle.shouldPublish(1_000L, 500L)) // clock stepped back: never wedge
    }

    // -- Item 3: the ring's single-pass copy-out ------------------------------------

    @Test
    fun chunkRingCopyOutMatchesSnapshotJoin() {
        val ring = ChunkRing(3, 4)
        ring.push(byteArrayOf(1, 2, 3, 4), 4)
        ring.push(byteArrayOf(5, 6), 2)
        ring.push(byteArrayOf(7, 8, 9, 10), 4)
        ring.push(byteArrayOf(11, 12, 13, 14), 4) // evicts the first
        val joined = ring.snapshot().fold(ByteArray(0)) { acc, p -> acc + p }
        assertArrayEquals(joined, ring.copyOut())
        assertArrayEquals(byteArrayOf(5, 6, 7, 8, 9, 10, 11, 12, 13, 14), ring.copyOut())
    }
}

package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/**
 * Round-6 lightweighting: the shared PCM energy computation, the
 * short-note streaming gate, the noise-following wake acceptance,
 * the watcher cadences, the speech pre-split and the shared HTTP
 * client's pool sharing.
 */
class Round6HelpersTest {

    // -- PcmEnergy -------------------------------------------------

    private fun le(vararg samples: Int): ByteArray {
        val out = ByteArray(samples.size * 2)
        samples.forEachIndexed { i, v ->
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun pcmEnergyMatchesHandComputedRms() {
        val bytes = le(100, -100, 300, 0)
        val expected = sqrt((100.0 * 100 + 100.0 * 100 + 300.0 * 300) / 4)
        assertEquals(expected, PcmEnergy.rmsLeBytes(bytes), 1e-9)
        assertEquals(expected, PcmEnergy.rmsSamples(shortArrayOf(100, -100, 300, 0)), 1e-9)
    }

    @Test
    fun pcmEnergyHandlesRangesAndEmpties() {
        assertEquals(0.0, PcmEnergy.rmsLeBytes(ByteArray(0)), 0.0)
        assertEquals(0.0, PcmEnergy.rmsLeBytes(ByteArray(1)), 0.0) // half a sample
        val bytes = le(1000, 10, 10)
        assertEquals(1000.0, PcmEnergy.rmsLeBytes(bytes, 0, 2), 1e-9)
        assertEquals(10.0, PcmEnergy.rmsLeBytes(bytes, 2, 4), 1e-9)
        assertEquals(0.0, PcmEnergy.rmsSamples(ShortArray(0)), 0.0)
    }

    // -- ShortNoteGate ----------------------------------------------

    private fun seg(size: Int, fill: Byte = 1) = ByteArray(size) { fill }

    @Test
    fun shortNoteNeverOpensAStream() {
        val gate = ShortNoteGate(thresholdBytes = 100)
        assertTrue(gate.offer(seg(40)) is ShortNoteGate.Offer.Buffered)
        assertTrue(gate.offer(seg(40)) is ShortNoteGate.Offer.Buffered)
        val fin = gate.finish(seg(10, 2))
        assertTrue(fin is ShortNoteGate.Finish.OneShot)
        val pcm = (fin as ShortNoteGate.Finish.OneShot).pcm
        assertEquals(90, pcm.size)
        assertEquals(2, pcm[89].toInt())
    }

    @Test
    fun longNoteTripsOnceAndStreams() {
        val gate = ShortNoteGate(thresholdBytes = 100)
        assertTrue(gate.offer(seg(60)) is ShortNoteGate.Offer.Buffered)
        val trip = gate.offer(seg(60))
        assertTrue(trip is ShortNoteGate.Offer.OpenStream)
        assertEquals(120, (trip as ShortNoteGate.Offer.OpenStream).buffered.sumOf { it.size })
        // Segments arriving while the stream opens are handed back by streamOpened.
        assertTrue(gate.offer(seg(30)) is ShortNoteGate.Offer.Buffered)
        val extra = gate.streamOpened()
        assertEquals(30, extra!!.sumOf { it.size })
        // After that, offers forward directly.
        val fwd = gate.offer(seg(25))
        assertTrue(fwd is ShortNoteGate.Offer.Forward)
        assertEquals(25, (fwd as ShortNoteGate.Offer.Forward).segment.size)
        assertTrue(gate.finish(seg(5)) is ShortNoteGate.Finish.Streamed)
    }

    @Test
    fun declinedStreamFallsBackToOneShotWithEverything() {
        val gate = ShortNoteGate(thresholdBytes = 100)
        gate.offer(seg(120))
        gate.streamDeclined()
        assertTrue(gate.offer(seg(50)) is ShortNoteGate.Offer.Buffered)
        val fin = gate.finish(seg(10))
        assertTrue(fin is ShortNoteGate.Finish.OneShot)
        assertEquals(180, (fin as ShortNoteGate.Finish.OneShot).pcm.size)
    }

    @Test
    fun finishedGateAbandonsALateStreamOpen() {
        val gate = ShortNoteGate(thresholdBytes = 100)
        gate.offer(seg(120))
        gate.finish(seg(0))
        assertTrue(gate.isClosed())
        // A stream that finished opening after the note ended is refused.
        assertEquals(null, gate.streamOpened())
    }

    @Test
    fun thresholdIsAboutFiveSecondsOfSpeech() {
        assertEquals(5 * 32_000, ShortNoteGate.THRESHOLD_BYTES)
    }

    // -- WakeAcceptance ----------------------------------------------

    @Test
    fun acceptanceIsUnchangedAtTheReferenceFloor() {
        assertEquals(0.85, WakeAcceptance.requiredConfidence(0.85, WakeAcceptance.REFERENCE_RMS), 1e-9)
    }

    @Test
    fun acceptanceTightensInNoiseAndLoosensInQuiet() {
        val noisy = WakeAcceptance.requiredConfidence(0.85, WakeAcceptance.FLOOR_MAX_RMS)
        assertEquals(0.85 + WakeAcceptance.MAX_BOOST, noisy, 1e-9)
        val quiet = WakeAcceptance.requiredConfidence(0.85, WakeAcceptance.FLOOR_MIN_RMS)
        assertEquals(0.85 - WakeAcceptance.MAX_RELIEF, quiet, 1e-9)
        // Monotonic in between.
        val mid = WakeAcceptance.requiredConfidence(0.85, 500.0)
        assertTrue(mid > 0.85 && mid < noisy)
    }

    @Test
    fun acceptanceIsClamped() {
        assertEquals(WakeAcceptance.MAX_CONFIDENCE, WakeAcceptance.requiredConfidence(0.98, 2000.0), 1e-9)
        assertEquals(WakeAcceptance.MIN_CONFIDENCE, WakeAcceptance.requiredConfidence(0.40, 5.0), 1e-9)
        // Out-of-range floors are clamped to the floor's own range first.
        assertEquals(
            WakeAcceptance.requiredConfidence(0.85, 2000.0),
            WakeAcceptance.requiredConfidence(0.85, 99999.0), 1e-9,
        )
    }

    // -- WatcherCadence -----------------------------------------------

    @Test
    fun quietHoursCapEveryWatcherAtTheRecheck() {
        assertEquals(WatcherCadence.QUIET_POLL_MS, WatcherCadence.delayFor(quiet = true, WatcherCadence.SERVER_MS))
        assertEquals(WatcherCadence.SERVER_MS, WatcherCadence.delayFor(quiet = false, WatcherCadence.SERVER_MS))
        // A cadence already shorter than the recheck is untouched.
        assertEquals(30_000L, WatcherCadence.delayFor(quiet = true, 30_000L))
    }

    @Test
    fun cadencesAreTheRound6Values() {
        assertEquals(5 * 60_000L, WatcherCadence.SERVER_MS)
        assertEquals(4 * 60_000L, WatcherCadence.DESKTOP_MS)
        assertEquals(4 * 60_000L, WatcherCadence.LAPTOP_MS)
        assertEquals(3 * 60_000L, WatcherCadence.FRAME_MS)
        assertEquals(60_000L, WatcherCadence.TV_PLAYING_MS)
        assertEquals(180_000L, WatcherCadence.TV_IDLE_MS)
        assertEquals(60_000L, WatcherCadence.PRESENCE_MS)
    }

    // -- SpeechPieces ---------------------------------------------------

    @Test
    fun speechPiecesSplitAndKeepOrder() {
        val pieces = SpeechPieces.build("こんにちは。次です！")
        assertEquals(listOf(false to "こんにちは。", false to "次です！"), pieces)
        assertFalse(SpeechPieces.build("Hello world.").isEmpty())
        // The pieces re-join to the input: nothing is dropped or reordered.
        assertEquals("こんにちは。次です！", pieces.joinToString("") { it.second })
    }

    // -- SharedHttp -------------------------------------------------------

    @Test
    fun derivedClientsShareThePoolAndDispatcher() {
        val a = SharedHttp.client(connectSeconds = 5)
        val b = SharedHttp.client(readSeconds = 30)
        assertSame(SharedHttp.base.connectionPool, a.connectionPool)
        assertSame(a.connectionPool, b.connectionPool)
        assertSame(a.dispatcher, b.dispatcher)
        assertEquals(5_000, a.connectTimeoutMillis)
        assertEquals(30_000, b.readTimeoutMillis)
    }
}

package com.rusty.museecho.gadget

import com.rusty.museecho.integrations.Exchange
import com.rusty.museecho.integrations.History
import com.rusty.museecho.integrations.HistoryDisplay
import java.io.File
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-11 lightweighting: the pure policies behind the native items. */
class Round11HelpersTest {

    // Item 4: NOT implemented — AudioRecord has no performance-mode
    // API in the SDK (only AudioTrack does; see the MicInput audit
    // note). There is deliberately no policy function to test.

    // Item 6: store/copy parallelism is capped at 2.
    @Test
    fun storeParallelismIsTwo() {
        assertEquals(2, AppExecutorPolicy.STORE_PARALLELISM)
    }

    // Item 10: the update-check host being warmed is GitHub's API host.
    @Test
    fun updateHostIsGithubApi() {
        assertEquals("api.github.com", HostWarmer.UPDATE_HOST)
    }

    // Item 16: the display-copy WebP quality notch (was 82).
    @Test
    fun slideCopyQualityIsTheLoweredNotch() {
        assertEquals(76, SlideCopies.QUALITY)
    }

    // Item 18: a watcher's first check waits at least the bounded floor.
    @Test
    fun firstCheckDelayIsFloored() {
        assertEquals(WatcherCadence.FIRST_CHECK_MIN_MS, WatcherCadence.firstDelayMs(0L))
        assertEquals(WatcherCadence.FIRST_CHECK_MIN_MS, WatcherCadence.firstDelayMs(3_000L))
        assertEquals(45_000L, WatcherCadence.firstDelayMs(45_000L))
        assertTrue(WatcherCadence.FIRST_CHECK_MIN_MS in 1_000L..60_000L)
    }

    // Item 8: display strings are computed at add time and stored.
    @Test
    fun historyAddStampsDisplayStrings() {
        val dir = java.nio.file.Files.createTempDirectory("round11-history").toFile()
        try {
            val history = History(File(dir, "history.json"))
            // 2026-12-04 09:05 JST is 2026-12-04 00:05 UTC; the exact
            // wall time depends on the test machine's zone, so assert
            // against the same formatter the panel used before.
            val at = 1_796_000_000_000L
            history.add(Exchange(at, "天気は？", "晴れです", "Muse"))
            val stored = history.value.value.single()
            assertEquals(HistoryDisplay.dayLabel(at), stored.dayLabel)
            assertEquals(HistoryDisplay.timeLabel(at), stored.timeLabel)
            assertEquals("天気は？", stored.preview)
            assertTrue(stored.dayLabel.isNotEmpty())
            assertTrue(stored.timeLabel.isNotEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    // Item 8: preview falls back to the reply's first line and is capped.
    @Test
    fun previewFallsBackAndCaps() {
        assertEquals("一行目", HistoryDisplay.preview("", "一行目\n二行目"))
        assertEquals(HistoryDisplay.PREVIEW_MAX, HistoryDisplay.preview("あ".repeat(200), "").length)
    }

    // Item 8: entries written before the display fields existed still load.
    @Test
    fun oldHistoryJsonLoadsWithoutDisplayFields() {
        val old = """[{"at":1700000000000,"heard":"q","reply":"a","source":null}]"""
        val decoded = Json.decodeFromString(ListSerializer(Exchange.serializer()), old)
        val e = decoded.single()
        assertEquals("", e.dayLabel)
        assertEquals("", e.timeLabel)
        assertEquals("", e.preview)
        // …and withDisplay can fill them in identically to the panel's old formatting.
        val filled = HistoryDisplay.withDisplay(e)
        assertEquals(HistoryDisplay.dayLabel(e.at), filled.dayLabel)
        assertEquals(HistoryDisplay.timeLabel(e.at), filled.timeLabel)
    }
}

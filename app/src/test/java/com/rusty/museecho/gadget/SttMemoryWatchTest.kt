package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/** The :stt process's memory self-watch (round 4). */
class SttMemoryWatchTest {
    private val mb = 1024L * 1024

    @Test
    fun aNormalFootprintIsLeftAlone() {
        // Model resident (~240 MB) plus heap: comfortably under.
        assertEquals(SttMemoryWatch.Action.NONE, SttMemoryWatch.decide(400 * mb, releasedForMemory = false))
        assertEquals(SttMemoryWatch.Action.NONE, SttMemoryWatch.decide(400 * mb, releasedForMemory = true))
    }

    @Test
    fun overTheHighWatermarkReleasesFirst() {
        assertEquals(SttMemoryWatch.Action.RELEASE, SttMemoryWatch.decide(750 * mb, releasedForMemory = false))
        // Even over the critical mark, the first response is the
        // release — the restart is only for a process that stayed
        // huge without the model.
        assertEquals(SttMemoryWatch.Action.RELEASE, SttMemoryWatch.decide(900 * mb, releasedForMemory = false))
    }

    @Test
    fun stillCriticalAfterAReleaseRestarts() {
        assertEquals(SttMemoryWatch.Action.RESTART, SttMemoryWatch.decide(900 * mb, releasedForMemory = true))
        // Between the marks after a release: release again (a no-op
        // when nothing is resident), never restart.
        assertEquals(SttMemoryWatch.Action.RELEASE, SttMemoryWatch.decide(750 * mb, releasedForMemory = true))
    }
}

package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The reconnect ceiling: a connection that had been stable a long
 * while retries less eagerly than a fresh or flaky one.
 */
class GadgetRunnerBackoffTest {

    @Test
    fun freshOrFlakyConnectionsKeepTheEagerCeiling() {
        assertEquals(GadgetRunner.BACKOFF_MAX_MS, GadgetRunner.backoffMaxMs(0L))
        assertEquals(GadgetRunner.BACKOFF_MAX_MS, GadgetRunner.backoffMaxMs(30_000L))
        assertEquals(GadgetRunner.BACKOFF_MAX_MS, GadgetRunner.backoffMaxMs(GadgetRunner.STABLE_SESSION_MS - 1))
    }

    @Test
    fun stableConnectionsGetTheLongerCeiling() {
        assertEquals(GadgetRunner.BACKOFF_MAX_STABLE_MS, GadgetRunner.backoffMaxMs(GadgetRunner.STABLE_SESSION_MS))
        assertEquals(GadgetRunner.BACKOFF_MAX_STABLE_MS, GadgetRunner.backoffMaxMs(3600_000L))
        assertEquals(GadgetRunner.BACKOFF_MAX_MS * 2, GadgetRunner.BACKOFF_MAX_STABLE_MS)
    }
}

package com.rusty.museecho.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The update check's connectivity gate (round-9 lightweighting, see [UpdateGatePolicy]). */
class UpdateGatePolicyTest {
    @Test
    fun validatedNetworkAttempts() {
        assertTrue(UpdateGatePolicy.shouldAttempt(validated = true))
    }

    @Test
    fun unvalidatedNetworkWaits() {
        assertFalse(UpdateGatePolicy.shouldAttempt(validated = false))
    }
}

package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/** Battery-saver cadence policy (round 4). */
class PowerSavePolicyTest {

    @Test
    fun housekeepingStretchesOnlyUnderTheSaver() {
        assertEquals(180_000L, PowerSavePolicy.housekeepingDelayMs(180_000L, powerSave = false))
        assertEquals(540_000L, PowerSavePolicy.housekeepingDelayMs(180_000L, powerSave = true))
    }
}

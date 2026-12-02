package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-5: the :stt process is only ever started with a usable model. */
class SttBindPolicyTest {
    @Test
    fun bindsWithAModel() {
        assertTrue(SttBindPolicy.mayBind(modelUsable = true))
    }

    @Test
    fun neverBindsWithoutAModel() {
        assertFalse(SttBindPolicy.mayBind(modelUsable = false))
    }
}

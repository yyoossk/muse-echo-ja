package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceKindTest {

    @Test
    fun amazonManufacturerIsEcho() {
        assertTrue(DeviceKind.isEcho("Amazon", "checkers", "AEOHM"))
        assertTrue(DeviceKind.isEcho("amazon", "something", "something"))
        assertTrue(DeviceKind.isEcho(" AMAZON ", "something", "something"))
    }

    @Test
    fun checkersBoardIsEchoEvenWithoutAmazonManufacturer() {
        // LineageOS on the Echo Show 5 (1st gen): the board name is
        // the signal that survives whatever the ROM reports.
        assertTrue(DeviceKind.isEcho(null, null, "checkers"))
        assertTrue(DeviceKind.isEcho(null, "CHECKERS", null))
        assertTrue(DeviceKind.isEcho("unknown", "checkers", "Echo Show 5"))
    }

    @Test
    fun samsungPhoneIsNotEcho() {
        assertFalse(DeviceKind.isEcho("samsung", "pa3q", "SM-S938B"))
        assertFalse(DeviceKind.isEcho("Samsung", "e3q", "Galaxy S25 Ultra"))
    }

    @Test
    fun emptyOrUnknownFieldsAreNotEcho() {
        assertFalse(DeviceKind.isEcho(null, null, null))
        assertFalse(DeviceKind.isEcho("", "", ""))
        assertFalse(DeviceKind.isEcho("unknown", "unknown", "unknown"))
    }
}

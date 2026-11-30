package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrightnessModeTest {

    @Test
    fun fromKeyParsesTheThreeModes() {
        assertEquals(BrightnessMode.SYSTEM, BrightnessMode.fromKey("system"))
        assertEquals(BrightnessMode.MANUAL, BrightnessMode.fromKey("manual"))
        assertEquals(BrightnessMode.APP_AUTO, BrightnessMode.fromKey("app_auto"))
    }

    @Test
    fun fromKeyDefaultsToSystem() {
        assertEquals(BrightnessMode.SYSTEM, BrightnessMode.fromKey(null))
        assertEquals(BrightnessMode.SYSTEM, BrightnessMode.fromKey(""))
        assertEquals(BrightnessMode.SYSTEM, BrightnessMode.fromKey("bogus"))
    }

    @Test
    fun legacyAutoTrueMeantTheAppCurve() {
        assertEquals(BrightnessMode.APP_AUTO, BrightnessMode.fromLegacyAuto(true))
        assertEquals(BrightnessMode.SYSTEM, BrightnessMode.fromLegacyAuto(false))
    }

    @Test
    fun systemModeNeverOverridesTheWindow() {
        // Even with a night override pending and both levels known, system
        // mode follows the system (null = BRIGHTNESS_OVERRIDE_NONE).
        assertNull(BrightnessControl.target(BrightnessMode.SYSTEM, override = 0.02f, autoLevel = 0.3f, manualLevel = 0.6f))
        assertNull(BrightnessControl.target(BrightnessMode.SYSTEM, override = null, autoLevel = 0.3f, manualLevel = 0.6f))
        assertNull(BrightnessControl.target(BrightnessMode.SYSTEM, override = null, autoLevel = -1f, manualLevel = -1f))
    }

    @Test
    fun manualModeUsesThePickedLevel() {
        assertEquals(0.6f, BrightnessControl.target(BrightnessMode.MANUAL, override = null, autoLevel = 0.3f, manualLevel = 0.6f))
    }

    @Test
    fun manualModeWithoutALevelFollowsTheSystem() {
        assertNull(BrightnessControl.target(BrightnessMode.MANUAL, override = null, autoLevel = 0.3f, manualLevel = -1f))
    }

    @Test
    fun nightOverridesStillWinOutsideSystemMode() {
        assertEquals(0.05f, BrightnessControl.target(BrightnessMode.MANUAL, override = 0.05f, autoLevel = -1f, manualLevel = 0.6f))
        assertEquals(0.02f, BrightnessControl.target(BrightnessMode.APP_AUTO, override = 0.02f, autoLevel = 0.3f, manualLevel = -1f))
    }

    @Test
    fun appAutoModeUsesTheSensorLevel() {
        assertEquals(0.3f, BrightnessControl.target(BrightnessMode.APP_AUTO, override = null, autoLevel = 0.3f, manualLevel = 0.6f))
    }

    @Test
    fun appAutoModeWithoutAReadingFollowsTheSystem() {
        assertNull(BrightnessControl.target(BrightnessMode.APP_AUTO, override = null, autoLevel = -1f, manualLevel = 0.6f))
    }

    @Test
    fun quietDimRestoreNeedsASavedValue() {
        assertNull(QuietDimRestore.restoreTarget(savedValue = -1, savedMode = QuietDimRestore.MODE_AUTOMATIC))
    }

    @Test
    fun quietDimRestoreBringsBackValueAndMode() {
        assertEquals(128 to QuietDimRestore.MODE_AUTOMATIC, QuietDimRestore.restoreTarget(128, QuietDimRestore.MODE_AUTOMATIC))
        assertEquals(200 to QuietDimRestore.MODE_MANUAL, QuietDimRestore.restoreTarget(200, QuietDimRestore.MODE_MANUAL))
    }

    @Test
    fun quietDimRestoreTreatsUnknownModesAsManual() {
        assertEquals(90 to QuietDimRestore.MODE_MANUAL, QuietDimRestore.restoreTarget(90, 7))
    }
}

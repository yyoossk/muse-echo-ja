package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineUndoTest {
    @Test
    fun volumeStepUndoesToTheExactPreviousLevel() {
        // The step was clamped at 100: undo restores 95, not 80.
        val inv = OfflineUndo.inverse(OfflineAssistant.DeviceCommand.volume(20), volumeNow = 95, brightnessNow = null, pageNow = 0)
        assertEquals(OfflineAssistant.DeviceCommand.volumeSet(95), inv)
        // An absolute set also restores what was there before it.
        val inv2 = OfflineUndo.inverse(OfflineAssistant.DeviceCommand.volumeSet(30), volumeNow = 60, brightnessNow = null, pageNow = 0)
        assertEquals(OfflineAssistant.DeviceCommand.volumeSet(60), inv2)
    }

    @Test
    fun muteUndoesToThePreviousVolume() {
        val inv = OfflineUndo.inverse(OfflineAssistant.DeviceCommand.mute(), volumeNow = 45, brightnessNow = null, pageNow = 0)
        assertEquals(OfflineAssistant.DeviceCommand.volumeSet(45), inv)
    }

    @Test
    fun brightnessUndoesToThePreviousLevel() {
        val inv = OfflineUndo.inverse(OfflineAssistant.DeviceCommand.brightness(20), volumeNow = 0, brightnessNow = 70, pageNow = 0)
        assertEquals(OfflineAssistant.DeviceCommand.brightnessSet(70), inv)
        // Brightness unknown (can't be changed): fall back to the opposite step.
        val inv2 = OfflineUndo.inverse(OfflineAssistant.DeviceCommand.brightness(20), volumeNow = 0, brightnessNow = null, pageNow = 0)
        assertEquals(OfflineAssistant.DeviceCommand.brightness(-20), inv2)
    }

    @Test
    fun pageUndoesToThePageThatWasShowing() {
        val inv = OfflineUndo.inverse(OfflineAssistant.DeviceCommand.page(3, "天気予報"), volumeNow = 0, brightnessNow = null, pageNow = 0)
        assertEquals(OfflineAssistant.DeviceCommand.page(0, "ホーム"), inv)
        // Already there: nothing to undo.
        assertNull(OfflineUndo.inverse(OfflineAssistant.DeviceCommand.page(0, "ホーム"), volumeNow = 0, brightnessNow = null, pageNow = 0))
    }

    @Test
    fun screenTogglesBack() {
        assertEquals(
            OfflineAssistant.DeviceCommand.screen(false),
            OfflineUndo.inverse(OfflineAssistant.DeviceCommand.screen(true), volumeNow = 0, brightnessNow = null, pageNow = 0),
        )
        assertEquals(
            OfflineAssistant.DeviceCommand.screen(true),
            OfflineUndo.inverse(OfflineAssistant.DeviceCommand.screen(false), volumeNow = 0, brightnessNow = null, pageNow = 0),
        )
    }

    @Test
    fun undoPhrases() {
        assertTrue(OfflineUndo.isUndoPhrase("今のなし"))
        assertTrue(OfflineUndo.isUndoPhrase("いまのなし"))
        assertTrue(OfflineUndo.isUndoPhrase("元に戻して"))
        assertTrue(!OfflineUndo.isUndoPhrase("タイマーを取り消して"))
    }
}

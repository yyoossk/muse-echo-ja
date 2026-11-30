package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomCommandsTest {

    @Test
    fun encodeDecodeRoundTrip() {
        val entries = listOf(
            CustomCommands.Entry("でんきつけて", "brightness_up"),
            CustomCommands.Entry("おやすみ画面", "page_home"),
        )
        assertEquals(entries, CustomCommands.decode(CustomCommands.encode(entries)))
    }

    @Test
    fun decodeDropsUnknownActionsAndBlanks() {
        val text = CustomCommands.encode(listOf(
            CustomCommands.Entry("なにか", "explode"),
            CustomCommands.Entry("", "mute"),
            CustomCommands.Entry("しずかに", "mute"),
        ))
        assertEquals(listOf(CustomCommands.Entry("しずかに", "mute")), CustomCommands.decode(text))
        assertEquals(emptyList<CustomCommands.Entry>(), CustomCommands.decode("not json"))
        assertEquals(emptyList<CustomCommands.Entry>(), CustomCommands.decode(null))
    }

    @Test
    fun parseLinesAcceptsLabelsIdsAndFullWidthSeparators() {
        val entries = CustomCommands.parseLines(
            """
            でんきつけて=画面を明るくする
            しずかにして＝ミュート
            テレビの画面→page_forecast
            壊れた行
            なにか=存在しない操作
            =音量を上げる
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                CustomCommands.Entry("でんきつけて", "brightness_up"),
                CustomCommands.Entry("しずかにして", "mute"),
                CustomCommands.Entry("テレビの画面", "page_forecast"),
            ),
            entries,
        )
        assertEquals(
            "でんきつけて=画面を明るくする\nしずかにして=ミュート\nテレビの画面=天気予報を開く",
            CustomCommands.formatLines(entries),
        )
    }

    @Test
    fun matchFindsThePhraseAndPrefersTheLongest() {
        val entries = listOf(
            CustomCommands.Entry("でんき", "brightness_up"),
            CustomCommands.Entry("でんきつけて", "brightness_down"),
        )
        // Vosk transcripts arrive space-separated; matching runs on the compacted text.
        val heard = OfflineAssistant.normaliseJa("でんき つけて")
        assertEquals("brightness_down", CustomCommands.match(heard, entries)?.action)
        assertNull(CustomCommands.match(OfflineAssistant.normaliseJa("まどをあけて"), entries))
        assertNull(CustomCommands.match(heard, emptyList()))
    }

    @Test
    fun actionsMapToTheBuiltInDeviceCommands() {
        assertEquals(OfflineAssistant.DeviceCommand.page(3, "天気予報"), CustomCommands.toDeviceCommand("page_forecast"))
        assertEquals(OfflineAssistant.DeviceCommand.volume(-20), CustomCommands.toDeviceCommand("volume_down"))
        assertEquals(OfflineAssistant.DeviceCommand.mute(), CustomCommands.toDeviceCommand("mute"))
        assertEquals(OfflineAssistant.DeviceCommand.brightness(20), CustomCommands.toDeviceCommand("brightness_up"))
        assertNull(CustomCommands.toDeviceCommand("explode"))
    }
}

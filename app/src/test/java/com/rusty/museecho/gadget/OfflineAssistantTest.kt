package com.rusty.museecho.gadget

import com.rusty.museecho.integrations.Timers
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAssistantTest {
    private val zone = ZoneId.systemDefault()
    private val now = LocalDateTime.of(2026, 10, 9, 14, 5).atZone(zone).toInstant().toEpochMilli()
    private val timers = Timers(Files.createTempFile("t", ".json").toFile()) { now }
    private val bot = OfflineAssistant(timers, { null }, { "Pixel" }) { now }

    @Test
    fun parsesSpokenDurations() {
        assertEquals(5 * 60_000L, OfflineAssistant.duration("set a timer for five minutes"))
        assertEquals(25 * 60_000L, OfflineAssistant.duration("timer for twenty five minutes"))
        assertEquals(90_000L, OfflineAssistant.duration("one minute thirty seconds"))
        assertEquals(30 * 60_000L, OfflineAssistant.duration("set a timer for half an hour"))
        assertEquals(150_000L, OfflineAssistant.duration("two and a half minutes"))
        assertEquals(60_000L, OfflineAssistant.duration("a minute"))
        assertEquals(10 * 60_000L, OfflineAssistant.duration("set a 10 minute timer"))
    }

    @Test
    fun parsesSpokenClockTimes() {
        assertEquals("7:30 am", OfflineAssistant.clockTime("set an alarm for seven thirty a m"))
        assertEquals("6:00 pm", OfflineAssistant.clockTime("alarm at six p m"))
        assertEquals("7:05", OfflineAssistant.clockTime("wake me up at seven oh five"))
        assertEquals("9:00 pm", OfflineAssistant.clockTime("alarm for nine o clock tonight"))
        assertEquals("12:00 pm", OfflineAssistant.clockTime("alarm at noon"))
        assertEquals("6:45 am", OfflineAssistant.clockTime("set an alarm for 6:45 am"))
    }

    @Test
    fun parsesJapaneseDurations() {
        assertEquals(5 * 60_000L, OfflineAssistant.durationJa("タイマー5分"))
        assertEquals(5 * 60_000L, OfflineAssistant.durationJa("タイマーを五分にセットして"))
        assertEquals(90_000L, OfflineAssistant.durationJa("1分30秒のタイマー"))
        assertEquals(30 * 60_000L, OfflineAssistant.durationJa("三十分タイマー"))
        assertEquals(25 * 60_000L, OfflineAssistant.durationJa("二十五分"))
        assertEquals(90 * 60_000L, OfflineAssistant.durationJa("1時間半"))
        assertEquals(2 * 3600_000L + 15 * 60_000L, OfflineAssistant.durationJa("2時間15分"))
        assertEquals(null, OfflineAssistant.durationJa("タイマー"))
    }

    @Test
    fun parsesJapaneseClockTimes() {
        assertEquals("7:30", OfflineAssistant.clockJa("7時30分にアラーム"))
        assertEquals("7:30", OfflineAssistant.clockJa("七時半に起こして"))
        assertEquals("18:00", OfflineAssistant.clockJa("午後6時にアラーム"))
        assertEquals("6:45", OfflineAssistant.clockJa("午前6時45分"))
        assertEquals("15:05", OfflineAssistant.clockJa("午後三時五分"))
        assertEquals(null, OfflineAssistant.clockJa("アラームは何時"))
    }

    @Test
    fun parsesJapaneseDeviceCommands() {
        // Pages (HomePage ids: 0 clock, 1 agenda, 3 forecast, 8 blob, 9 neighbourhood).
        assertEquals(OfflineAssistant.DeviceCommand.page(3, "天気予報"),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("天気予報を開いて")))
        assertEquals(OfflineAssistant.DeviceCommand.page(1, "カレンダー"),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("カレンダーを見せて")))
        assertEquals(OfflineAssistant.DeviceCommand.page(9, "ご近所"),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("ご近所を開いて")))
        assertEquals(OfflineAssistant.DeviceCommand.page(8, "ブロブ"),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("ブロブを表示して")))
        assertEquals(OfflineAssistant.DeviceCommand.page(0, "ホーム"),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("ホームに戻って")))
        // No open verb: a question, not a navigation.
        assertEquals(null, OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("明日の天気予報は")))
        // Volume.
        assertEquals(OfflineAssistant.DeviceCommand.volume(20),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("音量を上げて")))
        assertEquals(OfflineAssistant.DeviceCommand.volume(-20),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("音量を小さくして")))
        assertEquals(OfflineAssistant.DeviceCommand.mute(),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("音量をミュートにして")))
        assertEquals(OfflineAssistant.DeviceCommand.mute(),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("ミュートにして")))
        // Brightness.
        assertEquals(OfflineAssistant.DeviceCommand.brightness(20),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("画面を明るくして")))
        assertEquals(OfflineAssistant.DeviceCommand.brightness(-20),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("暗くして")))
        // Not device commands at all.
        assertEquals(null, OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("タイマーを5分にセットして")))
        assertEquals(null, OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("今何時")))
        assertEquals(null, OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("天気は")))
    }

    /** Records the device calls and answers with canned levels. */
    private class FakeDevice : OfflineAssistant.Device {
        val pages = mutableListOf<Int>()
        var volume = 50
        var brightness: Int? = 60
        var page = 0
        var screenOff = false

        override fun goToPage(pageId: Int): Boolean {
            pages += pageId
            page = pageId
            return true
        }

        override fun adjustVolume(deltaPercent: Int): Int {
            volume = (volume + deltaPercent).coerceIn(0, 100)
            return volume
        }

        override fun setVolumePercent(percent: Int): Int {
            volume = percent
            return volume
        }

        override fun volumePercent(): Int = volume

        override fun adjustBrightness(deltaPercent: Int): Int? {
            val b = brightness ?: return null
            brightness = (b + deltaPercent).coerceIn(0, 100)
            return brightness
        }

        override fun setBrightnessPercent(percent: Int): Int? {
            brightness = percent.coerceIn(0, 100)
            return brightness
        }

        override fun brightnessPercent(): Int? = brightness

        override fun currentPageId(): Int = page

        override fun setScreenOff(off: Boolean): Boolean {
            screenOff = off
            return true
        }
    }

    @Test
    fun parsesScreenCommands() {
        assertEquals(OfflineAssistant.DeviceCommand.screen(true),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("画面を消して")))
        assertEquals(OfflineAssistant.DeviceCommand.screen(false),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("画面をつけて")))
        // Brightness wording about the screen is not the screen switch.
        assertEquals(OfflineAssistant.DeviceCommand.brightness(20),
            OfflineAssistant.deviceCommandJa(OfflineAssistant.normaliseJa("画面を明るくして")))
    }

    @Test
    fun turnsTheScreenOffAndOnByVoice() {
        val device = FakeDevice()
        val botS = OfflineAssistant(timers, { null }, { "Pixel" }, device = device) { now }
        assertTrue(botS.answer("画面を消して").startsWith("画面を消しました"))
        assertTrue(device.screenOff)
        assertEquals("画面をつけました。", botS.answer("画面をつけて"))
        assertTrue(!device.screenOff)
    }

    @Test
    fun undoesTheLastDeviceCommand() {
        val device = FakeDevice()
        val botU = OfflineAssistant(timers, { null }, { "Pixel" }, device = device) { now }
        assertEquals("戻すものがありません。", botU.answer("今のなし"))
        botU.answer("音量を上げて")
        assertEquals(70, device.volume)
        // Undo restores the exact level from before, and is spent by using it.
        assertEquals("音量を50%にしました。", botU.answer("今のなし"))
        assertEquals(50, device.volume)
        assertEquals("戻すものがありません。", botU.answer("今のなし"))
        // Mute undoes to the volume that was there before it.
        botU.answer("ミュートにして")
        assertEquals(0, device.volume)
        botU.answer("今のなし")
        assertEquals(50, device.volume)
        // A page change undoes to the page that was showing.
        botU.answer("天気予報を開いて")
        assertEquals("ホームを開きました。", botU.answer("今のなし"))
        assertEquals(0, device.page)
    }

    @Test
    fun answersJapaneseDeviceCommands() {
        val device = FakeDevice()
        val bot2 = OfflineAssistant(timers, { null }, { "Pixel" }, device = device) { now }
        assertEquals("天気予報を開きました。", bot2.answer("天気予報を開いて"))
        assertEquals(listOf(3), device.pages)
        assertEquals("音量を70%にしました。", bot2.answer("音量を上げて"))
        assertEquals("音量を50%にしました。", bot2.answer("音量を下げて"))
        assertEquals("音量をミュートにしました。", bot2.answer("ミュートにして"))
        assertEquals(0, device.volume)
        assertEquals("画面の明るさを80%にしました。", bot2.answer("明るくして"))
        // A plain weather question still answers the weather, not the page.
        assertTrue(bot2.answer("天気は").contains("天気の情報がありません"))
        assertEquals(listOf(3), device.pages)
    }

    @Test
    fun answersCustomRegisteredPhrases() {
        val device = FakeDevice()
        val customs = listOf(
            CustomCommands.Entry("でんきつけて", "brightness_up"),
            CustomCommands.Entry("しずかにして", "mute"),
            CustomCommands.Entry("予報みせて", "page_forecast"),
        )
        val bot3 = OfflineAssistant(timers, { null }, { "Pixel" }, device = device, customCommands = { customs }) { now }
        assertEquals("画面の明るさを80%にしました。", bot3.answer("でんき つけて"))
        assertEquals("音量をミュートにしました。", bot3.answer("しずかにして"))
        assertEquals(0, device.volume)
        assertEquals("天気予報を開きました。", bot3.answer("予報みせて"))
        assertEquals(listOf(3), device.pages)
        // Unregistered phrases fall through to the usual answers.
        assertEquals("14:05です。", bot3.answer("今何時"))
    }

    @Test
    fun answersTheBasicsInJapanese() {
        assertEquals("5分のタイマーをセットしました。", bot.answer("タイマーを5分にセットして"))
        assertEquals(1, timers.items.value.size)
        val left = bot.answer("タイマーはあとどのくらい")
        assertTrue(left, left.startsWith("5分タイマー: あと 5分"))
        assertEquals("1件のタイマーをキャンセルしました。", bot.answer("タイマーを止めて"))
        assertEquals("14:05です。", bot.answer("今何時"))
        assertTrue(bot.answer("今日は何日").contains("10月9日"))
        assertTrue(bot.answer("7時にアラームをセットして").startsWith("7:00 にアラームをセットしました"))
        assertTrue(bot.answer("天気は").contains("天気の情報がありません"))
        assertTrue(bot.answer("冗談を言って").startsWith("今は Pixel に届きません"))
    }

    @Test
    fun answersWeatherAndDateOfflineInJapanese() {
        // The app's own last-fetched weather (WeatherNow), answered without Muse.
        val w = com.rusty.museecho.integrations.WeatherNow(
            tempF = 68, highF = 77, lowF = 59, summary = "Sunny", atMs = now,
        )
        val botW = OfflineAssistant(timers, { w }, { "Pixel" }) { now }
        val weather = botW.answer("天気を教えて")
        assertTrue(weather, weather.contains("20 度"))
        assertTrue(weather, weather.contains("最高 25 度"))
        assertTrue(weather, weather.contains("最低 15 度"))
        // 2026-10-09 is a Friday: the date answer carries the weekday too.
        val date = botW.answer("今日は何日")
        assertTrue(date, date.contains("10月9日"))
        assertTrue(date, date.contains("金"))
    }

    @Test
    fun answersTomorrowsWeatherOfflineInJapanese() {
        // WeatherNow carries tomorrow's forecast from the same fetch:
        // 71F/50F is 22C/10C, "Rain" reads as 雨.
        val w = com.rusty.museecho.integrations.WeatherNow(
            tempF = 68, highF = 77, lowF = 59, summary = "Sunny", atMs = now,
            tomorrowSummary = "Rain", tomorrowHighF = 71, tomorrowLowF = 50,
        )
        val botT = OfflineAssistant(timers, { w }, { "Pixel" }) { now }
        val tomorrow = botT.answer("明日の天気は")
        assertTrue(tomorrow, tomorrow.contains("明日の天気は雨です"))
        assertTrue(tomorrow, tomorrow.contains("最高 22 度"))
        assertTrue(tomorrow, tomorrow.contains("最低 10 度"))
        // Asking about tomorrow must not fall back to today's answer.
        assertTrue(botT.answer("明日の天気は").startsWith("明日"))
        assertTrue(botT.answer("天気を教えて").startsWith("今は"))
        // The English path answers tomorrow too.
        assertTrue(botT.answer("what's the weather tomorrow").contains("明日"))
    }

    @Test
    fun tomorrowWithoutAForecastSaysSo() {
        val w = com.rusty.museecho.integrations.WeatherNow(
            tempF = 68, highF = 77, lowF = 59, summary = "Sunny", atMs = now,
        )
        val botT = OfflineAssistant(timers, { w }, { "Pixel" }) { now }
        assertEquals("明日の天気の情報はまだありません。", botT.answer("明日の天気は"))
        assertEquals("今は天気の情報がありません。", bot.answer("明日の天気は"))
    }

    @Test
    fun answersTheBasics() {
        assertEquals("5分のタイマーをセットしました。", bot.answer("Set a timer for five minutes"))
        assertEquals(1, timers.items.value.size)
        val left = bot.answer("how much time is left on my timer")
        assertTrue(left, left.startsWith("5分タイマー: あと 5分"))
        assertEquals("1件のタイマーをキャンセルしました。", bot.answer("cancel the timer"))
        assertEquals("14:05です。", bot.answer("what time is it"))
        assertTrue(bot.answer("set an alarm for seven a m").startsWith("7:00 にアラームをセットしました"))
        assertTrue(bot.answer("what's the weather").contains("天気の情報がありません"))
        assertTrue(bot.answer("tell me a joke").startsWith("今は Pixel に届きません"))
    }
}

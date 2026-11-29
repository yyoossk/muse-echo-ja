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

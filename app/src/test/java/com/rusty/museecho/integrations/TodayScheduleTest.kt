package com.rusty.museecho.integrations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TodayScheduleTest {
    @Test
    fun emptyDaySaysSo() {
        assertEquals("今日の予定はありません。", TodaySchedule.compose(emptyList(), emptyList()))
    }

    @Test
    fun composesItemsWithTimeAndLocation() {
        val text = TodaySchedule.compose(
            listOf(
                AgendaItem("9:30", "歯医者", "駅前クリニック"),
                AgendaItem("", "買い物", ""),
            ),
            emptyList(),
        )
        assertEquals("今日の予定は2件です。9:30、歯医者（駅前クリニック）。買い物。", text)
    }

    @Test
    fun remindersAreAppended() {
        val text = TodaySchedule.compose(
            emptyList(),
            listOf(Reminder("薬を飲む", "21:00")),
        )
        assertTrue(text.startsWith("リマインダーは1件です。"))
        assertTrue(text.contains("21:00、薬を飲む。"))
    }
}

package com.rusty.museecho.integrations

/**
 * "Read today's schedule aloud", composed entirely from data the Echo
 * already holds (the agenda and reminders Muse filled in earlier), so
 * the home-screen button works while Muse is unreachable too. Pure,
 * unit-tested.
 */
object TodaySchedule {
    fun compose(items: List<AgendaItem>, reminders: List<Reminder>): String {
        if (items.isEmpty() && reminders.isEmpty()) return "今日の予定はありません。"
        val sb = StringBuilder()
        if (items.isNotEmpty()) {
            sb.append("今日の予定は${items.size}件です。")
            items.forEach { sb.append(line(it)).append("。") }
        }
        if (reminders.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append(" ")
            sb.append("リマインダーは${reminders.size}件です。")
            reminders.forEach { sb.append(line(it)).append("。") }
        }
        return sb.toString()
    }

    private fun line(item: AgendaItem): String = buildString {
        if (item.time.isNotBlank()) append(item.time).append("、")
        append(item.title)
        if (item.location.isNotBlank()) append("（").append(item.location).append("）")
    }

    private fun line(reminder: Reminder): String = buildString {
        if (reminder.time.isNotBlank()) append(reminder.time).append("、")
        append(reminder.text)
    }
}

package com.rusty.museecho.gadget

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The user's own offline voice commands: a phrase they choose, mapped to
 * one of the offline assistant's existing device actions (open a page,
 * volume, mute, brightness). Registered in Setup, matched against the
 * Japanese transcript before the built-in device commands run, so a
 * personal phrase ("でんき つけて" for brightness up, say) can stand in
 * for the built-in wording — or add a phrase for an action in the user's
 * own words. Only the existing actions are offered; a custom phrase can
 * never do anything the built-in commands couldn't. Pure logic,
 * unit-tested.
 */
object CustomCommands {
    /** A registered phrase and the action id it runs (see [ACTIONS]). */
    @Serializable
    data class Entry(val phrase: String, val action: String)

    /** Every action a custom phrase can run: id to its Japanese label. */
    val ACTIONS: List<Pair<String, String>> = listOf(
        "page_home" to "ホームを開く",
        "page_agenda" to "カレンダーを開く",
        "page_forecast" to "天気予報を開く",
        "page_blob" to "ブロブを開く",
        "page_neighbourhood" to "ご近所を開く",
        "volume_up" to "音量を上げる",
        "volume_down" to "音量を下げる",
        "mute" to "ミュート",
        "brightness_up" to "画面を明るくする",
        "brightness_down" to "画面を暗くする",
    )

    fun labelOf(action: String): String? = ACTIONS.firstOrNull { it.first == action }?.second

    fun actionOf(labelOrId: String): String? {
        val t = labelOrId.trim()
        return ACTIONS.firstOrNull { it.first == t || it.second == t }?.first
    }

    /** The device command an action id runs — the same shapes (page ids, ±20 steps) the built-in commands use. */
    fun toDeviceCommand(action: String): OfflineAssistant.DeviceCommand? = when (action) {
        "page_home" -> OfflineAssistant.DeviceCommand.page(0, "ホーム")
        "page_agenda" -> OfflineAssistant.DeviceCommand.page(1, "カレンダー")
        "page_forecast" -> OfflineAssistant.DeviceCommand.page(3, "天気予報")
        "page_blob" -> OfflineAssistant.DeviceCommand.page(8, "ブロブ")
        "page_neighbourhood" -> OfflineAssistant.DeviceCommand.page(9, "ご近所")
        "volume_up" -> OfflineAssistant.DeviceCommand.volume(20)
        "volume_down" -> OfflineAssistant.DeviceCommand.volume(-20)
        "mute" -> OfflineAssistant.DeviceCommand.mute()
        "brightness_up" -> OfflineAssistant.DeviceCommand.brightness(20)
        "brightness_down" -> OfflineAssistant.DeviceCommand.brightness(-20)
        else -> null
    }

    /**
     * The entry whose phrase appears in [compactText] (already run through
     * [OfflineAssistant.normaliseJa], as are the phrases here). The longest
     * phrase wins, so a specific registration beats a shorter one it
     * contains. Entries with unknown actions never match.
     */
    fun match(compactText: String, entries: List<Entry>): Entry? =
        entries
            .filter { it.phrase.isNotBlank() && toDeviceCommand(it.action) != null }
            .sortedByDescending { OfflineAssistant.normaliseJa(it.phrase).length }
            .firstOrNull { OfflineAssistant.normaliseJa(it.phrase) in compactText }

    private val json = Json { ignoreUnknownKeys = true }
    private val listSerializer = ListSerializer(Entry.serializer())

    fun encode(entries: List<Entry>): String = json.encodeToString(listSerializer, entries)

    fun decode(text: String?): List<Entry> {
        if (text.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString(listSerializer, text) }
            .getOrDefault(emptyList())
            .filter { it.phrase.isNotBlank() && labelOf(it.action) != null }
    }

    /**
     * The Setup editor's line format: one command per line,
     * "言い方=操作" — the operation written as its Japanese label (the id
     * works too), a full-width ＝ or an arrow → also separates. Lines
     * without a separator, a blank phrase, or an unknown operation are
     * skipped.
     */
    fun parseLines(text: String): List<Entry> =
        text.lineSequence().mapNotNull { line ->
            val t = line.trim().replace('＝', '=')
            if (t.isEmpty()) return@mapNotNull null
            val idx = listOf(t.indexOf('='), t.indexOf('→')).filter { it > 0 }.minOrNull()
                ?: return@mapNotNull null
            val phrase = t.substring(0, idx).trim()
            val action = actionOf(t.substring(idx + 1)) ?: return@mapNotNull null
            if (phrase.isEmpty()) null else Entry(phrase, action)
        }.toList()

    fun formatLines(entries: List<Entry>): String =
        entries.joinToString("\n") { "${it.phrase}=${labelOf(it.action) ?: it.action}" }
}

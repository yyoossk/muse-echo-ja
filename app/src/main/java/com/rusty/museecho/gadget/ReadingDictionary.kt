package com.rusty.museecho.gadget

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The user's reading dictionary for the built-in voice: pairs of
 * (text as written, how it should be read), applied to a reply just before
 * MeloTTS synthesis. MeloTTS reads most Japanese well, but names, rare
 * kanji and place names can come out wrong; a dictionary entry fixes the
 * reading without changing the captions, which keep the original text.
 * The system TTS never sees this — it has its own pronunciation handling,
 * and the dictionary is a built-in-voice feature. Pure logic, unit-tested.
 */
object ReadingDictionary {
    @Serializable
    data class Entry(val from: String, val to: String)

    private val json = Json { ignoreUnknownKeys = true }
    private val listSerializer = ListSerializer(Entry.serializer())

    fun encode(entries: List<Entry>): String = json.encodeToString(listSerializer, entries)

    fun decode(text: String?): List<Entry> {
        if (text.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString(listSerializer, text) }
            .getOrDefault(emptyList())
            .filter { it.from.isNotBlank() && it.to.isNotBlank() }
    }

    /**
     * Replace every [Entry.from] in [text] with its reading. Longer
     * originals go first, so a specific entry wins over a shorter one it
     * contains; blank or no-op entries are ignored.
     */
    fun apply(text: String, entries: List<Entry>): String {
        var out = text
        for (e in entries
            .filter { it.from.isNotBlank() && it.to.isNotBlank() && it.from != it.to }
            .sortedByDescending { it.from.length }) {
            out = out.replace(e.from, e.to)
        }
        return out
    }

    /**
     * The Setup editor's line format: one entry per line, "元の言葉=読み方"
     * (a full-width ＝ or an arrow → also works as the separator). Lines
     * without a separator, or with either side blank, are skipped.
     */
    fun parseLines(text: String): List<Entry> =
        text.lineSequence().mapNotNull { line ->
            val t = line.trim().replace('＝', '=')
            if (t.isEmpty()) return@mapNotNull null
            val idx = listOf(t.indexOf('='), t.indexOf('→')).filter { it > 0 }.minOrNull()
                ?: return@mapNotNull null
            val from = t.substring(0, idx).trim()
            val to = t.substring(idx + 1).trim()
            if (from.isEmpty() || to.isEmpty()) null else Entry(from, to)
        }.toList()

    fun formatLines(entries: List<Entry>): String =
        entries.joinToString("\n") { "${it.from}=${it.to}" }
}

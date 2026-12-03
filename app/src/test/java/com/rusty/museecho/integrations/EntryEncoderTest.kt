package com.rusty.museecho.integrations

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The per-entry encode cache (round-9 lightweighting, see
 * [EntryEncoder]): its whole-list output must be BYTE-IDENTICAL to
 * encoding the list at once — the stores' on-disk format depends
 * on it — and unchanged entries must not be re-encoded.
 */
class EntryEncoderTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun outputIsByteIdenticalToWholeListEncoding() {
        val tricky = listOf(
            Exchange(1L, "彼は「天気」と言った", "返事は \"ok\" です", null),
            Exchange(2L, "back\\slash と 改行\nとタブ\t", "絵文字 🌦️ と ünïcödé", "voice"),
            Exchange(3L, "", "", ""),
            Exchange(4L, "", "末尾", null),
        )
        val encoder = EntryEncoder<Exchange> { e -> json.encodeToString(Exchange.serializer(), e) }
        val viaEntries = encoder.encodeList(tricky)
        val whole = json.encodeToString(ListSerializer(Exchange.serializer()), tricky)
        assertEquals(whole, viaEntries)
        // And the document still decodes to the same list.
        assertEquals(tricky, json.decodeFromString(ListSerializer(Exchange.serializer()), viaEntries))
    }

    @Test
    fun emptyListEncodesAsEmptyArray() {
        val encoder = EntryEncoder<Exchange> { e -> json.encodeToString(Exchange.serializer(), e) }
        assertEquals("[]", encoder.encodeList(emptyList()))
        assertEquals(0, encoder.encodeCount())
    }

    @Test
    fun unchangedEntriesAreNotReEncoded() {
        val encoder = EntryEncoder<Exchange> { e -> json.encodeToString(Exchange.serializer(), e) }
        val a = Exchange(1L, "a", "A")
        val b = Exchange(2L, "b", "B")
        encoder.encodeList(listOf(a, b))
        assertEquals(2, encoder.encodeCount())
        // A flush after appending one entry encodes only the new one.
        val c = Exchange(3L, "c", "C")
        encoder.encodeList(listOf(a, b, c))
        assertEquals(3, encoder.encodeCount())
        // An equal-but-new instance is the same entry (equality key).
        encoder.encodeList(listOf(Exchange(1L, "a", "A"), b, c))
        assertEquals(3, encoder.encodeCount())
    }

    @Test
    fun cacheIsBounded() {
        val encoder = EntryEncoder<Exchange> { e -> json.encodeToString(Exchange.serializer(), e) }
        val entries = (1..(EntryEncoder.MAX_ENTRIES + 10)).map { Exchange(it.toLong(), "q$it", "a$it") }
        encoder.encodeList(entries)
        assertEquals(entries.size, encoder.encodeCount())
        // The newest entries are still cached…
        encoder.encodeList(listOf(entries.last()))
        assertEquals(entries.size, encoder.encodeCount())
        // …but the eldest were evicted past the bound, so the
        // first entry encodes again.
        encoder.encodeList(listOf(entries.first()))
        assertEquals(entries.size + 1, encoder.encodeCount())
    }

    @Test
    fun historyFlushWritesTheWholeListEncoding() {
        // The wired path: History.flush must produce exactly the
        // document the old whole-list encode produced.
        val file = java.nio.file.Files.createTempDirectory("entry-encoder").toFile().resolve("history.json")
        val history = History(file)
        val exchanges = listOf(
            Exchange(1L, "彼は「天気」と言った", "返事は \"ok\" です", null),
            Exchange(2L, "back\\slash", "🌦️", "voice"),
        )
        exchanges.forEach { history.add(it) }
        history.flush()
        // Round-11: History.add stamps each entry's precomputed
        // display strings (HistoryDisplay), so the document on disk
        // is the encoding of the STAMPED entries, not the raw ones.
        val stamped = exchanges.map { HistoryDisplay.withDisplay(it) }
        assertEquals(
            json.encodeToString(ListSerializer(Exchange.serializer()), stamped),
            file.readText(),
        )
        // And a second History over the file reads them back.
        assertEquals(stamped, History(file).value.value)
    }

    @Test
    fun quickActionsEncodeIdenticallyToo() {
        val actions = listOf(
            QuickAction("おやすみ", "プロンプト \"引用\" 付き"),
            QuickAction("映画", "back\\slash"),
        )
        val encoder = EntryEncoder<QuickAction> { a -> json.encodeToString(QuickAction.serializer(), a) }
        assertEquals(
            json.encodeToString(ListSerializer(QuickAction.serializer()), actions),
            encoder.encodeList(actions),
        )
    }
}

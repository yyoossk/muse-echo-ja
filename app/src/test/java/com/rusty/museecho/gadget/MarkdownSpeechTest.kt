package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/** The pre-speech cleanup: URLs and symbols never reach the voice. */
class MarkdownSpeechTest {
    @Test
    fun urlsBecomeLinkNeverSpelledOut() {
        assertEquals("詳しくは リンク を見てください", Markdown.toSpeech("詳しくは https://example.com/some/long/path?x=1 を見てください"))
        assertEquals("リンク", Markdown.toSpeech("www.example.com/page"))
        assertEquals("資料はこちら", Markdown.toSpeech("資料は[こちら](https://example.com/doc)"))
    }

    @Test
    fun emojiAndDecorativeSymbolsAreDropped() {
        assertEquals("明日は晴れです", Markdown.toSpeech("明日は晴れ☀です★"))
        assertEquals("完了しました", Markdown.toSpeech("完了しました✅🎉"))
        assertEquals("注意してください", Markdown.toSpeech("⚠ 注意してください"))
        // Japanese punctuation the engines phrase by is kept.
        assertEquals("今日は、良い天気です！本当に？", Markdown.toSpeech("今日は、良い天気です！本当に？"))
    }

    @Test
    fun tablesBlockquotesAndStrikethroughAreCleaned() {
        val md = "| 名前 | 値 |\n|---|---|\n| 気温 | 20度 |\n> ~~古い~~ 新しい情報です"
        assertEquals("名前, 値\n気温, 20度\n古い 新しい情報です", Markdown.toSpeech(md))
    }

    @Test
    fun plainJapaneseProseIsUnchanged() {
        val prose = "今日は10時から会議があります。場所は2階の会議室です。"
        assertEquals(prose, Markdown.toSpeech(prose))
        // Idempotent: cleaning cleaned text changes nothing (Speaker cleans
        // text that deliver() already cleaned).
        assertEquals(prose, Markdown.toSpeech(Markdown.toSpeech(prose)))
    }
}

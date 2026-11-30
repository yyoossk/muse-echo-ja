package com.rusty.museecho.gadget

/**
 * Split a reply into sentence segments and say which language each one is
 * in, so the system voice can read English sentences with an English voice
 * and Japanese ones with the Japanese route. Pure logic, unit-tested.
 *
 * A segment counts as English when it carries at least a few Latin letters
 * and they outnumber its kana/kanji — a Japanese sentence quoting one
 * English word stays Japanese, and a lone "OK." is too short to switch
 * voices for. Adjacent segments of the same language are merged, so the
 * voice doesn't hop back and forth inside one run.
 */
object SentenceLang {
    data class Segment(val text: String, val english: Boolean)

    private val ENDERS = setOf('。', '！', '？', '!', '?', '\n')

    fun split(text: String): List<Segment> {
        val raw = mutableListOf<String>()
        val sb = StringBuilder()
        for (i in text.indices) {
            val ch = text[i]
            sb.append(ch)
            // A '.' only ends a sentence when a space, a newline or the end
            // follows — not inside numbers (1.5) or abbreviations.
            val ends = ch in ENDERS ||
                (ch == '.' && (i + 1 >= text.length || text[i + 1] == ' ' || text[i + 1] == '\n'))
            if (ends) {
                raw.add(sb.toString())
                sb.clear()
            }
        }
        if (sb.isNotEmpty()) raw.add(sb.toString())
        val out = mutableListOf<Segment>()
        for (piece in raw) {
            if (piece.isBlank()) continue
            val en = isEnglish(piece)
            val last = out.lastOrNull()
            if (last != null && last.english == en) {
                out[out.lastIndex] = Segment(last.text + piece, en)
            } else {
                out.add(Segment(piece, en))
            }
        }
        return out.map { it.copy(text = it.text.trim()) }.filter { it.text.isNotEmpty() }
    }

    /** Latin letters clearly dominating kana/kanji, with a minimum length. */
    fun isEnglish(text: String): Boolean {
        var latin = 0
        var cjk = 0
        for (ch in text) {
            when {
                ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
                ch in 'ぁ'..'ゖ' || ch in 'ァ'..'ヶ' || ch in '一'..'鿿' -> cjk++
            }
        }
        return latin >= 4 && latin > cjk
    }
}

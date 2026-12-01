package com.rusty.museecho.gadget

/**
 * Splitting reply text into speakable sentence chunks at Japanese
 * sentence punctuation. This used to live on the built-in neural voice;
 * when that voice was removed, the splitter stayed — the system engine's
 * sentence queue in [Speaker] still speaks one chunk at a time so the
 * user's sentence pause fits between them. Pure logic, unit-tested.
 */
object SentenceSplit {
    /** Split into speakable chunks at Japanese sentence punctuation. */
    fun splitSentences(text: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        for (ch in text) {
            sb.append(ch)
            if (ch == '。' || ch == '！' || ch == '？' || ch == '\n') {
                val s = sb.toString().trim()
                if (s.isNotEmpty()) out.add(s)
                sb.clear()
            }
        }
        val tail = sb.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }
}

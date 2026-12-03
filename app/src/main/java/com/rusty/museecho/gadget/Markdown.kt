package com.rusty.museecho.gadget

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/** Just enough Markdown for Muse's replies: bold, italics, code, headings, lists, links. */
object Markdown {
    private val IMAGE = Regex("""!\[[^\]]*]\([^)]*\)""")
    private val LINK = Regex("""\[([^\]]+)]\((https?://[^)\s]+)\)""")
    private val BARE_URL = Regex("""(https?://|www\.)\S+""")
    private val INLINE = Regex("""\*\*(.+?)\*\*|__(.+?)__|`([^`]+)`|~~(.+?)~~|\*(\S(?:.*?\S)?)\*|_(\S(?:.*?\S)?)_""")
    private val TABLE_SEPARATOR = Regex("""^[\s|:\-]+$""")

    // The shaping patterns below used to be compiled on every
    // call (round-8 lightweighting): a reply's speech text is
    // shaped sentence by sentence, so each pattern was rebuilt
    // per reply. Compiled once here, reused forever — identical
    // patterns, identical results.
    private val LIST_MARKER = Regex("""^\s*([-*+]|\d+[.)])\s+""")
    private val SPACE_RUN = Regex("""[ \t]+""")
    private val SPACE_BEFORE_COMMA = Regex("""\s+,""")
    private val BLANK_LINES = Regex("\n{2,}")
    private val BULLET = Regex("""^(\s*)[-*+]\s+""")

    /**
     * For speech: no symbols, no URLs, list markers read as pauses.
     * URLs collapse to 「リンク」 (never read letter by letter), Markdown
     * markers and table rules vanish, blockquotes lose their marker, and
     * decorative symbols / emoji are dropped — engines either spell them
     * out or stumble over them. Japanese punctuation （。、！？・ー〜) is
     * kept: the engines use it for phrasing. Applied by [Speaker] to every
     * utterance, so timer announcements and alerts are cleaned too, not
     * just Muse's replies; it is idempotent on already-clean text.
     */
    fun toSpeech(text: String): String = text.lines().mapNotNull { raw ->
        if (TABLE_SEPARATOR.matches(raw.trim()) && raw.contains('-')) return@mapNotNull null
        var line = raw.replace(IMAGE, "").replace(LINK) { it.groupValues[1] }.replace(BARE_URL, "リンク")
        line = line.trimStart().removePrefix("#").trimStart('#', ' ')
        line = line.trimStart('>', ' ')
        line = line.replace(LIST_MARKER, "")
        // Table pipes become pauses; the ones at the edges are trimmed off.
        stripSymbols(line.replace(INLINE) { m -> m.groupValues.drop(1).first { it.isNotEmpty() } }
            .replace("|", ", "))
            .replace(SPACE_RUN, " ").replace(SPACE_BEFORE_COMMA, ",")
            .trim().trim(',').trim()
            .takeIf { it.isNotEmpty() }
    }.joinToString("\n").replace(BLANK_LINES, "\n").trim()

    /**
     * Drop code points no speech engine should meet: emoji and pictographs
     * (astral planes), misc symbols and dingbats (★ ♪ ♥ ⚠), arrows,
     * keycap / variation selectors and zero-width joiners. Works on code
     * points so surrogate pairs go whole.
     */
    internal fun stripSymbols(text: String): String {
        if (text.none { it.code >= 0x2000 }) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val drop = cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2190..0x21FF ||
                cp in 0x2B00..0x2BFF || cp == 0xFE0F || cp == 0x200D || cp == 0x20E3 ||
                cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299
            if (!drop) sb.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    /** For the caption card. */
    fun toAnnotated(text: String): AnnotatedString = buildAnnotatedString {
        text.replace(IMAGE, "").trimEnd().lines().forEachIndexed { i, raw ->
            if (i > 0) append('\n')
            var line = raw.replace(LINK) { it.groupValues[1] }
            val heading = line.trimStart().startsWith("#")
            line = if (heading) line.trimStart().trimStart('#').trim() else line
            line = line.replace(BULLET, "$1• ")
            if (heading) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { inline(line) } else inline(line)
        }
    }

    private fun AnnotatedString.Builder.inline(line: String) {
        var pos = 0
        for (m in INLINE.findAll(line)) {
            append(line.substring(pos, m.range.first))
            val (bold, bold2, code, strike, italic, italic2) = m.destructured
            when {
                bold.isNotEmpty() || bold2.isNotEmpty() ->
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold.ifEmpty { bold2 }) }
                code.isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(code) }
                strike.isNotEmpty() -> append(strike)
                else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(italic.ifEmpty { italic2 }) }
            }
            pos = m.range.last + 1
        }
        append(line.substring(pos))
    }
}

package com.rusty.museecho.update

import java.io.InputStream
import java.io.InputStreamReader

/**
 * A streaming pull parser for GitHub's "latest release" response
 * (round-12 lightweighting).
 *
 * The update check used to read the whole body into a String and
 * parse it into a JsonObject tree — the release notes ("body"),
 * the author object, the uploader objects and every asset's full
 * field set all materialised, to keep exactly two strings: the
 * tag and one asset's download URL. This parser walks the JSON
 * once, character by character, and keeps only those two: every
 * other value — however large or deeply nested — is skipped token
 * by token and never held. It can also stop early, the moment both
 * wanted values have been seen.
 *
 * Only the grammar the check needs is implemented, but it is the
 * full JSON value grammar (objects, arrays, strings with escapes,
 * numbers, literals), so field order, extra fields and nesting
 * anywhere in the document are all handled the same way the tree
 * parser handled them. Malformed input raises [ParseException];
 * the caller treats that exactly like the old unparsable body.
 *
 * Pure JVM (a [java.io.Reader] in, two strings out), so the parser
 * is unit-tested with fixture responses.
 */
object LatestReleaseJson {
    class ParseException(message: String) : Exception(message)

    /** What the check needs from the response: the release tag, and the wanted asset's download URL (null when absent). */
    data class Result(val tag: String?, val apkUrl: String?)

    /**
     * Parse [input] (consumed as UTF-8, not necessarily to the end)
     * and return the top-level "tag_name" and the
     * "browser_download_url" of the asset whose "name" is
     * [assetName].
     */
    fun parse(input: InputStream, assetName: String): Result {
        val p = Pull(InputStreamReader(input, Charsets.UTF_8))
        var tag: String? = null
        var apkUrl: String? = null
        p.expect('{')
        if (!p.tryConsume('}')) {
            while (true) {
                val key = p.readString()
                p.expect(':')
                when (key) {
                    "tag_name" -> tag = p.readString()
                    "assets" -> apkUrl = readAssets(p, assetName)
                    else -> p.skipValue()
                }
                if (tag != null && apkUrl != null) break
                if (p.tryConsume('}')) break
                p.expect(',')
            }
        }
        return Result(tag, apkUrl)
    }

    /** The assets array: each element object is scanned for its name/URL pair; the rest is skipped. */
    private fun readAssets(p: Pull, assetName: String): String? {
        var found: String? = null
        p.expect('[')
        if (p.tryConsume(']')) return null
        while (true) {
            if (found == null) {
                found = readAsset(p, assetName)
            } else {
                p.skipValue()
            }
            if (p.tryConsume(']')) break
            p.expect(',')
        }
        return found
    }

    /** One asset object: capture name + URL in whichever order they arrive; skip everything else. */
    private fun readAsset(p: Pull, assetName: String): String? {
        var name: String? = null
        var url: String? = null
        p.expect('{')
        if (!p.tryConsume('}')) {
            while (true) {
                val key = p.readString()
                p.expect(':')
                when (key) {
                    "name" -> name = p.readString()
                    "browser_download_url" -> url = p.readString()
                    else -> p.skipValue()
                }
                if (p.tryConsume('}')) break
                p.expect(',')
            }
        }
        return if (name == assetName) url else null
    }

    /** A one-character-pushback pull reader over the JSON text. */
    private class Pull(private val reader: InputStreamReader) {
        private var pushed: Int = EMPTY
        private var pushedSet = false

        private fun next(): Int {
            if (pushedSet) {
                pushedSet = false
                return pushed
            }
            return reader.read()
        }

        private fun peek(): Int {
            if (!pushedSet) {
                pushed = reader.read()
                pushedSet = true
            }
            return pushed
        }

        /** The next non-whitespace character, consumed. */
        private fun nextNonWs(): Int {
            var c = next()
            while (c == ' '.code || c == '\t'.code || c == '\n'.code || c == '\r'.code) c = next()
            return c
        }

        fun expect(want: Char) {
            val c = nextNonWs()
            if (c != want.code) throw ParseException("expected '$want', got ${describe(c)}")
        }

        /** Consume the next non-whitespace character when it is [want]; report whether it was. */
        fun tryConsume(want: Char): Boolean {
            val c = nextNonWs()
            if (c == want.code) return true
            pushed = c
            pushedSet = true
            return false
        }

        /** Read a JSON string (the opening quote is the next non-whitespace character). */
        fun readString(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                val c = next()
                when {
                    c < 0 -> throw ParseException("unterminated string")
                    c == '"'.code -> return out.toString()
                    c == '\\'.code -> out.append(readEscape())
                    else -> out.append(c.toChar())
                }
            }
        }

        private fun readEscape(): Char {
            return when (val c = next()) {
                '"'.code -> '"'
                '\\'.code -> '\\'
                '/'.code -> '/'
                'b'.code -> '\b'
                'f'.code -> '\u000C'
                'n'.code -> '\n'
                'r'.code -> '\r'
                't'.code -> '\t'
                'u'.code -> {
                    var v = 0
                    repeat(4) {
                        val h = next()
                        val d = Character.digit(h, 16)
                        if (d < 0) throw ParseException("bad \\u escape")
                        v = v * 16 + d
                    }
                    v.toChar()
                }
                else -> throw ParseException("bad escape ${describe(c)}")
            }
        }

        /** Skip one complete JSON value, whatever its shape, holding none of it. */
        fun skipValue() {
            when (val c = nextNonWs()) {
                '"'.code -> {
                    pushed = c
                    pushedSet = true
                    readString()
                }
                '{'.code -> skipObject()
                '['.code -> skipArray()
                else -> skipLiteral(c)
            }
        }

        private fun skipObject() {
            if (tryConsume('}')) return
            while (true) {
                readString()
                expect(':')
                skipValue()
                if (tryConsume('}')) return
                expect(',')
            }
        }

        private fun skipArray() {
            if (tryConsume(']')) return
            while (true) {
                skipValue()
                if (tryConsume(']')) return
                expect(',')
            }
        }

        /** A number or a true/false/null literal: a run of value characters, ended by a delimiter. */
        private fun skipLiteral(first: Int) {
            var c = first
            if (c < 0) throw ParseException("unexpected end of input")
            while (true) {
                val p = peek()
                if (p < 0 || p == ','.code || p == '}'.code || p == ']'.code ||
                    p == ' '.code || p == '\t'.code || p == '\n'.code || p == '\r'.code
                ) {
                    return
                }
                c = next()
                @Suppress("UNUSED_EXPRESSION")
                c // the literal's characters are consumed and discarded
            }
        }

        private fun describe(c: Int): String = if (c < 0) "end of input" else "'${c.toChar()}'"

        private companion object {
            const val EMPTY = -2
        }
    }
}

package com.rusty.museecho.gadget

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Grammar variant precompilation (round-12 lightweighting, see
 * [GrammarCache.precompileAll]): after a word-set change (a fresh
 * model stamp here) ALL variants are present in the caches, and
 * switching between them — reading each back through
 * [GrammarCache.grammar], as the wake listener's mode flip does —
 * never rebuilds.
 */
class GrammarPrecompileTest {
    private val variants = listOf(
        listOf("ねえ ミューズ", "とめて", "[unk]", "distractor"), // full
        listOf("ねえ ミューズ", "とめて", "[unk]"), // playback-narrowed
        listOf("とめて", "[unk]"), // quiet-hours, stop only
    )

    @Test
    fun allVariantsPresentAfterPrecompileAndSwitchingDoesNotRebuild() {
        val dir = createTempDir("grammar-precompile")
        try {
            var builds = 0
            val build: (List<String>) -> String = { entries -> builds++; "grammar:${entries.joinToString(",")}" }
            val stamp = "stamp-r12-a"
            val cached = GrammarCache.precompileAll(dir, variants, stamp, build)
            assertEquals(variants.size, cached)
            assertEquals(variants.size, builds)
            // Every variant has its own cache file on disk.
            for (entries in variants) {
                val f = File(dir, GrammarCache.fileNameFor(GrammarCache.fingerprint(entries, stamp)))
                assertTrue("missing cache file for $entries", GrammarCache.isUsable(f))
            }
            // Switching variants = grammar() per variant: all cache
            // hits (memory layer), zero further builds, and the
            // exact built strings come back.
            for (entries in variants) {
                val g = GrammarCache.grammar(dir, entries, stamp) { builds++; "rebuilt" }
                assertEquals("grammar:${entries.joinToString(",")}", g)
            }
            assertEquals(variants.size, builds)
        } finally {
            GrammarCache.clear(dir)
            dir.deleteRecursively()
        }
    }

    @Test
    fun wordSetChangeRebuildsEveryVariant() {
        val dir = createTempDir("grammar-precompile-change")
        try {
            var builds = 0
            val build: (List<String>) -> String = { entries -> builds++; "g${entries.size}" }
            GrammarCache.precompileAll(dir, variants, "stamp-r12-b", build)
            assertEquals(variants.size, builds)
            // A changed word set is a changed fingerprint for every
            // variant: precompiling the new set builds all of them.
            val changed = variants.map { it + "あらた" }
            GrammarCache.precompileAll(dir, changed, "stamp-r12-b", build)
            assertEquals(2 * variants.size, builds)
        } finally {
            GrammarCache.clear(dir)
            dir.deleteRecursively()
        }
    }
}

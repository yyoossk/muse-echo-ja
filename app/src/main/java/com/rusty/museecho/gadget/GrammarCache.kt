package com.rusty.museecho.gadget

import java.io.File
import java.security.MessageDigest

/**
 * A file cache for the wake listener's compiled Vosk grammar
 * (round-7 lightweighting).
 *
 * [WakeWord] used to rebuild its grammar JSON — expand the phrases
 * through [KanaVariants], join the entries, serialise — at every
 * listener start and every grammar flip. The string itself is small,
 * but the rebuild sits on the wake thread's start path, and the
 * result is a pure function of two things: the grammar's word set
 * and the wake model's on-disk state. So the built grammar is kept
 * in a file named by a fingerprint of exactly those two inputs
 * ([fingerprint]); a start whose fingerprint matches a cached file
 * reads the grammar back instead of rebuilding it, and any change —
 * a phrase edited in Setup, a sensitivity change (which changes
 * the short targets), a model replaced on disk — names a different
 * file and rebuilds. Stale files are few and tiny and age out under
 * the cache cap like everything else in the cache dir's family.
 *
 * The fingerprint and file-name logic is pure and unit-tested;
 * [grammar] is the thin filesystem wrapper around it.
 */
object GrammarCache {
    /** The cache files' suffix; the name itself is a fingerprint hash (see [fileNameFor]). */
    const val FILE_SUFFIX = ".grammar.json"

    /**
     * A fingerprint of everything a built grammar depends on: the
     * grammar's word set (in order — order is part of the built
     * string) and the wake model's stamp (see [modelStamp]).
     */
    fun fingerprint(entries: List<String>, modelStamp: String): String =
        modelStamp + "#" + entries.joinToString("")

    /** The cache file's name for a [fingerprint]: a short hash, so any fingerprint text is a safe file name. */
    fun fileNameFor(fingerprint: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(fingerprint.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24) + FILE_SUFFIX
    }

    /** True when [cached] may serve for [fingerprint]: the file exists and is not empty. */
    fun isUsable(cached: File?): Boolean = cached != null && cached.isFile && cached.length() > 0L

    /**
     * A stamp of the wake model's on-disk state, in [ModelCheck]'s
     * fingerprint shape: each top-level part's (name, length,
     * last-modified). Replacing or truncating any part of the model
     * changes the stamp and so invalidates every cached grammar.
     */
    fun modelStamp(modelDir: File): String {
        val parts = modelDir.listFiles()?.map { f ->
            // A folder's "size" is its entry count: a file added to
            // or removed from any part of the model registers even
            // when the folder's mtime granularity would hide it.
            Triple(f.name, if (f.isFile) f.length() else (f.list()?.size ?: 0).toLong(), f.lastModified())
        } ?: emptyList()
        return ModelCheck.fingerprint(parts)
    }

    /**
     * The grammar JSON for [entries] over the model stamped
     * [modelStamp]: the cached file's contents when one exists for
     * this exact fingerprint, otherwise [build]'s result, which is
     * also written to the cache for the next start. Best-effort
     * throughout — a cache that can't be read or written just means
     * the grammar is rebuilt, exactly as before this cache existed.
     */
    /**
     * Drop every cached grammar under [cacheDir] (deep memory
     * pressure, round-8 lightweighting): the files are pure
     * rebuild cost — the next listener start rebuilds and
     * re-caches — so the deepest trim stage lets them go.
     * Best-effort.
     */
    fun clear(cacheDir: File) {
        runCatching { cacheDir.listFiles()?.forEach { it.delete() } }
    }

    fun grammar(cacheDir: File, entries: List<String>, modelStamp: String, build: () -> String): String {
        val file = File(cacheDir, fileNameFor(fingerprint(entries, modelStamp)))
        if (isUsable(file)) {
            runCatching { return file.readText(Charsets.UTF_8) }
        }
        val built = build()
        runCatching {
            cacheDir.mkdirs()
            file.writeText(built, Charsets.UTF_8)
        }
        return built
    }
}

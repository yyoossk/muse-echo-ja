package com.rusty.museecho.integrations

/**
 * Which old archives a backup/export folder should lose
 * (round-10 lightweighting).
 *
 * Every archive-producing feature keeps only its newest few
 * files: the scheduled settings export (AutoExport), the
 * pre-update backup (PreUpdateBackup) — each used to carry its own
 * copy of this "sort, drop all but the newest K" logic. It lives
 * once, here, as a pure policy over (name, mtime) pairs: given a
 * folder listing and the naming pattern of ONE archive kind, it
 * returns the names to delete so the newest [keep] of that kind
 * survive.
 *
 * Safety shape, deliberately conservative:
 *  - Only names matching the kind's pattern are ever returned —
 *    anything else in the folder is untouchable.
 *  - The newest archive of the kind is NEVER returned, whatever
 *    [keep] says (keep is clamped to at least 1).
 *  - Pairing/identity files are never archives: a name in
 *    [PROTECTED_NAMES] is refused even if a pattern would match
 *    it. Those files ARE the device's pairing keys
 *    (identity.json / pairing.json / sdk_token); no retention
 *    sweep may ever delete them.
 *  - Ordering is by mtime (newest first), ties broken by name
 *    descending — the archive names these features produce are
 *    timestamped, so the tiebreak keeps the result deterministic
 *    and identical to the old name-sorted behaviour.
 *
 * Pure and unit-tested; the owners do the actual deleting (a
 * private folder's File.delete, an SAF tree's deleteDocument).
 */
object ArchiveRetention {
    /** How many archives of a kind survive a creation-time sweep. */
    const val DEFAULT_KEEP = 3

    /** Files that are never archives and never deleted by a sweep. */
    val PROTECTED_NAMES: Set<String> = setOf("identity.json", "pairing.json", "sdk_token")

    /** One folder entry for the policy: its display name and last-modified time. */
    data class Entry(val name: String, val modifiedMs: Long)

    /**
     * The names to delete from [entries] so the newest [keep]
     * files matching [matches] (one archive kind's naming pattern)
     * survive. Non-matching and protected names are never returned.
     */
    fun deletions(entries: List<Entry>, keep: Int = DEFAULT_KEEP, matches: (String) -> Boolean): List<String> {
        val ours = entries
            .filter { it.name !in PROTECTED_NAMES && matches(it.name) }
            .sortedWith(compareByDescending<Entry> { it.modifiedMs }.thenByDescending { it.name })
        return ours.drop(keep.coerceAtLeast(1)).map { it.name }
    }

    /**
     * The same decision over bare names, for owners whose names
     * are themselves timestamps (newest = name-largest): the
     * entries are taken as mtime 0 and the name tiebreak decides,
     * which reproduces the historical name-sorted pruning exactly.
     */
    fun deletionsByName(names: List<String>, keep: Int = DEFAULT_KEEP, matches: (String) -> Boolean): List<String> =
        deletions(names.map { Entry(it, 0L) }, keep, matches)
}

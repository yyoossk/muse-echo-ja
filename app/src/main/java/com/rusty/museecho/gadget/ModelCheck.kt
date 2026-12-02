package com.rusty.museecho.gadget

/**
 * A light integrity check for the downloaded models (the wake-word model
 * and the built-in voice pack), run at startup: not a hash verification —
 * the downloads already verify themselves — just "is everything that
 * should be in the folder actually there". A folder that was never
 * downloaded is not corrupt, just absent; a folder with some parts
 * missing is a broken install the user should be told to redo. Pure
 * logic, unit-tested.
 */
object ModelCheck {
    /** The names in [required] that are not among [present]. */
    fun missing(present: Collection<String>, required: List<String>): List<String> =
        required.filter { it !in present }

    /** Something is there, but not everything: a partial or broken install. */
    fun isCorrupt(present: Collection<String>, required: List<String>): Boolean =
        present.isNotEmpty() && missing(present, required).isNotEmpty()

    /**
     * A cheap fingerprint of a model's on-disk state — each part's
     * (name, length, last-modified), with -1 for an absent part —
     * used to skip the startup scan when nothing it reads has
     * changed (round-5 lightweighting). Any install, replacement or
     * truncation of a part changes the fingerprint; the scan itself
     * stays the authority on corruption.
     */
    fun fingerprint(parts: List<Triple<String, Long, Long>>): String =
        parts.sortedBy { it.first }
            .joinToString("|") { (name, length, mtime) -> "$name:$length:$mtime" }
}

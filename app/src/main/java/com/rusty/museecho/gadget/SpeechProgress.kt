package com.rusty.museecho.gadget

/**
 * Where speech is inside a reply, for the caption line "読み上げ： 3 / 8 文".
 * Only worth showing when there is more than one sentence — a one-line
 * reply doesn't need a counter — and only for a position that exists.
 */
object SpeechProgress {
    /** "3 / 8 文" for sentence [index] (1-based) of [total], or null when it shouldn't show. */
    fun label(index: Int, total: Int): String? =
        if (total > 1 && index in 1..total) "$index / $total 文" else null
}

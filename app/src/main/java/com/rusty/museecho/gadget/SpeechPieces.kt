package com.rusty.museecho.gadget

/**
 * A reply text pre-split into speakable pieces (round-6
 * lightweighting): (isEnglish, sentence) pairs, in order.
 *
 * Replies reach the speaker whole — the feed only delivers final
 * replies — so there is no partial text to split early. The
 * equivalent saving is to do the splitting on arrival, off the
 * caller's thread, before the first sentence is queued: the
 * language segmentation and the sentence splitting are pure text
 * work whose cost grows with the reply, and the speaker used to
 * pay it on the delivery path at speak time. [build] is that work,
 * in one tested place — it is exactly the construction the
 * speaker's queue used inline (same fallbacks for unsplittable
 * segments) — and the speaker now runs it on a background
 * dispatcher and queues the pieces unchanged.
 */
object SpeechPieces {

    /** [text] (already cleaned for speech) as ordered (isEnglish, sentence) pieces. */
    fun build(text: String): List<Pair<Boolean, String>> {
        val segments = SentenceLang.split(text).ifEmpty { listOf(SentenceLang.Segment(text, false)) }
        return segments.flatMap { seg ->
            SentenceSplit.splitSentences(seg.text).ifEmpty { listOf(seg.text) }
                .map { seg.english to it }
        }
    }
}

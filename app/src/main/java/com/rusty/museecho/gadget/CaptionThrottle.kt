package com.rusty.museecho.gadget

/**
 * Throttling streamed caption (reply) updates to the display's
 * frame rate (round-8 lightweighting).
 *
 * A streamed reply arrives as cumulative snapshots, potentially
 * several per display frame; publishing every snapshot into the
 * caption StateFlow recomposes the caption (and bumps the
 * attention counter) for text no frame could ever show — the
 * next snapshot supersedes it within the same frame. Partials
 * are therefore published at most once per [FRAME_MS]; the
 * FINAL reply is never routed through here (the caller publishes
 * it unthrottled via the normal deliver path), so the complete
 * text always lands, exactly as before.
 *
 * Pure and unit-tested.
 */
object CaptionThrottle {
    /** One display frame at 60 Hz: the fastest a caption can visibly change. */
    const val FRAME_MS = 16L

    /**
     * True when a partial snapshot may be published at [nowMs],
     * given the last publication at [lastPublishedMs]
     * (0 = none yet this turn, which always publishes).
     */
    fun shouldPublish(lastPublishedMs: Long, nowMs: Long): Boolean =
        lastPublishedMs <= 0L || nowMs - lastPublishedMs >= FRAME_MS || nowMs < lastPublishedMs
}

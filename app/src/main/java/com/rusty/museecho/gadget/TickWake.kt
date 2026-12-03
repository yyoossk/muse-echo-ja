package com.rusty.museecho.gadget

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Wake signals for the suspended ticks (round-13 lightweighting).
 *
 * Two loops used to keep waking while the display was off: the
 * shared per-second display tick ([SecondTick]'s driver) advanced
 * every second all night for clocks nobody could see, and the
 * timer loop's coarsened sleep (round 8) still woke it every 30 s
 * to find nothing due. Both now suspend instead — the display
 * driver until the screen comes back, the timer loop until the
 * next deadline's fine window opens (see
 * [TimerTickPolicy.suspendMs]) — and this epoch is how the outside
 * world calls them back early:
 *
 *  - the display turning on (a deadline may need its fine tick,
 *    and the clocks must be right the moment they're seen);
 *  - the wall clock being set, or the time zone changing (every
 *    deadline was computed against the old clock).
 *
 * GadgetService's screen receiver bumps the epoch on those
 * broadcasts; a change to the timer set is the third wake, and the
 * timer loop already watches the items flow for it directly.
 */
object TickWake {
    private val _epoch = MutableStateFlow(0)

    /** Bumped once per wake signal; waiters snapshot it and wait for it to move. */
    val epoch: StateFlow<Int> = _epoch.asStateFlow()

    /** Publish a wake signal (the receiver's side; the ticks only wait). */
    fun bump() {
        _epoch.value += 1
    }
}

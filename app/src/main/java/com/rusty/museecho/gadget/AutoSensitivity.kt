package com.rusty.museecho.gadget

/**
 * Picks the wake-word sensitivity from how quiet the room is, measured by
 * the listener's learned noise floor (RMS of 16-bit audio; the listener
 * tracks it continuously and it settles within a few minutes of start).
 *
 * A quiet room can afford to be eager: speech stands far above the floor,
 * so HIGH wakes easily without false triggers. A noisy room (a fan, a TV
 * left on) needs the strict LOW: its absolute gate and per-word confidence
 * keep everyday noise from being squeezed into the phrase. Pure logic,
 * unit-tested.
 */
object AutoSensitivity {
    /** Below this floor (RMS) the room counts as quiet. */
    const val QUIET_FLOOR = 90.0

    /** Above this floor (RMS) the room counts as noisy. */
    const val NOISY_FLOOR = 260.0

    fun forFloor(floorRms: Double): WakeWord.Sensitivity = when {
        floorRms < QUIET_FLOOR -> WakeWord.Sensitivity.HIGH
        floorRms > NOISY_FLOOR -> WakeWord.Sensitivity.LOW
        else -> WakeWord.Sensitivity.MEDIUM
    }
}

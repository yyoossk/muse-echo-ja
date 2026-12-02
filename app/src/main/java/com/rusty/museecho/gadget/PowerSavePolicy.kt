package com.rusty.museecho.gadget

/**
 * Battery-saver behaviour (round-4 lightweighting). When the system
 * power-save mode is on, the app's own periodic work stretches out:
 * housekeeping runs a third as often, and the recognizer preload
 * stays off (see PreloadTiming). Nothing the user can feel is
 * touched — timers, alarms, quiet-hours boundaries and the watchdog's
 * wake-listener revival keep their exact cadences, because a late
 * timer is a broken promise while a late error-log prune is not.
 *
 * Pure decisions; GadgetService reads PowerManager.isPowerSaveMode.
 */
object PowerSavePolicy {
    /** Housekeeping runs this many base intervals apart while the saver is on. */
    const val HOUSEKEEPING_FACTOR = 3L

    /** The housekeeping delay for a base interval under the current saver state. */
    fun housekeepingDelayMs(baseMs: Long, powerSave: Boolean): Long =
        if (powerSave) baseMs * HOUSEKEEPING_FACTOR else baseMs
}

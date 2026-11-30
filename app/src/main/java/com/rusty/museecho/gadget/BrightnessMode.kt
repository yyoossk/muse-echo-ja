package com.rusty.museecho.gadget

/**
 * How the window brightness is decided — the single source of truth for
 * MainActivity's brightness loop (Prefs key "brightness_mode").
 *
 * - [SYSTEM]: the app never overrides the window brightness. The system's
 *   own level rules, including the system's adaptive brightness when that
 *   is on. This is the default, for new and existing installs alike.
 * - [MANUAL]: the window sits at Prefs.manualBrightness.
 * - [APP_AUTO]: the app's own light-sensor curve (the old "auto_brightness"
 *   behaviour).
 *
 * The night-time overrides (asleep / night light / goodnight dim) still
 * apply in MANUAL and APP_AUTO. In SYSTEM nothing may write the window's
 * screenBrightness — not the sensor ticker, not an override.
 */
enum class BrightnessMode(val key: String) {
    SYSTEM("system"),
    MANUAL("manual"),
    APP_AUTO("app_auto");

    companion object {
        fun fromKey(key: String?): BrightnessMode = entries.firstOrNull { it.key == key } ?: SYSTEM

        /** An old backup / hub payload's auto_brightness: true meant the app's own sensor curve. */
        fun fromLegacyAuto(auto: Boolean): BrightnessMode = if (auto) APP_AUTO else SYSTEM
    }
}

/** The pure window-brightness decision behind MainActivity.applyBrightness. */
object BrightnessControl {
    /**
     * The window brightness to apply, or null for
     * WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE (follow the system).
     *
     * [override] is the pending night-time override (null = none),
     * [autoLevel] the sensor curve's current level (-1 = no reading yet),
     * [manualLevel] the picked manual level (-1 = unset).
     */
    fun target(mode: BrightnessMode, override: Float?, autoLevel: Float, manualLevel: Float): Float? =
        when (mode) {
            // System mode never lets anything override the window: not the
            // sensor curve, not a pending night override.
            BrightnessMode.SYSTEM -> null
            BrightnessMode.MANUAL -> override ?: manualLevel.takeIf { it >= 0f }
            BrightnessMode.APP_AUTO -> override ?: autoLevel.takeIf { it >= 0f }
        }
}

/**
 * What the quiet-hours dim writes back when it ends: the system brightness
 * value AND the brightness mode (manual / automatic) that were in effect
 * when the dim took over, so a system that was on adaptive brightness
 * returns to adaptive instead of staying on manual forever.
 */
object QuietDimRestore {
    const val MODE_MANUAL = 0
    const val MODE_AUTOMATIC = 1

    /** The (value, mode) pair to restore, or null when the dim never saved anything. */
    fun restoreTarget(savedValue: Int, savedMode: Int): Pair<Int, Int>? =
        if (savedValue < 0) null
        else savedValue to if (savedMode == MODE_AUTOMATIC) MODE_AUTOMATIC else MODE_MANUAL
}

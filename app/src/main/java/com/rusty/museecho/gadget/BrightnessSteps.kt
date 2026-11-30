package com.rusty.museecho.gadget

/**
 * The home-screen brightness button's steps. One tap moves to the next
 * step up, wrapping from the brightest back to the dimmest, so a few
 * taps reach any level without opening the swipe-down panel's slider.
 * While brightness is not in manual mode there is no current step: the
 * first tap lands on the middle step and switches the mode to manual —
 * the same Prefs the panel writes (manualBrightness / brightnessMode),
 * applied by the activity's brightness loop. Pure logic, unit-tested.
 */
object BrightnessSteps {
    val STEPS = listOf(25, 50, 75, 100)

    /** The percent a tap moves to, from the current manual percent (null = automatic). */
    fun next(currentPercent: Int?): Int {
        val c = currentPercent ?: return 50
        return STEPS.firstOrNull { it > c } ?: STEPS.first()
    }
}

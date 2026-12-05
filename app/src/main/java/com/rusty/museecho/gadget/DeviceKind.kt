package com.rusty.museecho.gadget

import android.os.Build

/**
 * Which device this build is running on, as far as feature gating
 * cares. Pure over the Build fields so it can be unit-tested; the
 * running values are read by [isEchoDevice].
 */
object DeviceKind {
    /**
     * True for the Amazon Echo Show hardware: "Amazon" as the
     * manufacturer, or the "checkers" board (Echo Show 5, 1st gen)
     * named in the device/model fields. The user's Echo runs
     * LineageOS, whose Build fields still carry the Amazon hardware
     * identity, so both signals survive the ROM swap. Anything else
     * (a phone, a tablet, unknown or empty fields) is not an Echo.
     */
    fun isEcho(manufacturer: String?, device: String?, model: String?): Boolean {
        if (manufacturer?.trim()?.equals("Amazon", ignoreCase = true) == true) return true
        if (device?.contains("checkers", ignoreCase = true) == true) return true
        if (model?.contains("checkers", ignoreCase = true) == true) return true
        return false
    }

    /** [isEcho] for the device this process is running on. */
    fun isEchoDevice(): Boolean = isEcho(Build.MANUFACTURER, Build.DEVICE, Build.MODEL)
}

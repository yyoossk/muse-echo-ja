package com.rusty.museecho.gadget

/**
 * Voice-mood presets: one tap sets the speech rate and the pitch
 * together, instead of tuning the controls one by one. Applying a
 * preset writes exactly the Prefs the slider and the pitch row write
 * (Prefs.ttsRateSystem / ttsPitch), so those stay the fine control and
 * a preset is only a shortcut; the pitch values stay within the pitch
 * row's choices, so that row keeps showing the right selection
 * afterwards. Pure logic, unit-tested.
 */
enum class VoiceMood(val label: String, val rate: Float, val pitch: Float) {
    GENKI("元気", 1.2f, 1.25f),
    FUTSU("普通", 1.0f, 1.0f),
    OCHITSUITA("落ち着いた", 0.9f, 0.75f),
    YUKKURI("ゆっくり", 0.75f, 1.0f);

    companion object {
        /** The preset the current values match exactly, or null when they were tuned by hand. */
        fun match(rateSystem: Float, pitch: Float): VoiceMood? =
            entries.firstOrNull { it.rate == rateSystem && it.pitch == pitch }
    }
}

package com.rusty.museecho.gadget

/**
 * Long replies shrink a little in the captions, in steps, so a long
 * sentence isn't cut off mid-thought by the caption box. This is a
 * multiplier on top of the user's caption size choice — their setting
 * still decides the base size; this only bends it down as the text
 * grows, and never below 0.78.
 */
object CaptionShrink {
    fun factor(textLength: Int): Float = when {
        textLength <= 120 -> 1.0f
        textLength <= 240 -> 0.92f
        textLength <= 400 -> 0.85f
        else -> 0.78f
    }
}

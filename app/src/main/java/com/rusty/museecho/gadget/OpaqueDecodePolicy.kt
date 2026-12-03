package com.rusty.museecho.gadget

/**
 * When a decoded image may use RGB_565 (round-8 lightweighting).
 *
 * A decoded ARGB_8888 bitmap costs 4 bytes a pixel; RGB_565 costs
 * 2 — for the wallpaper, slideshow frames and other opaque photos
 * that dominate this app's image memory, that halves the decoded
 * footprint. 565 is only safe when the SOURCE cannot carry alpha:
 * JPEG has no alpha channel by format, so a JPEG decode can never
 * produce a pixel whose alpha matters. Anything else (PNG, WebP,
 * an unknown type) keeps the default config — a transparent PNG
 * decoded as 565 would lose its alpha outright.
 *
 * The hardware-bitmap path is separate and untouched: callers who
 * asked for a hardware bitmap get one (it has no CPU-side config
 * to halve), and this policy only shapes the software fallback.
 *
 * Pure and unit-tested; [EchoCommands.decodeSampledFile] applies
 * it with the bounds decode's MIME type.
 */
object OpaqueDecodePolicy {
    /** True when a source of [mimeType] is opaque by format and may decode as RGB_565. */
    fun allowsRgb565(mimeType: String?): Boolean =
        mimeType != null && mimeType.equals("image/jpeg", ignoreCase = true)
}

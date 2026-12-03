package com.rusty.museecho.gadget

import kotlin.math.sqrt

/**
 * The one shared PCM energy computation (round-6 lightweighting).
 *
 * Three places used to carry their own copy of the same
 * sum-of-squares loop over little-endian 16-bit samples: the
 * recorder's per-read level, the live trim's per-frame RMS and the
 * wake listener's per-chunk RMS. They now all call here, so the
 * quantity every gate in the app reasons about ("how loud is this
 * frame") is computed exactly one way. The sites that legitimately
 * differ stay separate on purpose: the recorder also tracks the
 * peak (a different quantity, for the level meter), the end-on-
 * silence gate keeps its adaptive speech/silence thresholds (a
 * decision, not a measurement), and [WakeGate] / [NoiseCalibrator]
 * consume RMS values rather than computing them.
 *
 * Pure and unit-tested.
 */
object PcmEnergy {

    /** RMS of the little-endian 16-bit samples in [bytes] over [offset, offset + length). */
    fun rmsLeBytes(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): Double {
        val end = minOf(offset + length, bytes.size)
        var sum = 0.0
        var count = 0
        var i = offset
        while (i + 1 < end) {
            val v = (bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)
            val s = v.toShort().toDouble()
            sum += s * s
            count++
            i += 2
        }
        return if (count == 0) 0.0 else sqrt(sum / count)
    }

    /** RMS of the samples in [samples] over [offset, offset + length). */
    fun rmsSamples(samples: ShortArray, offset: Int = 0, length: Int = samples.size - offset): Double {
        val end = minOf(offset + length, samples.size)
        var sum = 0.0
        var count = 0
        for (i in offset until end) {
            val s = samples[i].toDouble()
            sum += s * s
            count++
        }
        return if (count == 0) 0.0 else sqrt(sum / count)
    }
}

package com.rusty.museecho.gadget

/**
 * The wake listener's volume gate, as a pure decision (round-4
 * lightweighting). While the room is quieter than the gate, incoming
 * chunks are NOT fed to the Vosk recognizer at all — they only roll
 * through the pre-roll ring — so an idle room costs the recognizer
 * nothing. The moment a chunk crosses the gate, the recognizer is
 * reset and the ring's held chunks are replayed first, so the start
 * of the wake phrase (which is what crossed the gate) is not clipped.
 * After the last loud chunk the gate stays open for the listener's
 * hold window, so a phrase spoken with small gaps stays one
 * utterance.
 *
 * This object only decides; [WakeWord] owns the recognizer, the ring
 * and the microphone. The threshold is the higher of the
 * sensitivity's absolute gate and the learned ambient noise floor
 * scaled by the sensitivity's over-floor factor — the same ambient
 * estimate the note trim calibrates against (see NoiseCalibrator).
 * The gate logic itself predates this extraction (it shipped with
 * the listener); round 4 made it a named, unit-tested decision
 * instead of an inline expression.
 */
object WakeGate {
    /** The RMS a chunk must exceed for the gate to consider it sound at all. */
    fun threshold(gateRms: Double, noiseFloor: Double, overFloor: Double): Double =
        maxOf(gateRms, noiseFloor * overFloor)

    /** Whether this chunk is loud enough to open (or hold open) the gate. */
    fun isLoud(level: Double, gateRms: Double, noiseFloor: Double, overFloor: Double): Boolean =
        level >= threshold(gateRms, noiseFloor, overFloor)
}

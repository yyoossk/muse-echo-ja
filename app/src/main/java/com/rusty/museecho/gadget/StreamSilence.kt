package com.rusty.museecho.gadget

/**
 * Whether a whole streamed segment is silence (round-9
 * lightweighting). A streamed segment whose every frame sits below
 * the speech floor carries nothing the recogniser could turn into
 * text, so both the recorder (which would otherwise hand it to the
 * transcription stream) and the engine (which would otherwise decode
 * it) skip it outright. The floor is [VoiceTrim.SPEECH_RMS_MIN] —
 * the same floor the live trim and the post-stop trim never go
 * below — so a segment is only skipped when every existing stage
 * would also have treated every frame in it as silence. Pure and
 * unit-tested.
 */
object StreamSilence {
    /** True when every frame in [rms] is below [floor] (an empty map is all-silent). */
    fun allSilent(rms: DoubleArray, floor: Double = VoiceTrim.SPEECH_RMS_MIN): Boolean =
        rms.all { it < floor }
}

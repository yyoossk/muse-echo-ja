package com.rusty.museecho.gadget

import java.io.File

/**
 * Reclaiming the private model copies once the shared folder is
 * in use (round-8 lightweighting).
 *
 * Since round 5 both apps read the wake and SenseVoice models
 * from the shared folder (`/sdcard/MuseEchoModels`) when it
 * holds them, but a device that downloaded the models BEFORE the
 * shared folder existed still carries a full private copy of each
 * in each app's own storage — roughly 290 MB stranded. Those
 * private copies are now deleted at startup, under checks strict
 * enough that the only working copy can never be the one deleted:
 *
 *  - The resolved (in-use) model dir must NOT be the private dir
 *    — when the shared folder isn't in use, the private copy IS
 *    the model and nothing happens.
 *  - The resolved dir must be VERIFIED for its exact current
 *    fingerprint ([SenseVoiceModel.verifiedIn] /
 *    [WakeModel.verifiedIn] — the stamp the model check or the
 *    load test wrote; a stamp for different bytes does not
 *    count). Present-but-unverified is not enough: an unverified
 *    shared copy might still fail its check, and then the private
 *    copy would be the fallback.
 *  - The private dir must actually hold a model copy (nothing to
 *    reclaim otherwise).
 *
 * The decision is pure and unit-tested ([shouldReclaim]); the
 * deletion itself only ever touches the app's OWN private model
 * dirs, never the shared folder.
 */
object PrivateModelReclaim {

    /** True when the private copy at [privateDir] may be deleted (see the class doc's checks). */
    fun shouldReclaim(
        privateDir: File,
        resolvedDir: File,
        resolvedVerified: Boolean,
        privatePresent: Boolean,
    ): Boolean {
        if (!privatePresent) return false
        if (!resolvedVerified) return false
        // Same folder: the "private" copy is the one in use.
        if (privateDir.absolutePath == resolvedDir.absolutePath) return false
        return true
    }

    /** Delete [dir] recursively; returns the bytes freed (best-effort, 0 on any failure). */
    fun deleteRecursively(dir: File): Long {
        var freed = 0L
        runCatching {
            dir.walkBottomUp().forEach { f ->
                if (f.isFile) {
                    val len = f.length()
                    if (f.delete()) freed += len
                } else {
                    f.delete()
                }
            }
        }
        return freed
    }
}

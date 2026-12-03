package com.rusty.museecho.gadget

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * One copy of each downloaded model per device, shared by the two
 * Muse apps (round-5 lightweighting): standalone muse-echo and Muse
 * Home are often installed side by side (the phone pairs, the Echo
 * shows), and each used to download its own Vosk wake model (~48 MB)
 * and its own SenseVoice model (~239 MB) into its private files dir.
 *
 * The shared home is a plain folder on the shared storage,
 * `MuseEchoModels/` at the storage root, with the same two subfolder
 * names the private layout uses ([WakeWord.MODEL_DIR_NAME] and
 * [SenseVoiceModel.DIR_NAME]). Whether it can be used at all is a
 * platform question — scoped storage decides, not the apps — so
 * every decision here is a probe, never an assumption:
 *
 *  - Reading: a model resolves to the shared folder when the folder
 *    holds a COMPLETE copy (the caller's own completeness check);
 *    otherwise the app's private folder, exactly as before.
 *  - Writing (downloads, verification stamps): the shared folder is
 *    used only when a write probe — create the folder, write a
 *    scratch file, delete it — actually succeeds. Where the platform
 *    refuses (no storage grant), installs land in the private folder
 *    and nothing about the app changes.
 *
 * The probe runs once per process and is cached: it writes a file,
 * and doing that on every model lookup would be its own cost. Each
 * app decides for itself, so the arrangement also works when only
 * one of the two apps is installed — the shared folder is then just
 * that app's model home, and uninstalling neither app strands the
 * other (the survivor's probe and completeness checks still hold;
 * if the shared copy ever vanishes, the private fallback and the
 * ordinary re-download cover it).
 */
/**
 * A memoised directory resolution (round-9 lightweighting):
 * [SharedModels.resolveDir] probes the shared folder's completeness
 * on every call, and model lookups happen on hot paths (every
 * transcription, every listener start). The resolved directory is
 * cached until [invalidate]; every code path that installs, deletes
 * or restores a model invalidates, so a stale directory is never
 * served after the on-disk state changes. Pure apart from the
 * resolver, so it is unit-testable.
 */
class DirMemo {
    @Volatile
    private var cached: File? = null

    /** The cached directory, resolving (once) through [resolver] when the cache is empty. */
    fun resolve(resolver: () -> File): File {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val resolved = resolver()
            cached = resolved
            return resolved
        }
    }

    /** Drop the cached directory; the next [resolve] resolves again. */
    fun invalidate() {
        synchronized(this) { cached = null }
    }
}

object SharedModels {
    /** The shared folder's name at the shared-storage root. */
    const val ROOT_NAME = "MuseEchoModels"

    private const val PROBE_NAME = ".muse-probe"

    @Volatile
    private var sharedRootCache: File? = null

    @Volatile
    private var sharedUsableCache: Boolean? = null

    /** The shared root (`<shared storage>/MuseEchoModels`), or null when there is no shared storage. */
    fun sharedRoot(): File? {
        sharedRootCache?.let { return it }
        val root = runCatching { Environment.getExternalStorageDirectory() }
            .getOrNull()?.let { File(it, ROOT_NAME) }
        sharedRootCache = root
        return root
    }

    /** The shared folder for one model kind ([subName] is the same name the private layout uses). */
    fun sharedDir(context: Context, subName: String): File? =
        sharedRoot()?.let { File(it, subName) }

    /**
     * Whether the shared folder can be written by this app, probed
     * once per process (see the class doc). A false here is the
     * normal state on a device whose storage rules keep the apps in
     * their own sandboxes — everything then stays private.
     */
    fun sharedUsable(context: Context): Boolean {
        sharedUsableCache?.let { return it }
        val root = sharedRoot()
        val ok = root != null && probeWritable(root)
        sharedUsableCache = ok
        return ok
    }

    /** Write-probe [dir]: create it, write a scratch file, remove it. */
    fun probeWritable(dir: File): Boolean = runCatching {
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val probe = File(dir, PROBE_NAME)
        probe.outputStream().use { it.write(1) }
        val ok = probe.isFile
        probe.delete()
        ok
    }.getOrDefault(false)

    /**
     * Where a model is READ from: the shared folder when it holds a
     * complete copy ([complete] is the model kind's own check), else
     * the private folder. Pure apart from the caller's check, so the
     * resolution rule is unit-testable over plain files.
     */
    fun resolveDir(privateDir: File, sharedDir: File?, complete: (File) -> Boolean): File =
        if (sharedDir != null && complete(sharedDir)) sharedDir else privateDir

    /**
     * Where a download INSTALLS to: the shared folder when this app
     * may write there ([sharedUsable]), else the private folder.
     */
    fun installDir(privateDir: File, sharedDir: File?, sharedUsable: Boolean): File =
        if (sharedDir != null && sharedUsable) sharedDir else privateDir
}

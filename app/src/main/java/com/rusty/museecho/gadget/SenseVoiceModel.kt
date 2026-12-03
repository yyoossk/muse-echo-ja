package com.rusty.museecho.gadget

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Downloads the SenseVoice model that [SenseVoice] transcribes voice
 * notes with, so the user doesn't have to push it with adb. The model
 * (sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17, int8) is hosted
 * on Hugging Face as separate files; the sherpa-onnx release tarball
 * bundles the full-precision model too and runs to ~1 GB, so the two
 * needed files (model.int8.onnx + tokens.txt, ~239 MB in all) come
 * down individually into `<external files>/sense-voice` — the same
 * shape as [WakeModel]'s download. The files are far too big to ship
 * in the APK, and nothing about the wake word depends on them.
 */
object SenseVoiceModel {
    const val MODEL_FILE = "model.int8.onnx"
    const val TOKENS_FILE = "tokens.txt"
    const val DIR_NAME = "sense-voice"

    private const val MODEL_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx"
    private const val TOKENS_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt"

    /** Exact sizes of the hosted files; a finished download is verified against them. */
    const val MODEL_BYTES = 239_233_841L
    const val TOKENS_BYTES = 315_894L

    /** SHA-256 of the hosted files, verified after the download. */
    private const val MODEL_SHA256 = "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"
    private const val TOKENS_SHA256 = "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"

    /** Top-level parts a complete model folder has. */
    val REQUIRED_PARTS = listOf(MODEL_FILE, TOKENS_FILE)

    /**
     * The verification stamp inside the model folder: written by the
     * background SHA-256 check (see [ensureVerification]) once the
     * installed files are proven to be the hosted bytes. Its content
     * is the [stampOf] of the files it verified — since round 10 in
     * the v2 shape (see [PartialStamp]): the same base plus each
     * file's head/tail chunk hashes — so replacing a file
     * invalidates it.
     */
    const val VERIFIED_FILE = "verified.stamp"

    /** This app's own model folder, the layout from before model sharing. */
    fun privateDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, DIR_NAME)

    /** Memoised [dir] resolution (round-9 lightweighting, see [DirMemo]). */
    private val dirMemo = DirMemo()

    /**
     * The directory [SenseVoice] loads the model from (round-5
     * lightweighting): the shared folder when it holds a complete
     * copy — one download then serves both Muse apps on the device
     * — else this app's private folder (see [SharedModels]).
     * The resolution is memoised (round-9, see [DirMemo]); installs
     * and deletions invalidate it via [invalidateDirCache].
     */
    fun dir(context: Context): File = dirMemo.resolve {
        SharedModels.resolveDir(privateDir(context), SharedModels.sharedDir(context, DIR_NAME)) { presentIn(it) }
    }

    /** Drop the memoised [dir] resolution (a model install/delete just changed the disk). */
    fun invalidateDirCache() = dirMemo.invalidate()

    /** Where a download installs to: the shared folder when this app may write there, else the private one. */
    fun installDir(context: Context): File =
        SharedModels.installDir(privateDir(context), SharedModels.sharedDir(context, DIR_NAME), SharedModels.sharedUsable(context))

    fun present(context: Context): Boolean = presentIn(dir(context))

    /** The presence check over a directory, kept pure for tests. */
    fun presentIn(dir: File): Boolean =
        File(dir, MODEL_FILE).isFile && File(dir, TOKENS_FILE).isFile

    /** A fingerprint of the installed files, for the verification stamp. */
    fun stampOf(dir: File): String {
        val model = File(dir, MODEL_FILE)
        val tokens = File(dir, TOKENS_FILE)
        return "${model.length()}:${model.lastModified()}:${tokens.length()}:${tokens.lastModified()}"
    }

    /**
     * True when [dir]'s stamp file vouches for its current files
     * (kept pure for tests). The comparison is over the stamp's
     * BASE (the size/mtime fingerprint, see [PartialStamp.baseOf]):
     * a v2 stamp (round 10) carries head/tail chunk hashes after
     * the base, and the base is what this cheap gate has always
     * compared — the chunk hashes are [ensureVerification]'s
     * periodic check, not this gate's.
     */
    fun verifiedIn(dir: File): Boolean {
        if (!presentIn(dir)) return false
        val stamp = File(dir, VERIFIED_FILE)
        if (!stamp.isFile) return false
        return PartialStamp.baseOf(runCatching { stamp.readText() }.getOrNull()) == stampOf(dir)
    }

    /** The partial (head/tail chunk) fingerprint of [dir]'s model files, in stamp order. */
    fun partialParts(dir: File): List<PartialStamp.Part> =
        listOf(MODEL_FILE, TOKENS_FILE).map { partialPart(File(dir, it)) }

    /** One file's partial fingerprint: SHA-256 of its head and tail chunks (see [PartialStamp]). */
    private fun partialPart(file: File): PartialStamp.Part {
        val size = if (file.isFile) file.length() else 0L
        val ranges = PartialStamp.chunkRanges(size)
        if (ranges.isEmpty()) return PartialStamp.Part(size, "", "")
        val hashes = ranges.map { range -> sha256HexRange(file, range) }
        return PartialStamp.Part(size, hashes.first(), hashes.last())
    }

    /** Lowercase hex SHA-256 of [range] of [file], read in place so big files never sit in memory. */
    private fun sha256HexRange(file: File, range: LongRange): String {
        val digest = MessageDigest.getInstance("SHA-256")
        java.io.RandomAccessFile(file, "r").use { raf ->
            raf.seek(range.first)
            var remaining = range.last - range.first + 1
            val buf = ByteArray(64 * 1024)
            while (remaining > 0) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n < 0) break
                digest.update(buf, 0, n)
                remaining -= n
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** The stamp text that vouches for [modelDir] (its own stamp, else the private shadow stamp). */
    private fun stampTextFor(context: Context, modelDir: File): String? {
        val inFolder = File(modelDir, VERIFIED_FILE)
        if (inFolder.isFile) runCatching { inFolder.readText().trim() }.getOrNull()?.let { return it }
        val priv = privateDir(context)
        if (modelDir != priv) {
            val shadow = File(priv, VERIFIED_FILE)
            if (shadow.isFile) return runCatching { shadow.readText().trim() }.getOrNull()
        }
        return null
    }

    /** The periodic partial verdict over [modelDir]'s files (see [PartialStamp]). */
    private fun partialVerdict(context: Context, modelDir: File): PartialStamp.Verdict =
        PartialStamp.verdict(stampTextFor(context, modelDir), stampOf(modelDir), partialParts(modelDir))

    /**
     * Whether the model may be USED: files present and proven by the
     * background SHA-256 check. A model installed by an older build
     * (verified synchronously back then, so no stamp) is not usable
     * until [ensureVerification] has run once — a few seconds of
     * hashing, after which it stays usable.
     */
    fun usable(context: Context): Boolean = verified(context)

    /**
     * The stamp check over the resolved model folder, with one
     * sharing-era addition: when the model in use lives in the
     * shared folder and this app cannot write the stamp into it
     * (the folder is the other app's, or read-only here), the proof
     * is kept as a shadow stamp in this app's private folder instead
     * — it records the [stampOf] of the very files in use, so a
     * replaced file invalidates it exactly like the in-folder stamp.
     */
    fun verified(context: Context): Boolean {
        val d = dir(context)
        if (verifiedIn(d)) return true
        val priv = privateDir(context)
        if (d == priv) return false
        val shadow = File(priv, VERIFIED_FILE)
        if (!shadow.isFile) return false
        return PartialStamp.baseOf(runCatching { shadow.readText() }.getOrNull()) == stampOf(d)
    }

    /**
     * Note a successful FULL verification of [modelDir]'s files:
     * stamp in place, shadow stamp when that is refused. The stamp
     * is written in the v2 shape (round 10, see [PartialStamp]):
     * the base fingerprint plus each file's head/tail chunk hashes,
     * so later periodic verifications only re-read the chunks. A
     * failure computing the chunks falls back to the plain base
     * stamp — which the next periodic check treats as an old stamp
     * and answers with one full check, never a corruption verdict.
     */
    private fun writeStamp(context: Context, modelDir: File) {
        val stamp = runCatching { PartialStamp.encode(stampOf(modelDir), partialParts(modelDir)) }
            .getOrDefault(stampOf(modelDir))
        runCatching { File(modelDir, VERIFIED_FILE).writeText(stamp) }
        if (verifiedIn(modelDir)) return
        val priv = privateDir(context)
        if (modelDir != priv) runCatching {
            priv.mkdirs()
            File(priv, VERIFIED_FILE).writeText(stamp)
        }
    }

    /** Forget every stamp (a fresh install must not inherit a previous install's proof). */
    private fun clearStamps(context: Context, modelDir: File) {
        runCatching { File(modelDir, VERIFIED_FILE).delete() }
        val priv = privateDir(context)
        if (modelDir != priv) runCatching { File(priv, VERIFIED_FILE).delete() }
    }

    /**
     * Called when background verification passes (wired by
     * GadgetService to its recogniser preload, so a freshly verified
     * model is followed by a ready recogniser).
     */
    @Volatile
    var onVerified: (() -> Unit)? = null

    @Volatile
    private var verifyRunning = false

    /**
     * Make sure the installed model is on its way to verified (round-2
     * lightweighting: the SHA-256 of 239 MB no longer blocks the
     * download's completion — it runs in the background, and the
     * model is not used until it has passed; see [usable]). Returns
     * true when the model is already usable. A failed check deletes
     * the installed files: wrong bytes must never be decoded, and the
     * next download starts from nothing.
     */
    fun ensureVerification(context: Context): Boolean {
        val appCtx = context.applicationContext
        val modelDir = dir(appCtx)
        if (!presentIn(modelDir)) return false
        if (verified(appCtx)) {
            // Periodic verification (round 10, see PartialStamp):
            // the stamp's base matches, so compare the head/tail
            // chunk hashes — a few MB of reads instead of hashing
            // 239 MB again. A MATCH settles it. A MISMATCH or an
            // old-format stamp falls through to the full check
            // below: only the full hash may declare the files
            // corrupt (and delete them), and a passing full check
            // re-stamps in v2 shape.
            if (runCatching { partialVerdict(appCtx, modelDir) }.getOrNull() == PartialStamp.Verdict.MATCH) {
                return true
            }
        }
        if (verifyRunning) return false
        verifyRunning = true
        // The shared app pool (round-3 lightweighting): verification
        // used to own a private executor thread for the app's whole
        // lifetime; now it borrows the pool everything else uses.
        AppExecutors.scheduler.execute {
            try {
                val ok = runCatching {
                    sha256Hex(File(modelDir, MODEL_FILE)) == MODEL_SHA256 &&
                        sha256Hex(File(modelDir, TOKENS_FILE)) == TOKENS_SHA256
                }.getOrDefault(false)
                if (ok) {
                    writeStamp(appCtx, modelDir)
                    GadgetState.log("音声の文字起こしモデルの検証が終わりました")
                    runCatching { onVerified?.invoke() }
                } else {
                    File(modelDir, MODEL_FILE).delete()
                    File(modelDir, TOKENS_FILE).delete()
                    clearStamps(appCtx, modelDir)
                    invalidateDirCache()
                    GadgetState.log("音声の文字起こしモデルの検証に失敗したため、モデルを削除しました。もう一度ダウンロードしてください")
                }
            } finally {
                verifyRunning = false
            }
        }
        return false
    }

    private val http = SharedHttp.client(connectSeconds = 20, readSeconds = 300)

    /**
     * Download and install the model. [onProgress] gets 0..100 across
     * the model file (the tokens file is fetched first and is a rounding
     * error by comparison). Returns null on success, else a Japanese
     * error message. [control] cancels: the HTTP call is cancelled and
     * any already-installed model is left untouched; the result is
     * [DownloadControl.CANCELLED_MESSAGE]. An interrupted attempt keeps
     * its partial model file, and the next attempt resumes from it with
     * a Range request instead of starting over.
     */
    suspend fun download(context: Context, control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit = {}): String? {
        // Heavy-work gate (see HeavyWorkGate): the transfer never runs
        // alongside a transcription decode. A decode in flight is
        // waited out (it is seconds; this is minutes); the reverse
        // never waits — a note during a download goes as audio.
        if (!HeavyWorkGate.beginDownload()) return "別のダウンロードが進行中です"
        try {
            while (HeavyWorkGate.isTranscriptionActive()) {
                if (control.isCancelled) return DownloadControl.CANCELLED_MESSAGE
                kotlinx.coroutines.delay(300)
            }
            // A corrupt download (wrong size) gets one automatic fresh
            // attempt — the staged files are deleted by the first
            // attempt, so the retry really does start over (see
            // VerifyRetry). The SHA-256 verdict is no longer part of
            // this loop: it runs in the background after the install
            // (see ensureVerification).
            var attempt = 0
            while (true) {
                val problem = downloadOnce(context, control, onProgress, onDetail)
                if (!VerifyRetry.shouldRetry(problem, attempt)) return problem
                GadgetState.log("音声の文字起こしモデルの検証に失敗したため、ダウンロードし直します")
                attempt++
            }
        } finally {
            HeavyWorkGate.endDownload()
        }
    }

    private suspend fun downloadOnce(context: Context, control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit = {}): String? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val modelPart = File(appCtx.cacheDir, "sense-voice-model.int8.onnx")
        val tokensPart = File(appCtx.cacheDir, "sense-voice-tokens.txt")
        var installed = false
        try {
            // An oversize staged file can't be a prefix of the model: drop it.
            if (modelPart.isFile && modelPart.length() > MODEL_BYTES) modelPart.delete()
            val existing = if (modelPart.isFile) modelPart.length() else 0L
            // Stop before the transfer, not in the middle of it: the
            // staged download and the installed copy both need room
            // (see StorageSpace).
            val free = minOf(StorageSpace.freeBytes(modelPart), StorageSpace.freeBytes(installDir(appCtx)))
            if (StorageSpace.insufficient(free, StorageSpace.SENSE_VOICE_NEEDED_BYTES, existing)) {
                return@withContext StorageSpace.shortageMessage(StorageSpace.SENSE_VOICE_NEEDED_BYTES, free)
            }

            // Tokens first (small, fetched whole): if this fails, the
            // big transfer never starts.
            if (!tokensPart.isFile || tokensPart.length() != TOKENS_BYTES) {
                val problem = fetchWhole(tokensPart, TOKENS_URL, control)
                if (problem != null) return@withContext problem
            }
            if (control.isCancelled) throw DownloadCancelledException()

            // The model itself: parallel ranged segments (round-3
            // lightweighting, see fetchModel), resumable across
            // attempts like the wake-word model's zip.
            val fetchProblem = fetchModel(modelPart, control, onProgress, onDetail)
            if (fetchProblem != null) return@withContext fetchProblem
            if (control.isCancelled) throw DownloadCancelledException()

            // What arrived must be exactly the hosted size; anything
            // else is deleted so the automatic retry (and any later
            // manual one) starts from nothing. The SHA-256 check is
            // deliberately NOT here anymore: hashing 239 MB made the
            // user wait at 100% for no visible reason, so it runs in
            // the background after the install, and the model is not
            // used until it has passed (see ensureVerification).
            if (modelPart.length() != MODEL_BYTES || tokensPart.length() != TOKENS_BYTES) {
                modelPart.delete()
                tokensPart.delete()
                segmentStateFile(modelPart).delete()
                return@withContext "モデルの検証に失敗しました（ダウンロードしたファイルが一致しませんでした）"
            }

            val modelDir = installDir(appCtx)
            modelDir.mkdirs()
            moveInto(modelPart, File(modelDir, MODEL_FILE))
            moveInto(tokensPart, File(modelDir, TOKENS_FILE))
            if (!present(appCtx)) {
                return@withContext "モデルの検証に失敗しました（ファイルを置けませんでした）"
            }
            // The new files have not been verified: any stamp from a
            // previous install must not vouch for them.
            clearStamps(appCtx, modelDir)
            GadgetState.log("音声の文字起こしモデル（SenseVoice）をダウンロードしました")
            installed = true
            invalidateDirCache()
            ensureVerification(appCtx)
            null
        } catch (e: DownloadCancelledException) {
            DownloadControl.CANCELLED_MESSAGE
        } catch (e: Exception) {
            // OkHttp reports a cancelled call as an IOException; the flag says which it was.
            if (control.isCancelled) DownloadControl.CANCELLED_MESSAGE
            else "ダウンロードに失敗しました： ${e.message ?: "通信エラー"}"
        } finally {
            // Only a finished install drops the staged files; an
            // interrupted attempt keeps its partial model so the next
            // attempt can resume. (After a successful install the staged
            // paths are already gone — they were moved, not copied.)
            if (installed) {
                modelPart.delete()
                tokensPart.delete()
            }
        }
    }

    /** The sidecar progress file for [modelPart]'s parallel download (see [DownloadSegments]). */
    private fun segmentStateFile(modelPart: File): File = File(modelPart.path + ".segments")

    /** Thrown when the host answers a ranged request with a full-body 200: ranges are being ignored. */
    private class RangeRefusedException : Exception("range refused")

    /**
     * Fetch the model file into [modelPart] with
     * [DownloadSegments.SEGMENT_COUNT] parallel ranged connections
     * (round-3 lightweighting: one connection to the CDN left the
     * pipe mostly idle, and this download is minutes long on the
     * Echo). Null on success (the staged file then holds exactly
     * [MODEL_BYTES]), else the error message.
     *
     * Resume shape: the staged file is preallocated to full size
     * and each segment writes only its own range, so progress is
     * the sidecar state ([segmentStateFile]) — per-segment byte
     * counts — never the file's length. A legacy single-stream
     * partial (a true prefix) converts into segment counts exactly
     * (see [DownloadSegments.doneFromPrefix]). A staged file at
     * full length with NO state file is a finished download whose
     * install never ran (the pre-parallel behaviour), and is taken
     * as complete — its bytes still face the SHA-256 check before
     * any use, like everything else.
     *
     * If the host refuses ranges (a 200 to a ranged request), the
     * whole parallel attempt is abandoned and the previous
     * single-stream resumable fetch runs instead: parallel is an
     * optimisation, never a new way to fail.
     *
     * Round 6: the plan is 8 segments and how many pull at once
     * adapts to the measured link (see [AdaptiveParallelism]); a
     * sidecar written for the old 4-segment plan is converted, not
     * discarded (see [legacyState]).
     */
    private fun fetchModel(modelPart: File, control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit): String? {
        val segments = DownloadSegments.plan(MODEL_BYTES)
        val stateFile = segmentStateFile(modelPart)
        val stagedLength = if (modelPart.isFile) modelPart.length() else 0L
        var done: LongArray? = null
        if (stateFile.isFile && stagedLength == MODEL_BYTES) {
            done = runCatching { DownloadSegments.decodeState(stateFile.readText(), segments) }.getOrNull()
                ?: legacyState(stateFile, segments)
        }
        if (done == null) {
            when {
                stagedLength == MODEL_BYTES -> {
                    onProgress(100)
                    return null
                }
                stagedLength in 1 until MODEL_BYTES -> {
                    // A legacy prefix partial: convert and preallocate.
                    done = DownloadSegments.doneFromPrefix(segments, stagedLength)
                    runCatching {
                        java.io.RandomAccessFile(modelPart, "rw").use { it.setLength(MODEL_BYTES) }
                        stateFile.writeText(DownloadSegments.encodeState(done))
                    }.onFailure {
                        stateFile.delete()
                        return fetchModelSingle(modelPart, stagedLength, control, onProgress, onDetail)
                    }
                }
                else -> {
                    if (stagedLength > MODEL_BYTES) modelPart.delete()
                    done = LongArray(segments.size)
                    runCatching {
                        java.io.RandomAccessFile(modelPart, "rw").use { it.setLength(MODEL_BYTES) }
                        stateFile.writeText(DownloadSegments.encodeState(done))
                    }.onFailure {
                        stateFile.delete()
                        modelPart.delete()
                        return fetchModelSingle(modelPart, 0L, control, onProgress, onDetail)
                    }
                }
            }
        }
        val doneCounts: LongArray = done ?: LongArray(segments.size)
        val progress = ParallelProgress(doneCounts, segments, onProgress, onDetail)
        progress.emit(force = true)
        if (DownloadSegments.complete(segments, doneCounts)) {
            stateFile.delete()
            onProgress(100)
            return null
        }
        // How many connections may run at once adapts to the link
        // (round 6, see AdaptiveParallelism): the plan's workers all
        // start, but only the target's worth of them pull at a time.
        val parallel = AdaptiveParallelism(segments.size)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(segments.size) { r ->
            Thread(r, "sense-voice-dl").apply { isDaemon = true }
        }
        try {
            val futures = segments.indices
                .filter { doneCounts[it] < segments[it].size }
                .map { i ->
                    pool.submit<String?> {
                        fetchSegment(modelPart, stateFile, segments, doneCounts, i, control, progress, parallel)
                    }
                }
            var problem: String? = null
            var refused = false
            for (f in futures) {
                try {
                    f.get()?.let { if (problem == null) problem = it }
                } catch (e: java.util.concurrent.ExecutionException) {
                    when (val cause = e.cause) {
                        is DownloadCancelledException -> throw cause
                        is RangeRefusedException -> refused = true
                        else -> if (problem == null) problem = "ダウンロードに失敗しました： ${cause?.message ?: "通信エラー"}"
                    }
                }
            }
            if (control.isCancelled) throw DownloadCancelledException()
            if (refused) {
                // The host ignores ranges: drop the parallel staging
                // and take the single-stream path from nothing.
                GadgetState.log("並列ダウンロードが使えないため、通常のダウンロードに切り替えます")
                stateFile.delete()
                modelPart.delete()
                return fetchModelSingle(modelPart, 0L, control, onProgress, onDetail)
            }
            if (problem != null) return problem
            return if (DownloadSegments.complete(segments, doneCounts)) {
                stateFile.delete()
                onProgress(100)
                null
            } else {
                "ダウンロードに失敗しました（途中で止まりました）"
            }
        } finally {
            pool.shutdownNow()
        }
    }

    /**
     * A sidecar state written for a coarser segment plan (round 6:
     * the plan went from 4 segments to 8) doesn't parse against the
     * current plan. Convert it exactly (see
     * [DownloadSegments.remapDone]) and persist the converted
     * state, so an interrupted older download resumes where it was
     * — the staged file is preallocated to full length, so without
     * the state it would be mistaken for a complete download.
     */
    private fun legacyState(stateFile: File, segments: List<DownloadSegments.Segment>): LongArray? {
        val text = runCatching { stateFile.readText() }.getOrNull() ?: return null
        for (oldCount in listOf(4)) {
            if (oldCount == segments.size) continue
            val oldSegments = DownloadSegments.plan(MODEL_BYTES, oldCount)
            val oldDone = DownloadSegments.decodeState(text, oldSegments) ?: continue
            val remapped = DownloadSegments.remapDone(MODEL_BYTES, oldCount, oldDone, segments.size) ?: continue
            runCatching { stateFile.writeText(DownloadSegments.encodeState(remapped)) }
            return remapped
        }
        return null
    }

    /**
     * The adaptive connection gate (round 6, see
     * [DownloadSegments.adaptiveTarget]): workers report the bytes
     * they pull; every couple of seconds the aggregate rate per
     * running connection moves the target, and workers beyond the
     * target wait their turn (or pause at their next persist
     * point), so a slow link isn't split into starving pieces and a
     * fast one isn't held to the conservative start.
     */
    private class AdaptiveParallelism(private val segmentCount: Int) {
        @Volatile
        var target: Int = minOf(DownloadSegments.START_CONNECTIONS, segmentCount)
            private set

        private var windowStartMs = System.currentTimeMillis()
        private var windowBytes = 0L

        @Synchronized
        fun addBytes(n: Int) {
            windowBytes += n
        }

        /** Re-measure; called at workers' persist points, acts at most every [SAMPLE_MS]. */
        @Synchronized
        fun sample() {
            val now = System.currentTimeMillis()
            val elapsed = now - windowStartMs
            if (elapsed < SAMPLE_MS) return
            val perConnection = windowBytes * 1000.0 / elapsed / maxOf(1, target)
            target = DownloadSegments.adaptiveTarget(target, perConnection, segmentCount)
            windowStartMs = now
            windowBytes = 0
        }

        companion object {
            const val SAMPLE_MS = 2_000L
        }
    }

    /** Aggregate progress for the parallel fetch: percent + ETA over all segments, emitted from any segment thread. */
    private class ParallelProgress(
        private val done: LongArray,
        private val segments: List<DownloadSegments.Segment>,
        private val onProgress: (Int) -> Unit,
        private val onDetail: (String) -> Unit,
    ) {
        private val eta = DownloadEta(MODEL_BYTES)
        private var lastPct = -1
        private var lastDetail: String? = null

        @Synchronized
        fun emit(force: Boolean = false) {
            val total = DownloadSegments.totalDone(segments, done)
            val pct = (total * 100 / MODEL_BYTES).toInt().coerceIn(0, 100)
            if (force || pct != lastPct) {
                lastPct = pct
                onProgress(pct)
            }
            eta.sample(total, System.currentTimeMillis())?.let { d ->
                if (d != lastDetail) {
                    lastDetail = d
                    onDetail(d)
                }
            }
        }
    }

    /**
     * Fetch segment [index] of the parallel plan into its range of
     * [modelPart], resuming from the segment's done count. Null when
     * the segment is fully present (or the attempt simply ends —
     * the caller judges completeness), an error message on an HTTP
     * failure. Throws [DownloadCancelledException] on cancel and
     * [RangeRefusedException] when the host ignores the Range.
     */
    /** This segment's rank among the unfinished ones: how many lower segments are still incomplete. */
    private fun rankOf(segments: List<DownloadSegments.Segment>, done: LongArray, index: Int): Int =
        synchronized(done) { segments.indices.count { it < index && done[it] < segments[it].size } }

    /** True when the adaptive gate lets this segment pull now (its rank is within the target). */
    private fun isMyTurn(
        segments: List<DownloadSegments.Segment>,
        done: LongArray,
        index: Int,
        parallel: AdaptiveParallelism,
    ): Boolean = rankOf(segments, done, index) < parallel.target

    /** Wait until the adaptive gate lets this segment pull (round 6); throws on cancel. */
    private fun awaitTurn(
        segments: List<DownloadSegments.Segment>,
        done: LongArray,
        index: Int,
        parallel: AdaptiveParallelism,
        control: DownloadControl,
    ) {
        while (!isMyTurn(segments, done, index, parallel)) {
            if (control.isCancelled) throw DownloadCancelledException()
            Thread.sleep(200)
        }
    }

    private fun fetchSegment(
        modelPart: File,
        stateFile: File,
        segments: List<DownloadSegments.Segment>,
        done: LongArray,
        index: Int,
        control: DownloadControl,
        progress: ParallelProgress,
        parallel: AdaptiveParallelism,
    ): String? {
        val segment = segments[index]
        while (true) {
            awaitTurn(segments, done, index, parallel, control)
            val have = synchronized(done) { done[index] }
            if (have >= segment.size) return null
            if (control.isCancelled) throw DownloadCancelledException()
            val req = Request.Builder().url(MODEL_URL)
                .header("User-Agent", "MuseEcho-JA (SenseVoice model download)")
                .header("Range", DownloadSegments.rangeHeader(segment, have))
                .build()
            val call = http.newCall(req)
            control.attach(call)
            try {
                call.execute().use { resp ->
                    when {
                        resp.code == 200 -> throw RangeRefusedException()
                        !DownloadResume.appends(resp.code) ->
                            return "ダウンロードに失敗しました（HTTP ${resp.code}）"
                        else -> {
                            val body = resp.body ?: return "ダウンロードに失敗しました（応答が空でした）"
                            java.io.RandomAccessFile(modelPart, "rw").use { raf ->
                                raf.seek(segment.start + have)
                                body.byteStream().use { input ->
                                    val buf = ByteArray(64 * 1024)
                                    var lastPersist = have
                                    while (true) {
                                        if (control.isCancelled) throw DownloadCancelledException()
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        raf.write(buf, 0, n)
                                        val nowDone = synchronized(done) {
                                            done[index] += n
                                            done[index]
                                        }
                                        parallel.addBytes(n)
                                        if (nowDone - lastPersist >= 1024 * 1024) {
                                            lastPersist = nowDone
                                            persistState(stateFile, segments, done)
                                            parallel.sample()
                                            // Stood down by the adaptive
                                            // gate (round 6): close this
                                            // response here and resume
                                            // from the persisted count
                                            // when it's this segment's
                                            // turn again.
                                            if (!isMyTurn(segments, done, index, parallel)) break
                                        }
                                        progress.emit()
                                    }
                                }
                            }
                            persistState(stateFile, segments, done)
                        }
                    }
                }
            } catch (e: DownloadCancelledException) {
                persistState(stateFile, segments, done)
                throw e
            } catch (e: RangeRefusedException) {
                throw e
            } catch (e: Exception) {
                persistState(stateFile, segments, done)
                if (control.isCancelled) throw DownloadCancelledException()
                return "ダウンロードに失敗しました： ${e.message ?: "通信エラー"}"
            } finally {
                control.detach(call)
            }
            // The stream ended; loop to resume the segment's rest
            // (a short read is a dropped connection, not an error),
            // unless it is complete — the while condition decides.
            // A pass that moved nothing means the host is feeding
            // empty bodies: stop instead of spinning.
            if (synchronized(done) { done[index] } == have) {
                return "ダウンロードに失敗しました（応答が空でした）"
            }
        }
    }

    /** Persist the parallel progress sidecar (best-effort: losing it costs a re-fetch, never correctness). */
    private fun persistState(stateFile: File, segments: List<DownloadSegments.Segment>, done: LongArray) {
        val snapshot = synchronized(done) { done.copyOf() }
        runCatching { stateFile.writeText(DownloadSegments.encodeState(snapshot)) }
    }

    /**
     * The pre-parallel single-stream resumable fetch, kept as the
     * fallback for hosts that refuse ranged requests (see
     * [fetchModel]). [existing] is the staged prefix length.
     */
    private fun fetchModelSingle(modelPart: File, existing: Long, control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit): String? {
        if (existing >= MODEL_BYTES) {
            onProgress(100)
            return null
        }
        val req = Request.Builder().url(MODEL_URL)
            .header("User-Agent", "MuseEcho-JA (SenseVoice model download)")
            .apply { DownloadResume.rangeHeader(existing)?.let { header("Range", it) } }
            .build()
        val call = http.newCall(req)
        control.attach(call)
        try {
            call.execute().use { resp ->
                when {
                    // The kept file already is the whole model (a
                    // previous attempt downloaded it but didn't
                    // get to install).
                    resp.code == 416 && existing > 0L -> onProgress(100)
                    !resp.isSuccessful -> return "ダウンロードに失敗しました（HTTP ${resp.code}）"
                    else -> {
                        val body = resp.body ?: return "ダウンロードに失敗しました（応答が空でした）"
                        val append = existing > 0L && DownloadResume.appends(resp.code)
                        val eta = DownloadEta(MODEL_BYTES)
                        var lastDetail: String? = null
                        body.byteStream().use { input ->
                            java.io.FileOutputStream(modelPart, append).use { out ->
                                val buf = ByteArray(64 * 1024)
                                var doneBytes = if (append) existing else 0L
                                var lastPct = -1
                                while (true) {
                                    if (control.isCancelled) throw DownloadCancelledException()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    doneBytes += n
                                    val pct = (doneBytes * 100 / MODEL_BYTES).toInt().coerceIn(0, 100)
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        onProgress(pct)
                                    }
                                    eta.sample(doneBytes, System.currentTimeMillis())?.let { d ->
                                        if (d != lastDetail) {
                                            lastDetail = d
                                            onDetail(d)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            control.detach(call)
        }
        return null
    }

    /** Fetch [url] into [target] in one go (no resume); null on success, else the error message. */
    private fun fetchWhole(target: File, url: String, control: DownloadControl): String? {
        val req = Request.Builder().url(url)
            .header("User-Agent", "MuseEcho-JA (SenseVoice model download)")
            .build()
        val call = http.newCall(req)
        control.attach(call)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) return "ダウンロードに失敗しました（HTTP ${resp.code}）"
                val body = resp.body ?: return "ダウンロードに失敗しました（応答が空でした）"
                body.byteStream().use { input ->
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (control.isCancelled) throw DownloadCancelledException()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
            }
        } finally {
            control.detach(call)
        }
        return null
    }

    /** Rename [from] onto [to], falling back to a copy across volumes. */
    private fun moveInto(from: File, to: File) {
        if (from.renameTo(to)) return
        from.copyTo(to, overwrite = true)
        from.delete()
    }

    /** Lowercase hex SHA-256 of [file], streamed so big files never sit in memory. */
    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

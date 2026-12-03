package com.rusty.museecho.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.rusty.museecho.BuildConfig
import com.rusty.museecho.integrations.InstallResultReceiver
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Release-tag comparison for the GitHub auto-update. Release tags are
 * "yyyyMMdd-HHmm", so for two valid tags a plain string comparison is also
 * the chronological one.
 */
object ReleaseTag {
    private val PATTERN = Regex("""\d{8}-\d{4}""")

    fun isTag(s: String): Boolean = PATTERN.matches(s.trim())

    /**
     * True when [latest] is a release tag newer than [current]. A [current]
     * that is not a tag at all ("dev", or a build from before the tag was
     * embedded) counts as older than any real tag, so those builds are
     * offered the update once.
     */
    fun isNewer(latest: String, current: String): Boolean {
        val l = latest.trim()
        if (!isTag(l)) return false
        val c = current.trim()
        if (!isTag(c)) return true
        return l > c
    }
}

/** A newer release on GitHub: its tag and the direct APK download URL. */
data class GithubRelease(val tag: String, val apkUrl: String)

/** The outcome of an explicit update check, for the manual "更新を確認" in Setup. */
sealed interface GithubCheck {
    data class Available(val release: GithubRelease) : GithubCheck
    data class UpToDate(val latestTag: String?) : GithubCheck
    data class Failed(val message: String) : GithubCheck
}

/**
 * The release tag the user chose never to be prompted about again
 * ("この版は表示しない"). Persisted, unlike the per-session "あとで"; a
 * newer tag still prompts.
 */
object UpdateSkip {
    private const val KEY = "github_update_skipped_tag"

    fun skippedTag(context: Context): String? =
        context.getSharedPreferences("museecho", Context.MODE_PRIVATE).getString(KEY, null)

    fun skip(context: Context, tag: String) {
        context.getSharedPreferences("museecho", Context.MODE_PRIVATE).edit().putString(KEY, tag).apply()
    }
}

/**
 * The last update check's ETag and parsed result, persisted so the next
 * check can ask conditionally (round-3 lightweighting): GitHub answers
 * an unchanged "latest release" with a tiny 304 instead of the full
 * JSON body, and a 304 doesn't count against the API rate limit the
 * plain request does. The cached entry is only ever written from a
 * definitive 200 outcome (a release found, or "already latest"), so a
 * 304 can always be decided from it — see [outcomeFor].
 */
object UpdateETagCache {
    private const val KEY_ETAG = "github_update_etag"
    private const val KEY_TAG = "github_update_cached_tag"
    private const val KEY_URL = "github_update_cached_url"

    /** A cached check outcome: the latest tag, and its APK URL when it was newer than the then-running build. */
    data class Entry(val tag: String, val apkUrl: String?)

    /** What a 304 (not modified) answer means for this check. */
    sealed interface Decision {
        data class UpToDate(val tag: String) : Decision
        data class Available(val release: GithubRelease) : Decision

        /** The cache can't decide (nothing cached, or a newer tag whose URL was never stored): ask again unconditionally. */
        data object Refetch : Decision
    }

    fun outcomeFor(entry: Entry?, currentTag: String): Decision {
        if (entry == null) return Decision.Refetch
        if (!ReleaseTag.isNewer(entry.tag, currentTag)) return Decision.UpToDate(entry.tag)
        val url = entry.apkUrl ?: return Decision.Refetch
        return Decision.Available(GithubRelease(entry.tag, url))
    }

    fun etag(context: Context): String? =
        context.getSharedPreferences("museecho", Context.MODE_PRIVATE).getString(KEY_ETAG, null)

    fun entry(context: Context): Entry? {
        val prefs = context.getSharedPreferences("museecho", Context.MODE_PRIVATE)
        val tag = prefs.getString(KEY_TAG, null) ?: return null
        return Entry(tag, prefs.getString(KEY_URL, null))
    }

    fun save(context: Context, etag: String?, entry: Entry) {
        context.getSharedPreferences("museecho", Context.MODE_PRIVATE).edit().apply {
            if (etag != null) putString(KEY_ETAG, etag) else remove(KEY_ETAG)
            putString(KEY_TAG, entry.tag)
            if (entry.apkUrl != null) putString(KEY_URL, entry.apkUrl) else remove(KEY_URL)
        }.apply()
    }
}

/**
 * The GitHub auto-update for this fork (the upstream echo-hub update flow in
 * Hub.kt is separate and untouched). Checks yyoossk/muse-echo-ja's latest
 * release, downloads MuseEcho-JA.apk from it and hands the file to Android's
 * PackageInstaller, exactly like the hub flow does. Every failure is silent:
 * offline or rate-limited just means no prompt.
 */
class GithubUpdater(private val context: Context) {
    // Round-6 lightweighting: the client now derives from the
    // app's shared pool (see SharedHttp) — same timeouts, same
    // update behaviour, only the pool/dispatcher are shared.
    private val http = com.rusty.museecho.gadget.SharedHttp.client(connectSeconds = 10, readSeconds = 60)

    /** The newer release, or null when up to date / unreachable / unparsable. */
    suspend fun check(currentTag: String = BuildConfig.BUILD_TAG): GithubRelease? =
        (checkDetailed(currentTag) as? GithubCheck.Available)?.release

    /**
     * The same check as [check], but telling the outcomes apart — the manual
     * check in Setup wants to say "最新版です" or why it failed, where the
     * automatic gate stays silent either way.
     */
    suspend fun checkDetailed(currentTag: String = BuildConfig.BUILD_TAG): GithubCheck =
        checkDetailed(currentTag, conditional = true)

    private suspend fun checkDetailed(currentTag: String, conditional: Boolean): GithubCheck = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/yyoossk/muse-echo-ja/releases/latest")
                .header("User-Agent", "MuseEcho-JA/${BuildConfig.VERSION_NAME} (auto-update check)")
                .header("Accept", "application/vnd.github+json")
                .apply {
                    // Conditional request (round-3 lightweighting): with
                    // the stored ETag, an unchanged latest release is a
                    // 304 with no body to download or parse.
                    if (conditional) UpdateETagCache.etag(context)?.let { header("If-None-Match", it) }
                }
                .build()
            http.newCall(req).execute().use { resp ->
                // The check reached GitHub: warm its DNS for the next
                // check (round-11 lightweighting, see HostWarmer),
                // mirroring what the weather loop does after a fetch.
                com.rusty.museecho.gadget.HostWarmer.warmUpdateHost()
                if (resp.code == 304) {
                    return@use when (val d = UpdateETagCache.outcomeFor(UpdateETagCache.entry(context), currentTag)) {
                        is UpdateETagCache.Decision.UpToDate -> GithubCheck.UpToDate(d.tag)
                        is UpdateETagCache.Decision.Available -> GithubCheck.Available(d.release)
                        UpdateETagCache.Decision.Refetch ->
                            // The cache can't decide this one; ask again
                            // plainly (once — an unconditional 304 makes
                            // no sense, so it lands here as a failure).
                            if (conditional) return@withContext checkDetailed(currentTag, conditional = false)
                            else GithubCheck.Failed("更新を確認できませんでした（HTTP 304）")
                    }
                }
                if (!resp.isSuccessful) return@use GithubCheck.Failed("更新を確認できませんでした（HTTP ${resp.code}）")
                val etag = resp.header("ETag")
                val root = Json.parseToJsonElement(resp.body!!.string()) as? JsonObject
                    ?: return@use GithubCheck.Failed("更新情報を読み取れませんでした")
                val tag = (root["tag_name"] as? JsonPrimitive)?.content
                    ?: return@use GithubCheck.Failed("更新情報を読み取れませんでした")
                if (!ReleaseTag.isNewer(tag, currentTag)) {
                    UpdateETagCache.save(context, etag, UpdateETagCache.Entry(tag, null))
                    return@use GithubCheck.UpToDate(tag)
                }
                val assets = root["assets"] as? JsonArray ?: return@use GithubCheck.Failed("リリースに APK が見つかりませんでした")
                val apk = assets.mapNotNull { it as? JsonObject }
                    .firstOrNull { (it["name"] as? JsonPrimitive)?.content == APK_ASSET }
                    ?: return@use GithubCheck.Failed("リリースに APK が見つかりませんでした")
                val url = (apk["browser_download_url"] as? JsonPrimitive)?.content
                    ?: return@use GithubCheck.Failed("リリースに APK が見つかりませんでした")
                UpdateETagCache.save(context, etag, UpdateETagCache.Entry(tag, url))
                GithubCheck.Available(GithubRelease(tag, url))
            }
        } catch (e: Exception) {
            GithubCheck.Failed("更新を確認できませんでした： ${e.message ?: "通信エラー"}")
        }
    }

    /** Download the release APK into the cache; throws on any failure. */
    suspend fun download(release: GithubRelease): File = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "github-update.apk")
        val req = Request.Builder().url(release.apkUrl)
            .header("User-Agent", "MuseEcho-JA/${BuildConfig.VERSION_NAME} (auto-update)")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body ?: error("応答が空でした")
            body.byteStream().use { input -> file.outputStream().use { input.copyTo(it) } }
        }
        if (file.length() == 0L) {
            file.delete()
            error("ダウンロードが空でした")
        }
        file
    }

    /** Whether Android currently lets this app start an install. */
    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** The system settings page where the user allows installs from this app. */
    fun installPermissionIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /** Hand the APK to Android's installer (its own confirmation appears). */
    fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setAppPackageName(context.packageName) }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("museecho-ja.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent = Intent(context, InstallResultReceiver::class.java)
            val pending = android.app.PendingIntent.getBroadcast(context, id, intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE)
            session.commit(pending.intentSender)
        }
    }

    companion object {
        const val APK_ASSET = "MuseEcho-JA.apk"
    }
}

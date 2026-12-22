package com.joeysretro.joey64.launcher.update

import com.joeysretro.joey64.Capped
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.platform.OnlineEnv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The in-app updater (plan, Phase 0b), built the way JoeyOS's is (JoeyOS data/AppUpdates.kt):
 * reads the joey64 repo's GitHub releases with no token and offers a newer signed APK. Installs go
 * through Android's own installer, which shows its confirmation and refuses an APK signed with
 * another key, so nothing installs silently.
 *
 * Debug builds read the feed from `files/dev_update_feed` when it exists (a base URL standing in
 * for `https://api.github.com/repos/JoeysRetroHandhelds/joey64`), to test against releases served
 * from the PC while the repo is private.
 */
object AppUpdates {
    private const val TAG = "Joey64Update"
    const val DIR = "updates"
    private const val PREFS = "app_updates"
    private const val KEY_LAST_CHECK = "last_check"
    private const val KEY_SKIPPED = "skipped_version"
    private const val KEY_TESTING = "testing_builds"
    private const val KEY_SEEN = "seen_version"
    private const val KEY_NOTES = "notes_"
    // On every fresh start, then every 15 minutes while the library is showing (GitHub allows 60
    // unauthenticated checks an hour). A failed check doesn't count: it's tried again after 1 minute, then
    // 2, 4, 8 and from then on every 15 (1,231-game test 2026-11-11: with the repo private every check
    // 404s, and a try every minute is the whole hourly allowance).
    private const val INTERVAL_MS = 15 * 60 * 1000L
    private const val RETRY_MS = 60 * 1000L
    @Volatile private var checkedThisRun = false
    @Volatile private var failedInARow = 0
    @Volatile private var lastFailAt = 0L

    private fun prefs(env: OnlineEnv) = env.kv(PREFS)

    fun installedVersion(env: OnlineEnv): String = env.update.installed

    fun installedCode(env: OnlineEnv): Long = env.update.installedCode

    /** The version Later was chosen for: the automatic check doesn't offer it again; a newer one still is. */
    fun skipped(env: OnlineEnv): String? = prefs(env).getString(KEY_SKIPPED, null)
    fun skip(env: OnlineEnv, version: String) = prefs(env).edit().putString(KEY_SKIPPED, version).apply()

    /** Testing builds, switched on or off per device by seven taps on the version (Settings › About). */
    fun testing(env: OnlineEnv): Boolean = prefs(env).getBoolean(KEY_TESTING, false)
    fun setTesting(env: OnlineEnv, on: Boolean) {
        prefs(env).edit().putBoolean(KEY_TESTING, on).apply()
        JLog.i(TAG, "testing builds ${if (on) "on" else "off"}")
    }

    /** When the last check that reached the feed ran (ms since 1970), or 0. */
    fun lastCheck(env: OnlineEnv): Long = prefs(env).getLong(KEY_LAST_CHECK, 0L)

    fun checkDue(env: OnlineEnv): Boolean {
        val now = System.currentTimeMillis()
        if (failedInARow > 0 && now - lastFailAt < retryWait(failedInARow)) return false
        return !checkedThisRun || now - lastCheck(env) > INTERVAL_MS
    }

    /** How long to wait after [failed] failures in a row: 1, 2, 4, 8 minutes, then 15. */
    fun retryWait(failed: Int): Long = minOf(RETRY_MS shl (failed - 1).coerceIn(0, 4), INTERVAL_MS)

    private fun failed(): Check {
        failedInARow++
        lastFailAt = System.currentTimeMillis()
        return Check.Failed
    }

    /**
     * Once per start: the version this device last ran, so the library can say "Updated" when it
     * changed. Null on the first run ever and when nothing changed.
     */
    fun justUpdated(env: OnlineEnv): String? {
        val now = installedVersion(env)
        val seen = prefs(env).getString(KEY_SEEN, null)
        if (seen == now) return null
        prefs(env).edit().putString(KEY_SEEN, now).apply()
        return if (seen != null && Releases.compare(now, seen) > 0) now else null
    }

    /** What's new in [version], kept from its release when it was downloaded. */
    fun notes(env: OnlineEnv, version: String): String? =
        prefs(env).getString(KEY_NOTES + version, null)?.let(ReleaseNotes::plain)   // kept before 2026-11-15 as Markdown

    /** The target's feed (Android: upstream; Linux: the fork), or a debug build's files/dev_update_feed stand-in. */
    internal fun feed(env: OnlineEnv): String {
        if (env.build.debug) {
            val dev = File(env.files, "dev_update_feed")
            if (dev.exists()) return dev.readText().trim().trimEnd('/')
        }
        return env.update.feed
    }

    sealed interface Check {
        data class Newer(val release: Releases.Release) : Check
        data object UpToDate : Check
        data object Failed : Check
    }

    /** An unreadable feed must not reset the retry counter or advance the last successful check. */
    internal fun checkedRelease(json: String, installed: String, testing: Boolean,
                                  asset: Regex = Releases.APK_ASSET,
                                  recordSuccess: () -> Unit): Releases.Release? {
        val release = Releases.newer(json, installed, testing, asset)
        recordSuccess()
        return release
    }

    suspend fun check(env: OnlineEnv): Check = withContext(Dispatchers.IO) {
        val testing = testing(env)
        val url = feed(env) + if (testing) "/releases?per_page=20" else "/releases/latest"
        val json = try { get(url) } catch (e: IOException) {
            JLog.w(TAG, "check failed: ${e.message}"); return@withContext failed()
        }
        val installed = installedVersion(env)
        val release = try {
            checkedRelease(json, installed, testing, asset = env.update.assetPattern) {
                checkedThisRun = true
                failedInARow = 0
                prefs(env).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
            }
        } catch (e: org.json.JSONException) {
            JLog.w(TAG, "check: unreadable answer: ${e.message}"); return@withContext failed()
        }
        if (release == null) {
            JLog.i(TAG, "check: up to date ($installed, testing builds ${if (testing) "on" else "off"})")
            Check.UpToDate
        } else {
            JLog.i(TAG, "check: ${release.version} available (installed $installed, ${release.bytes} bytes)")
            Check.Newer(release)
        }
    }

    /**
     * Downloads [release] to `cache/updates/` under a temporary name, checking its size and that it
     * is Joey64, and returns the APK. [onBytes] is called as it comes in. Throws on failure, with the
     * part file removed; cancelling the coroutine stops it.
     */
    suspend fun download(env: OnlineEnv, release: Releases.Release, onBytes: (Long) -> Unit): File = withContext(Dispatchers.IO) {
        // Notify-only targets (Linux) never download (item 12 section 8).
        if (!env.update.canInstall) throw IOException("this build only tells you about updates")
        val dir = File(env.cache, DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }  // older downloads
        val target = File(dir, "Joey64-${release.version}.apk")
        // Its own name each run: a run cancelled while it waited on the network removes its part file once it wakes, and
        // that was the next run's when they shared a name (Cancel, then Update again; code audit 3, p3 L4).
        val part = File(dir, "${target.name}.${System.nanoTime()}.part")
        try {
            val conn = open(release.url, "application/octet-stream")
            val sha = java.security.MessageDigest.getInstance("SHA-256")
            try {
                if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
                var written = 0L
                conn.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var lastReport = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            sha.update(buf, 0, n)
                            written += n
                            if (written - lastReport >= 256 * 1024) { lastReport = written; onBytes(written) }
                        }
                    }
                }
                onBytes(written)
                if (release.bytes > 0 && written != release.bytes) throw IOException("expected ${release.bytes} bytes, got $written")
                // GitHub gives each asset's SHA-256 (its "digest"): checked when the release has one (code audit 3, p3 L5).
                release.sha256?.let { want ->
                    val got = sha.digest().joinToString("") { "%02x".format(it) }
                    if (got != want) throw IOException("SHA-256 $got, the release says $want")
                }
            } finally { conn.disconnect() }
            if (!env.update.verifyDownload(part)) throw IOException("not a Joey64 APK")
            if (!part.renameTo(target)) throw IOException("can't rename the download")
            prefs(env).edit().putString(KEY_NOTES + release.version, release.notes).apply()
            JLog.i(TAG, "downloaded ${release.version} (${target.length()} bytes)")
            target
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    /** Whether this build can install an update itself (Android yes, Linux notify-only). */
    fun canInstall(env: OnlineEnv): Boolean = env.update.canInstall

    private fun open(url: String, accept: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true  // release assets redirect to GitHub's storage host
            setRequestProperty("Accept", accept)
            // GitHub's API refuses a request without a User-Agent.
            setRequestProperty("User-Agent", "Joey64/" + (com.joeysretro.joey64.platform.Online.env?.build?.versionName ?: "0"))
        }

    private fun get(url: String): String {
        val conn = open(url, "application/vnd.github+json")
        try {
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode} from $url")
            // 20 releases with their notes, a few KB each: capped as any reply (code audit 3, p3 L10).
            return conn.inputStream.use { Capped.text(it, 4 * Capped.MB, "The release list") }
        } finally { conn.disconnect() }
    }
}

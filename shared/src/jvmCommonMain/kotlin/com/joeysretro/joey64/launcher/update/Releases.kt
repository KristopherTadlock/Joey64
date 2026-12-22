package com.joeysretro.joey64.launcher.update

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reading GitHub's release list (plan, Phase 0b). Pure, so it's unit-tested: which release is
 * offered for a given installed version and testing-builds setting.
 *
 * A release offers an APK asset named `Joey64-<version>.apk` (a leading `v` is allowed). Public
 * builds have three numbers ("0.2.0"); testing builds have a fourth ("0.2.0.1") and are published
 * as GitHub pre-releases.
 */
object Releases {
    /** Android's asset: the signed APK. */
    val APK_ASSET = Regex("""Joey64-v?(\d+(?:\.\d+)*)\.apk""", RegexOption.IGNORE_CASE)
    /** Linux's asset (item 12 section 8): the aarch64 tarball, either compression; "0.2.18-linux1" is the fork's version. */
    val LINUX_ASSET = Regex("""joey64-v?(\d+(?:\.\d+)*(?:-linux\d+)?)-linux-aarch64\.tar\.(?:zst|gz)""", RegexOption.IGNORE_CASE)
    private val ASSET get() = APK_ASSET
    /** An asset's `digest` (GitHub since 2025; older uploads have none). */
    private val DIGEST = Regex("sha256:([0-9a-fA-F]{64})")

    data class Release(
        val version: String,
        val notes: String,
        val url: String,
        val bytes: Long,
        /** The APK's SHA-256 in lower-case hex, from the asset's digest; null when it has none. */
        val sha256: String? = null,
    ) {
        /** A testing build: a fourth version number. */
        val testing: Boolean get() = isTesting(version)
    }

    fun isTesting(version: String) = version.split('.').size >= 4

    /** The APK in one release object, or null when it has none. */
    fun parse(release: JSONObject, asset: Regex = APK_ASSET): Release? = parse(release, allowTesting = true, asset = asset)

    private fun parse(release: JSONObject, allowTesting: Boolean, asset: Regex = APK_ASSET): Release? {
        if (!allowTesting && release.optBoolean("prerelease")) return null
        if (release.optBoolean("draft")) return null
        val assets = release.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val v = asset.matchEntire(a.optString("name"))?.groupValues?.get(1) ?: continue
            // A public release can also carry a testing APK. Keep looking for the public asset.
            if (!allowTesting && isTesting(v)) continue
            val url = a.optString("browser_download_url").ifEmpty { continue }
            return Release(v, ReleaseNotes.plain(release.optString("body")), url, a.optLong("size"),
                DIGEST.matchEntire(a.optString("digest"))?.groupValues?.get(1)?.lowercase())
        }
        return null
    }

    /**
     * The release to offer, or null when [installed] is the newest.
     * [json] is `releases/latest` (one object) for public builds, or `releases?per_page=20` (a list)
     * with testing builds on, where the newest of them counts, pre-release or not.
     */
    fun newer(json: String, installed: String, testing: Boolean, asset: Regex = APK_ASSET): Release? {
        val newest = if (!testing) parse(JSONObject(json), allowTesting = false, asset = asset) else {
            val all = JSONArray(json)
            (0 until all.length()).mapNotNull { all.optJSONObject(it)?.let { o -> parse(o, asset) } }
                .maxWithOrNull { a, b -> compare(a.version, b.version) }
        } ?: return null
        return newest.takeIf { compare(it.version, installed) > 0 }
    }

    /**
     * Dotted-number compare: "0.2.10" > "0.2.9", "0.2.0.1" > "0.2.0", "0.3" > "0.2.99". The Linux
     * build's revision counts last: "0.2.18-linux2" > "0.2.18-linux1" > "0.2.18".
     */
    fun compare(a: String, b: String): Int {
        val pa = a.substringBefore(LINUX_REVISION).split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.substringBefore(LINUX_REVISION).split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        fun revision(v: String) = v.substringAfter(LINUX_REVISION, "0").toIntOrNull() ?: 0
        return revision(a).compareTo(revision(b))
    }

    private const val LINUX_REVISION = "-linux"

    /** "28 MB", as the popups count. */
    fun megabytes(bytes: Long): Long = (bytes + 512 * 1024) / (1024 * 1024)
}

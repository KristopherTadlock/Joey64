package com.joeysretro.joey64.platform

/**
 * Seam 14: what the build stamped in. :shared is single-variant while :app has
 * debug/release/play, so the shell injects these values. The ScreenScraper
 * developer login is not here: it is a credential the shell passes separately,
 * not a value baked into shared code.
 */
data class BuildInfo(
    val debug: Boolean,
    val play: Boolean,
    val versionName: String,
    val gitCommit: String,
    val gitDirty: Boolean,
    val buildTime: Long,
    val translations: List<String>,
) {
    companion object
}

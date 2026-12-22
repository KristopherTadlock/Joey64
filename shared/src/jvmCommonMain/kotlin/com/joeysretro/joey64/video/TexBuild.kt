package com.joeysretro.joey64.video

import java.io.File

/**
 * The core's `joey64_texpack_build` (texture packs): a PNG pack made into its
 * .hts with no game loaded. Only the conversion helper calls it, in its own
 * process (:texconv on Android, --texconv on Linux), so the core is never
 * opened twice in one process with a game. Host side: cpp/texpack_build.cpp.
 * The host library is loaded by [load] (Android by bare name, Linux by path).
 */
object TexBuild {
    @Volatile private var loaded = false

    /** Load the host library: [path] null = by bare name (Android), else the full path (Linux). */
    @Synchronized fun load(path: String?) {
        if (loaded) return
        if (path == null) System.loadLibrary("joey64host") else System.load(path)
        loaded = true
    }
    val isLoaded get() = loaded

    /** Called by the core once per texture added (the count so far), on the building thread; it may hold that thread. */
    fun interface Listener { fun onTexture(n: Int) }

    /** -1: the core has no build call (an older core), -2: the core can't be opened; else the textures made (0: none). */
    @JvmStatic external fun build(corePath: String, dir: String, rom: String, listener: Listener): Int

    @JvmStatic external fun supported(corePath: String): Boolean

    /** A .htc made into a .hts ([out]) by joey64_texpack_htc; [listener] gets the KB read. -1/-2 as [build]. */
    @JvmStatic external fun htc(corePath: String, htc: String, out: String, listener: Listener): Int

    /** A made .hts written again as [out] with LZ4 entries by joey64_texpack_repack. -1/-2 as [build]. */
    @JvmStatic external fun repack(corePath: String, hts: String, out: String, listener: Listener): Int

    /** The bundled core among [candidates] (first that exists, else the first). */
    fun corePath(candidates: List<File>): String =
        candidates.firstOrNull { it.exists() }?.path ?: candidates.first().path
}

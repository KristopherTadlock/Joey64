package com.joeysretro.joey64.game

import com.joeysretro.joey64.host.GameHost

/**
 * Item 9 section 5: core options through one gate. Before start() options
 * go through setOption; after it only setOptionsLive, because the option
 * map "has no lock and fast-forward writes it too, so never setOption
 * while a game runs" (CLAUDE.md). The upscale cap and the dev opts
 * precedence live here too.
 */
class CoreOptions(
    private val host: GameHost,
    /** parallel-RDP upscaling cap for this GPU (GpuRules.effectiveUpscale via the shell); null: no cap. */
    private val upscaleCap: (Int) -> Int? = { null },
    private val log: (String) -> Unit = {},
) {
    var started = false
        private set

    fun markStarted() { started = true }

    /** MainActivity.capUpscaling: cap the parallel-RDP Resolution at what this GPU's storage range allows. */
    fun capUpscaling(key: String, value: String): String {
        if (key != UPSCALE_KEY) return value
        val f = value.removeSuffix("x").toIntOrNull() ?: return value
        val top = upscaleCap(f) ?: return value
        if (f <= top) return value
        log("parallel-RDP upscaling $value capped at ${top}x")
        return "${top}x"
    }

    /** One option before start, or live after it. Returns false when refused. */
    fun set(key: String, value: String): Boolean {
        val v = capUpscaling(key, value)
        return if (started) {
            host.setOptionsLive(arrayOf(key), arrayOf(v)); true
        } else {
            host.setOption(key, v); true
        }
    }

    /** A settings table (VideoApply/EmuApply coreOptions); dev opts keys win and are skipped. */
    fun setAll(options: Map<String, String>, devOpts: String? = null, native1x: Boolean = false) {
        for ((k, v) in options) {
            if (devOpts?.contains("$k=") == true) continue
            set(k, if (native1x && k == UPSCALE_KEY) "1x" else v)
        }
    }

    /** Dev `--es opts "key=value,key=value"`, applied last so it wins; returns the pairs it set. */
    fun setDevOpts(devOpts: String?): List<Pair<String, String>> {
        val set = ArrayList<Pair<String, String>>()
        devOpts?.split(',')?.forEach { kv ->
            val parts = kv.split('=', limit = 2).takeIf { it.size == 2 } ?: return@forEach
            val k = parts[0].trim(); val v = parts[1].trim()
            set(k, v)
            set += k to capUpscaling(k, v)
        }
        return set
    }

    companion object {
        const val UPSCALE_KEY = "mupen64plus-parallel-rdp-upscaling"
        val UPSCALES = listOf("1x", "2x", "4x", "8x")
    }
}

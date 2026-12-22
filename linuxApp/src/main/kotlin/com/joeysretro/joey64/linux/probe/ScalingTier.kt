package com.joeysretro.joey64.linux.probe

import org.json.JSONObject
import java.io.File

/** Item 14 section 7 (D12): three tiers, never a refusal, never a different feature set. */
enum class Tier(val wire: String) {
    CONSTRAINED("constrained"), STANDARD("standard"), ROOMY("roomy");
    companion object {
        fun of(wire: String?): Tier? = entries.firstOrNull { it.wire == wire?.lowercase() }
    }
}

data class TierChoice(val tier: Tier, val reasons: List<String>) {
    override fun toString(): String = "${tier.wire} (${reasons.joinToString("; ")})"
}

object ScalingTier {
    const val CONSTRAINED_BELOW_BYTES = 1536L * 1024 * 1024 // 1.5 GiB
    const val ROOMY_FROM_BYTES = 4L * 1024 * 1024 * 1024

    /**
     * Pure choice from probed facts. The ARC-S (1 GB) is constrained and the
     * ARC-D (2 GB) standard, with or without Vulkan: memory decides both,
     * and Vulkan alone does not lift a 2 GB device to roomy.
     */
    fun choose(
        memTotalBytes: Long,
        glesMajor: Int = 0,
        glesMinor: Int = 0,
        vulkanDisplay: Boolean = false,
        panelWidth: Int = 0,
        panelHeight: Int = 0,
        override: Tier? = null,
    ): TierChoice {
        if (override != null) return TierChoice(override, listOf("override ${override.wire}"))
        val reasons = mutableListOf<String>()
        val mib = memTotalBytes / (1024 * 1024)
        if (memTotalBytes in 1 until CONSTRAINED_BELOW_BYTES) {
            reasons += "MemTotal $mib MiB < 1.5 GiB"
            return TierChoice(Tier.CONSTRAINED, reasons)
        }
        val glesKnown = glesMajor > 0
        val glesBelow31 = glesKnown && (glesMajor < 3 || (glesMajor == 3 && glesMinor < 1))
        if (glesBelow31 && !vulkanDisplay) {
            reasons += "GLES $glesMajor.$glesMinor below 3.1 with no Vulkan"
            return TierChoice(Tier.CONSTRAINED, reasons)
        }
        if (memTotalBytes >= ROOMY_FROM_BYTES &&
            (vulkanDisplay || panelWidth.toLong() * panelHeight > 1280L * 720)) {
            reasons += "MemTotal $mib MiB >= 4 GiB"
            reasons += if (vulkanDisplay) "Vulkan with VK_KHR_display"
                else "panel ${panelWidth}x$panelHeight over 1280x720"
            return TierChoice(Tier.ROOMY, reasons)
        }
        reasons += if (memTotalBytes > 0) "MemTotal $mib MiB" else "MemTotal unknown"
        return TierChoice(Tier.STANDARD, reasons)
    }

    /** linux.json's folder: $JOEY64_HOME, else $XDG_CONFIG_HOME/joey64, else ~/.config/joey64. */
    fun configDir(env: Map<String, String> = System.getenv()): File = when {
        !env["JOEY64_HOME"].isNullOrBlank() -> File(env["JOEY64_HOME"])
        !env["XDG_CONFIG_HOME"].isNullOrBlank() -> File(env["XDG_CONFIG_HOME"], "joey64")
        else -> File(env["HOME"] ?: System.getProperty("user.home"), ".config/joey64")
    }

    /**
     * The override: JOEY64_TIER (a firmware or a test) wins, else linux.json
     * {"tier": "constrained"|"standard"|"roomy"|null} in the config folder.
     * Android never reads or writes linux.json, so D7's identical-data rule holds.
     */
    fun override(env: Map<String, String> = System.getenv(), config: File = configDir(env)): Tier? {
        // The supervisor sets JOEY64_TIER to the effective tier plus
        // JOEY64_TIER_SOURCE: only env/file are overrides. "auto" is the
        // supervisor's MemTotal heap choice; the probe still chooses from
        // the full facts (GLES, Vulkan, panel), so it must not read the
        // heap tier back as an override.
        when (env["JOEY64_TIER_SOURCE"]) {
            "env", "file" -> return Tier.of(env["JOEY64_TIER"])
            "auto" -> return null
        }
        Tier.of(env["JOEY64_TIER"])?.let { return it }
        val file = File(config, "linux.json")
        if (!file.isFile) return null
        return runCatching {
            val json = JSONObject(file.readText())
            if (json.isNull("tier")) null else Tier.of(json.optString("tier"))
        }.getOrNull()
    }

    /** Heap tier from MemTotal alone: the supervisor needs it before the JVM starts. */
    fun heapTier(memTotalBytes: Long, override: Tier? = null): Tier = when {
        override != null -> override
        memTotalBytes in 1 until CONSTRAINED_BELOW_BYTES -> Tier.CONSTRAINED
        memTotalBytes >= ROOMY_FROM_BYTES -> Tier.ROOMY
        else -> Tier.STANDARD
    }
}

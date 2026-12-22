package com.joeysretro.joey64.game

import org.json.JSONObject

/** Debug-build switches (MainActivity's devString/devFlag extras); kept only in debug builds. */
data class DevStart(
    val env: String? = null,
    val opts: String? = null,
    val cheats: String? = null,
    val driver: String? = null,
    val renderer: String? = null,
    val rom: String? = null,
    val sharp: Boolean = false,
    val sharp2: Boolean = false,
    val nocap: Boolean = false,
    val warmbudget: String? = null,
    val ddcart: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        env?.let { put("env", it) }; opts?.let { put("opts", it) }; cheats?.let { put("cheats", it) }
        driver?.let { put("driver", it) }; renderer?.let { put("renderer", it) }; rom?.let { put("rom", it) }
        if (sharp) put("sharp", true); if (sharp2) put("sharp2", true); if (nocap) put("nocap", true)
        warmbudget?.let { put("warmbudget", it) }; ddcart?.let { put("ddcart", it) }
    }

    companion object {
        fun fromJson(o: JSONObject): DevStart = DevStart(
            env = o.optString("env").ifEmpty { null }, opts = o.optString("opts").ifEmpty { null },
            cheats = o.optString("cheats").ifEmpty { null }, driver = o.optString("driver").ifEmpty { null },
            renderer = o.optString("renderer").ifEmpty { null }, rom = o.optString("rom").ifEmpty { null },
            sharp = o.optBoolean("sharp"), sharp2 = o.optBoolean("sharp2"), nocap = o.optBoolean("nocap"),
            warmbudget = o.optString("warmbudget").ifEmpty { null },
            ddcart = o.optString("ddcart").ifEmpty { null },
        )
    }
}

/**
 * Item 9 section 3: one launch record for both platforms. One field per
 * MainActivity extra; the JSON keys are the Android extra names, so the
 * table below is the whole mapping and a reviewer can diff it against
 * MainActivity's constants. Item 3 writes this JSON into the Linux re-exec
 * state file; Android converts through GameLaunchIntents.
 *
 * Trust rule (MainActivity.fromJoey64 / carriedExtras): a launch that did
 * not come from Joey64 itself keeps only [rom] (and outside-start
 * semantics, which the shell derives); every trusted-only field is dropped
 * by [untrusted]. [trusted] is written by the process that makes the
 * launch and is false for a CLI launch (item 14).
 */
data class GameLaunch(
    val romPath: String? = null,
    val saveName: String? = null,
    val outsideStart: Boolean = false,
    /** "auto", "recovery" or "slot:<n>" (MainActivity STATE_*). */
    val loadState: String? = null,
    val casualState: Boolean = false,
    val wasHardcore: Boolean = false,
    val hardcorePlay: Boolean = false,
    val sourceUri: String? = null,
    val sourceName: String? = null,
    val title: String? = null,
    val md5: String? = null,
    val knownMd5: String? = null,
    val gameCode: String? = null,
    val stateRing: Boolean = false,
    val ddCart: String? = null,
    val isDisk: Boolean = false,
    val needsCart: String? = null,
    val netplayHost: String? = null,
    val netplayJoin: String? = null,
    val netplayName: String? = null,
    val netplayKeys: String? = null,
    val netplayKey: String? = null,
    val playNote: String? = null,
    /** Android only (D6: no driver trial on Linux). */
    val trialToken: String? = null,
    /** The ROM the user handed over (intent data URI on Android, a path on Linux); the one untrusted field. */
    val rom: String? = null,
    val dev: DevStart? = null,
    val trusted: Boolean = false,
) {
    /** This launch as an untrusted one: only [rom] survives. */
    fun untrusted(): GameLaunch = GameLaunch(rom = rom, trusted = false)

    /** Dev switches survive only in debug builds. */
    fun forBuild(debuggable: Boolean): GameLaunch = if (debuggable) this else copy(dev = null)

    fun toJson(): String = JSONObject().apply {
        put(KEY_TRUSTED, trusted)
        romPath?.let { put(EXTRA_ROM_PATH, it) }; saveName?.let { put(EXTRA_SAVE_NAME, it) }
        if (outsideStart) put(EXTRA_OUTSIDE_START, true)
        loadState?.let { put(EXTRA_LOAD_STATE, it) }
        if (casualState) put(EXTRA_CASUAL_STATE, true)
        if (wasHardcore) put(EXTRA_WAS_HARDCORE, true)
        if (hardcorePlay) put(EXTRA_HARDCORE_PLAY, true)
        sourceUri?.let { put(EXTRA_SOURCE_URI, it) }; sourceName?.let { put(EXTRA_SOURCE_NAME, it) }
        title?.let { put(EXTRA_TITLE, it) }; md5?.let { put(EXTRA_MD5, it) }
        knownMd5?.let { put(EXTRA_KNOWN_MD5, it) }; gameCode?.let { put(EXTRA_GAME_CODE, it) }
        if (stateRing) put(EXTRA_STATE_RING, true)
        ddCart?.let { put(EXTRA_DD_CART, it) }
        if (isDisk) put(EXTRA_IS_DISK, true)
        needsCart?.let { put(EXTRA_NEEDS_CART, it) }
        netplayHost?.let { put(EXTRA_NETPLAY_HOST, it) }; netplayJoin?.let { put(EXTRA_NETPLAY_JOIN, it) }
        netplayName?.let { put(EXTRA_NETPLAY_NAME, it) }; netplayKeys?.let { put(EXTRA_NETPLAY_KEYS, it) }
        netplayKey?.let { put(EXTRA_NETPLAY_KEY, it) }
        playNote?.let { put(EXTRA_PLAY_NOTE, it) }
        trialToken?.let { put(EXTRA_TRIAL_TOKEN, it) }
        rom?.let { put(KEY_ROM, it) }
        dev?.let { put(KEY_DEV, it.toJson()) }
    }.toString()

    companion object {
        const val EXTRA_ROM_PATH = "com.joeysretro.joey64.ROM_PATH"
        const val EXTRA_SAVE_NAME = "com.joeysretro.joey64.SAVE_NAME"
        const val EXTRA_OUTSIDE_START = "com.joeysretro.joey64.OUTSIDE_START"
        const val EXTRA_LOAD_STATE = "com.joeysretro.joey64.LOAD_STATE"
        const val EXTRA_CASUAL_STATE = "com.joeysretro.joey64.CASUAL_STATE"
        const val EXTRA_WAS_HARDCORE = "com.joeysretro.joey64.WAS_HARDCORE"
        const val EXTRA_HARDCORE_PLAY = "com.joeysretro.joey64.HARDCORE_PLAY"
        const val EXTRA_SOURCE_URI = "com.joeysretro.joey64.SOURCE_URI"
        const val EXTRA_SOURCE_NAME = "com.joeysretro.joey64.SOURCE_NAME"
        const val EXTRA_TITLE = "com.joeysretro.joey64.TITLE"
        const val EXTRA_MD5 = "com.joeysretro.joey64.MD5"
        const val EXTRA_GAME_CODE = "com.joeysretro.joey64.GAME_CODE"
        const val EXTRA_KNOWN_MD5 = "com.joeysretro.joey64.KNOWN_MD5"
        const val EXTRA_STATE_RING = "com.joeysretro.joey64.STATE_RING"
        const val EXTRA_DD_CART = "com.joeysretro.joey64.DD_CART"
        const val EXTRA_NETPLAY_HOST = "com.joeysretro.joey64.NETPLAY_HOST"
        const val EXTRA_NETPLAY_JOIN = "com.joeysretro.joey64.NETPLAY_JOIN"
        const val EXTRA_NETPLAY_NAME = "com.joeysretro.joey64.NETPLAY_NAME"
        const val EXTRA_NETPLAY_KEYS = "com.joeysretro.joey64.NETPLAY_KEYS"
        const val EXTRA_NETPLAY_KEY = "com.joeysretro.joey64.NETPLAY_KEY"
        const val EXTRA_PLAY_NOTE = "com.joeysretro.joey64.PLAY_NOTE"
        const val EXTRA_TRIAL_TOKEN = "com.joeysretro.joey64.TRIAL_TOKEN"
        const val EXTRA_IS_DISK = "com.joeysretro.joey64.launcher.IS_DISK"
        const val EXTRA_NEEDS_CART = "com.joeysretro.joey64.launcher.NEEDS_CART"

        const val STATE_AUTO = "auto"
        const val STATE_RECOVERY = "recovery"
        const val STATE_SLOT = "slot:"

        private const val KEY_TRUSTED = "trusted"
        private const val KEY_ROM = "rom"
        private const val KEY_DEV = "dev"

        /** Every extra only a trusted launch may carry (MainActivity LAUNCHER_EXTRAS, plus STATE_RING/TRIAL_TOKEN). */
        val TRUSTED_KEYS = listOf(
            EXTRA_ROM_PATH, EXTRA_SAVE_NAME, EXTRA_LOAD_STATE, EXTRA_SOURCE_URI, EXTRA_SOURCE_NAME,
            EXTRA_TITLE, EXTRA_MD5, EXTRA_GAME_CODE, EXTRA_KNOWN_MD5, EXTRA_DD_CART, EXTRA_NETPLAY_HOST,
            EXTRA_NETPLAY_JOIN, EXTRA_NETPLAY_NAME, EXTRA_NETPLAY_KEYS, EXTRA_NETPLAY_KEY, EXTRA_PLAY_NOTE,
            EXTRA_CASUAL_STATE, EXTRA_WAS_HARDCORE, EXTRA_HARDCORE_PLAY, EXTRA_OUTSIDE_START,
            EXTRA_IS_DISK, EXTRA_NEEDS_CART, EXTRA_STATE_RING, EXTRA_TRIAL_TOKEN,
        )

        fun fromJson(json: String, debuggable: Boolean = false): GameLaunch {
            val o = JSONObject(json)
            fun s(k: String) = if (o.has(k) && !o.isNull(k)) o.optString(k) else null
            val launch = GameLaunch(
                romPath = s(EXTRA_ROM_PATH), saveName = s(EXTRA_SAVE_NAME),
                outsideStart = o.optBoolean(EXTRA_OUTSIDE_START), loadState = s(EXTRA_LOAD_STATE),
                casualState = o.optBoolean(EXTRA_CASUAL_STATE), wasHardcore = o.optBoolean(EXTRA_WAS_HARDCORE),
                hardcorePlay = o.optBoolean(EXTRA_HARDCORE_PLAY), sourceUri = s(EXTRA_SOURCE_URI),
                sourceName = s(EXTRA_SOURCE_NAME), title = s(EXTRA_TITLE), md5 = s(EXTRA_MD5),
                knownMd5 = s(EXTRA_KNOWN_MD5), gameCode = s(EXTRA_GAME_CODE),
                stateRing = o.optBoolean(EXTRA_STATE_RING), ddCart = s(EXTRA_DD_CART),
                isDisk = o.optBoolean(EXTRA_IS_DISK), needsCart = s(EXTRA_NEEDS_CART),
                netplayHost = s(EXTRA_NETPLAY_HOST), netplayJoin = s(EXTRA_NETPLAY_JOIN),
                netplayName = s(EXTRA_NETPLAY_NAME), netplayKeys = s(EXTRA_NETPLAY_KEYS),
                netplayKey = s(EXTRA_NETPLAY_KEY), playNote = s(EXTRA_PLAY_NOTE),
                trialToken = s(EXTRA_TRIAL_TOKEN), rom = s(KEY_ROM),
                dev = o.optJSONObject(KEY_DEV)?.let { DevStart.fromJson(it) },
                trusted = o.optBoolean(KEY_TRUSTED),
            )
            // A state file that does not say trusted is an outside launch:
            // its trusted-only fields are dropped, as carriedExtras drops them.
            return (if (launch.trusted) launch else launch.untrusted()).forBuild(debuggable)
        }
    }
}

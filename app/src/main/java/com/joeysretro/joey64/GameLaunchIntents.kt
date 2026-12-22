package com.joeysretro.joey64

import android.content.Context
import android.content.Intent
import com.joeysretro.joey64.game.DevStart
import com.joeysretro.joey64.game.GameLaunch

/**
 * Item 9 section 3: the Android intent codec for [GameLaunch]. The extra
 * names are GameLaunch's table (MainActivity's constants); a launch that
 * did not come through the non-exported GAME_START alias (or a debug
 * build) is untrusted and keeps only its ROM.
 */
object GameLaunchIntents {

    fun fromIntent(intent: Intent?, debuggable: Boolean): GameLaunch {
        if (intent == null) return GameLaunch()
        val trusted = debuggable || intent.component?.className == MainActivity.GAME_START
        fun s(k: String) = if (trusted) intent.getStringExtra(k) else null
        fun b(k: String) = trusted && intent.getBooleanExtra(k, false)
        val launch = GameLaunch(
            romPath = s(GameLaunch.EXTRA_ROM_PATH), saveName = s(GameLaunch.EXTRA_SAVE_NAME),
            outsideStart = b(GameLaunch.EXTRA_OUTSIDE_START), loadState = s(GameLaunch.EXTRA_LOAD_STATE),
            casualState = b(GameLaunch.EXTRA_CASUAL_STATE), wasHardcore = b(GameLaunch.EXTRA_WAS_HARDCORE),
            hardcorePlay = b(GameLaunch.EXTRA_HARDCORE_PLAY), sourceUri = s(GameLaunch.EXTRA_SOURCE_URI),
            sourceName = s(GameLaunch.EXTRA_SOURCE_NAME), title = s(GameLaunch.EXTRA_TITLE),
            md5 = s(GameLaunch.EXTRA_MD5), knownMd5 = s(GameLaunch.EXTRA_KNOWN_MD5),
            gameCode = s(GameLaunch.EXTRA_GAME_CODE), stateRing = b(GameLaunch.EXTRA_STATE_RING),
            ddCart = s(GameLaunch.EXTRA_DD_CART), isDisk = b(GameLaunch.EXTRA_IS_DISK),
            needsCart = s(GameLaunch.EXTRA_NEEDS_CART), netplayHost = s(GameLaunch.EXTRA_NETPLAY_HOST),
            netplayJoin = s(GameLaunch.EXTRA_NETPLAY_JOIN), netplayName = s(GameLaunch.EXTRA_NETPLAY_NAME),
            netplayKeys = s(GameLaunch.EXTRA_NETPLAY_KEYS), netplayKey = s(GameLaunch.EXTRA_NETPLAY_KEY),
            playNote = s(GameLaunch.EXTRA_PLAY_NOTE), trialToken = s(GameLaunch.EXTRA_TRIAL_TOKEN),
            rom = intent.data?.toString(),
            dev = if (debuggable) DevStart(
                env = intent.getStringExtra("env"), opts = intent.getStringExtra("opts"),
                cheats = intent.getStringExtra("cheats"), driver = intent.getStringExtra("driver"),
                renderer = intent.getStringExtra("renderer"), rom = intent.getStringExtra("rom"),
                sharp = intent.getBooleanExtra("sharp", false),
                sharp2 = intent.getBooleanExtra("sharp2", false),
                nocap = intent.getBooleanExtra("nocap", false),
                warmbudget = intent.getStringExtra("warmbudget"),
                ddcart = intent.getStringExtra("ddcart"),
            ) else null,
            trusted = trusted,
        )
        return if (trusted) launch else launch.untrusted()
    }

    /** Write [launch]'s fields onto [intent], removing the ones it does not carry. */
    fun applyTo(intent: Intent, launch: GameLaunch): Intent = intent.apply {
        fun s(k: String, v: String?) { if (v == null) removeExtra(k) else putExtra(k, v) }
        fun b(k: String, v: Boolean) { putExtra(k, v) }
        s(GameLaunch.EXTRA_ROM_PATH, launch.romPath); s(GameLaunch.EXTRA_SAVE_NAME, launch.saveName)
        b(GameLaunch.EXTRA_OUTSIDE_START, launch.outsideStart)
        s(GameLaunch.EXTRA_LOAD_STATE, launch.loadState)
        b(GameLaunch.EXTRA_CASUAL_STATE, launch.casualState)
        b(GameLaunch.EXTRA_WAS_HARDCORE, launch.wasHardcore)
        b(GameLaunch.EXTRA_HARDCORE_PLAY, launch.hardcorePlay)
        s(GameLaunch.EXTRA_SOURCE_URI, launch.sourceUri); s(GameLaunch.EXTRA_SOURCE_NAME, launch.sourceName)
        s(GameLaunch.EXTRA_TITLE, launch.title); s(GameLaunch.EXTRA_MD5, launch.md5)
        s(GameLaunch.EXTRA_KNOWN_MD5, launch.knownMd5); s(GameLaunch.EXTRA_GAME_CODE, launch.gameCode)
        b(GameLaunch.EXTRA_STATE_RING, launch.stateRing)
        s(GameLaunch.EXTRA_DD_CART, launch.ddCart); b(GameLaunch.EXTRA_IS_DISK, launch.isDisk)
        s(GameLaunch.EXTRA_NEEDS_CART, launch.needsCart)
        s(GameLaunch.EXTRA_NETPLAY_HOST, launch.netplayHost); s(GameLaunch.EXTRA_NETPLAY_JOIN, launch.netplayJoin)
        s(GameLaunch.EXTRA_NETPLAY_NAME, launch.netplayName); s(GameLaunch.EXTRA_NETPLAY_KEYS, launch.netplayKeys)
        s(GameLaunch.EXTRA_NETPLAY_KEY, launch.netplayKey)
        s(GameLaunch.EXTRA_PLAY_NOTE, launch.playNote); s(GameLaunch.EXTRA_TRIAL_TOKEN, launch.trialToken)
    }

    fun toIntent(context: Context, launch: GameLaunch): Intent =
        applyTo(MainActivity.gameStart(context), launch)
}

/** Android's EnvSink over Os.setenv/unsetenv (item 9 section 5). */
object AndroidEnvSink : com.joeysretro.joey64.game.EnvSink {
    override fun set(key: String, value: String) = android.system.Os.setenv(key, value, true)
    override fun unset(key: String) = android.system.Os.unsetenv(key)
    override fun get(key: String): String? = android.system.Os.getenv(key)
}

package com.joeysretro.joey64.launcher.library

import java.io.File

/**
 * Item 7 section 4: starting a game as data, not an Android Intent.
 * [GameLauncher.startFor] builds one; Android's actual turns it back into
 * exactly today's Intent (field-to-extra names pinned by
 * GameStartExtrasTest), Linux's (items 3 and 9) writes the launch-state
 * file with the same fields, paths in place of URIs.
 */
sealed interface Rom {
    /** A file in a picked ROM folder: [ref] is its stored reference (a document URI on Android, a path on Linux). */
    data class Picked(val ref: String) : Rom
    /** The cached copy an archive was unpacked to. */
    data class Unpacked(val file: File) : Rom
}

/** Netplay's start fields (LibraryModel's host/join extras). */
data class NetplayStart(
    val host: String? = null,
    val join: String? = null,
    val name: String? = null,
    val keys: String? = null,
    val key: String? = null,
)

data class GameStart(
    val rom: Rom,
    val loadState: String? = null,
    val isDisk: Boolean = false,
    /** The 64DD cartridge to play with: a picked ref or an unpacked file's path, as [rom] is addressed. */
    val ddCart: String? = null,
    /** The header game code of a cartridge the disk needs that isn't in the library (not started then). */
    val needsCart: String? = null,
    val sourceRef: String,
    val sourceName: String,
    val title: String,
    val md5: String,
    val gameCode: String? = null,
    val stateRing: Boolean = false,
    val casualState: Boolean = false,
    val playNote: String? = null,
    val netplay: NetplayStart? = null,
) {
    /** The extra names Android's actual sets, in one place so a rename is a test failure, not a silent game-screen change. */
    companion object {
        const val EXTRA_LOAD_STATE = "com.joeysretro.joey64.LOAD_STATE"
        /** Load-state values (MainActivity's STATE_*): the quit save, the recovery state, "slot:<n>". */
        const val LOAD_AUTO = "auto"
        const val LOAD_RECOVERY = "recovery"
        const val LOAD_SLOT = "slot:"
        const val EXTRA_CASUAL_STATE = "com.joeysretro.joey64.CASUAL_STATE"
        const val EXTRA_SOURCE_URI = "com.joeysretro.joey64.SOURCE_URI"
        const val EXTRA_SOURCE_NAME = "com.joeysretro.joey64.SOURCE_NAME"
        const val EXTRA_TITLE = "com.joeysretro.joey64.TITLE"
        const val EXTRA_MD5 = "com.joeysretro.joey64.MD5"
        const val EXTRA_GAME_CODE = "com.joeysretro.joey64.GAME_CODE"
        const val EXTRA_STATE_RING = "com.joeysretro.joey64.STATE_RING"
        const val EXTRA_DD_CART = "com.joeysretro.joey64.DD_CART"
        const val EXTRA_PLAY_NOTE = "com.joeysretro.joey64.PLAY_NOTE"
        const val EXTRA_NETPLAY_HOST = "com.joeysretro.joey64.NETPLAY_HOST"
        const val EXTRA_NETPLAY_JOIN = "com.joeysretro.joey64.NETPLAY_JOIN"
        const val EXTRA_NETPLAY_NAME = "com.joeysretro.joey64.NETPLAY_NAME"
        const val EXTRA_NETPLAY_KEYS = "com.joeysretro.joey64.NETPLAY_KEYS"
        const val EXTRA_NETPLAY_KEY = "com.joeysretro.joey64.NETPLAY_KEY"
        const val EXTRA_IS_DISK = "com.joeysretro.joey64.launcher.IS_DISK"
        const val EXTRA_NEEDS_CART = "com.joeysretro.joey64.launcher.NEEDS_CART"
    }
}

/** How a game process is started is an OS mechanism; everything before the start is shared. */
interface GameStarter {
    fun start(s: GameStart)
}

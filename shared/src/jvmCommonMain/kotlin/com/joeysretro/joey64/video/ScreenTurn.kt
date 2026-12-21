package com.joeysretro.joey64.video

/**
 * Screen orientation's Which way and Use it for (approved orient mockup
 * 2026-12-07), shared (item 11 section 12): this object returns a [Turn];
 * Android maps it to ActivityInfo constants, Linux to a rotation of the
 * logical screen against the panel's landscape orientation. Which way is
 * [VideoKey.Orientation] (a game may have its own), Use it for is
 * [VideoKey.OrientationUse], All games only: "games" (the default: the
 * library turns with the device), "both", or "library" (the library is
 * held, games turn with the device unless a game has its own Which way).
 */
object ScreenTurn {
    const val GAMES = TurnUse.GAMES
    const val BOTH = TurnUse.BOTH
    const val LIBRARY = TurnUse.LIBRARY

    enum class Turn { LANDSCAPE, PORTRAIT, FREE, UNSPECIFIED }

    /** The turn for a Which way value. */
    fun of(which: String): Turn = when (which) {
        "portrait" -> Turn.PORTRAIT
        "auto" -> Turn.FREE
        else -> Turn.LANDSCAPE
    }

    private fun use(all: Map<VideoKey, String>) = all[VideoKey.OrientationUse] ?: VideoKey.OrientationUse.default

    /** The library's: All games' Which way when Use it for takes the library in, else as the device turns. */
    fun library(all: Map<VideoKey, String>): Turn =
        if (use(all) == BOTH || use(all) == LIBRARY) of(all[VideoKey.Orientation] ?: VideoKey.Orientation.default)
        else Turn.UNSPECIFIED

    /** A game's: its own Which way when it has one; else All games', unless Use it for is the library only. */
    fun game(all: Map<VideoKey, String>, own: Map<VideoKey, String>?): Turn {
        own?.get(VideoKey.Orientation)?.let { return of(it) }
        return if (use(all) == LIBRARY) Turn.FREE else of(all[VideoKey.Orientation] ?: VideoKey.Orientation.default)
    }

    /**
     * Linux's rotation (degrees, clockwise) of the logical screen for [turn]:
     * LANDSCAPE, FREE and UNSPECIFIED are 0 (no orientation sensor is read;
     * FREE follows the device on Android, here it stays as held), PORTRAIT is
     * a quarter turn. Open question 4 (decided 2026-12-21): the side Android's
     * SENSOR_PORTRAIT gives with the device lying flat on a landscape-native
     * Android handheld, so a user who turns Portrait on in both builds holds
     * the device the same way. [PORTRAIT_DEGREES] is that side; reading it on
     * a device is device check 6, still owed — if it reads the other way,
     * this one constant flips.
     */
    const val PORTRAIT_DEGREES = 90
    fun linuxRotation(turn: Turn): Int = if (turn == Turn.PORTRAIT) PORTRAIT_DEGREES else 0
}

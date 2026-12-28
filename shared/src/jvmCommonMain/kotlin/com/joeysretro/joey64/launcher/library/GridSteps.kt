package com.joeysretro.joey64.launcher.library

/**
 * Up and Down in the library's grid, by place in the list, so the column stays (LibraryScreen's GamesGrid).
 *
 * A press used to be dropped while the one before it was still landing, and a landing takes two pictures or more. On a
 * slow handheld that is long enough to press again (RG ARC-D, 2026-12-28: "very unresponsive in menus"). Now a press
 * counts from where the last one goes. Only a held key's repeats wait, for the landing and for the picture that shows
 * the last move ([unseen]): Android hands over several at once after a slow picture, and the grid ran ahead of it.
 */
class GridSteps {
    /** The game whose tile has focus, the moment Compose moves it; the grid's own state follows a picture later. */
    var focused: Long? = null
        private set

    fun focus(game: Long, has: Boolean) {
        if (has) focused = game else if (focused == game) focused = null
    }

    /** The tile plays another copy of its game now and still has focus (Versions). */
    fun replaced(game: Long) { focused = game }

    /** Focus moved within a press and no picture has shown it yet. */
    var unseen = false
        private set

    /** Focus moved within a press. True: the caller has to say [seen] with the next picture; false: it does already. */
    fun moved(): Boolean = !unseen.also { unseen = true }

    fun seen() { unseen = false }

    private var held = 0

    /** [code] went down: true for the press itself, false for what repeats while it is held. */
    fun press(code: Int): Boolean = (held != code).also { held = code }

    fun release(code: Int) { if (held == code) held = 0 }

    companion object {
        /** Not the grid's: Up from the top row goes to what is above it. */
        const val LEAVE = -1
        /** Taken, and nothing moves. */
        const val STAY = -2

        /**
         * The place a press goes to, in [size] games in rows of [cols]; or [STAY] or [LEAVE]. [from]: the focused game's
         * place. [landing]: the last move hasn't arrived, and goes to [going]. [first]: a press, not a held key's repeat.
         * [unseen]: the last move isn't on the screen yet.
         */
        fun next(from: Int, going: Int, landing: Boolean, first: Boolean, up: Boolean, cols: Int, size: Int, unseen: Boolean = false): Int {
            if (unseen && !first) return STAY
            // A target that left the list can't be landed on, so it holds nothing up.
            if (!landing || going !in 0 until size) return row(from, up, cols, size)
            if (!first) return STAY
            val to = row(going, up, cols, size)
            // At the edge the press asks for the same place again: a landing that was refused gets another try.
            return if (to >= 0 || (to == LEAVE && from < cols)) to else going
        }

        private fun row(from: Int, up: Boolean, cols: Int, size: Int): Int = when {
            up -> if (from < cols) LEAVE else from - cols
            from + cols < size -> from + cols
            // A short last row: its last game. From the last row itself: stay.
            from / cols < (size - 1) / cols -> size - 1
            else -> STAY
        }
    }
}
